package kg.forester.sg.service

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import kg.forester.sg.data.Shortcut
import kg.forester.sg.data.Shortcuts
import kg.forester.sg.data.tr
import kg.forester.sg.service.audio.AudioPlatforms
import kg.forester.sg.service.audio.RadioCap
import kg.forester.sg.service.audio.VolumeSet
import kg.forester.sg.service.audio.drives
import kg.forester.sg.service.audio.ownSources
import kg.forester.sg.service.audio.voiceVolumePlan
import kg.forester.sg.service.yandex.YaAuth
import kg.forester.sg.service.yandex.YaMusic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

/** Screens the voice can open in our UI. */
enum class VoiceTarget { HOME, DRIVE, FUEL, GEARBOX, BATTERY, DTC, MEDIA }

/** A language's speech model: where it lives on the unit, where it comes from. The zip's file name is what a release must hold. */
internal class VoiceModel(val dir: String, val zip: String, val cacheName: String, val sizeMb: Int, val pack: String) {
    // our GitHub copy first: alphacephei.com sits on Hetzner, which some Russian operators block (timeouts on every try)
    val urls = listOf(
        "https://github.com/surtaeff/subaru-ssm-dashboard/releases/download/voice-model/$zip",
        "https://alphacephei.com/vosk/models/$zip",
    )

    /**
     * What the voice's own download (before the packs) left when it was cut: the zip in the cache and, worse, a
     * half-unpacked `<dir>.part` in the files (up to 90 MB) that nothing else ever removes. Gone at the next fetch.
     */
    fun dropLeftovers(filesDir: File, cacheDir: File) {
        File(filesDir, "$dir.part").takeIf { it.exists() }?.deleteRecursively()
        File(cacheDir, cacheName).takeIf { it.isFile }?.delete()
    }

    companion object {
        // [pack]: the same file in the packs' catalog (tools/packs/external.json), fetched and checked by the one installer
        val RU = VoiceModel("vosk-ru", "vosk-model-small-ru-0.22.zip", "vosk.zip", 45, "voice_ru")
        val EN = VoiceModel("vosk-en", "vosk-model-small-en-us-0.15.zip", "vosk-en.zip", 40, "voice_en")
    }
}

/**
 * Offline voice control (Vosk, a small model of the chosen language downloaded on first use; each language has its own).
 * Always listening; reacts to "<wake word> <command>" or the wake word followed by a command within a few seconds.
 */
object Voice {
    private val currentModel get() = if (kg.forester.sg.data.I18n.english) VoiceModel.EN else VoiceModel.RU

    /** The commands of the chosen language. */
    val grammar: VoiceGrammar get() = if (kg.forester.sg.data.I18n.english) CommandsEn else Commands

    val status = MutableStateFlow("выключено")
    val lastHeard = MutableStateFlow("")
    private val heard = HeardLog()
    val toast = MutableStateFlow<Pair<Long, String>?>(null)
    val navigate = MutableStateFlow<Pair<Long, VoiceTarget>?>(null)
    /** Counts the sources picked by voice ([source]); 0: none in this run. */
    val sourcePicked = MutableStateFlow(0)
    /** True from the moment the name is heard until the command is done: the screen shows the listening orb. */
    val listening = MutableStateFlow(false)
    /** Loudness of the microphone, 0..1, for the orb to move with the voice. */
    val level = MutableStateFlow(0f)
    /** What is being said right now (the recogniser's partial text), shown under the orb. */
    val partial = MutableStateFlow("")

    private var service: Thread? = null
    @Volatile private var running = false
    /** Keeps a stop and a start that is about to listen from crossing. */
    private val life = Any()
    private val run = VoiceRun()
    /** Bumped by every start and stop: a capture thread that outlived its stop (blocked in a read) quits on its own. */
    @Volatile private var gen = 0
    /** The model (native memory, a lot of it for a head unit) is open only while a listener runs; the listener lets go when it has left the recogniser. */
    private val model = NativeLease(
        open = {
            val spec = currentModel
            openModel = spec
            val dir = File(app.filesDir, spec.dir)
            // a folder left half-unpacked by an older version: fetch it again instead of failing on every start
            runCatching { Model(dir.absolutePath) }.getOrElse {
                dir.deleteRecursively()
                throw IllegalStateException("модель повреждена, скачаю её заново", it)
            }
        },
        close = { it.close() },
    )
    /** The language of the model last opened: the watchdog restarts a listener left on the other one. */
    @Volatile private var openModel: VoiceModel? = null
    private var armedUntil = 0L
    private val starting = java.util.concurrent.atomic.AtomicBoolean(false)
    private lateinit var app: Context
    private val scope = CoroutineScope(Dispatchers.IO)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("voice", Context.MODE_PRIVATE)
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("enabled", false)

    /** «Голосовой помощник» in «Дополнениях»: off, nothing listens whatever the switch above says. */
    private fun addonOn() = kg.forester.sg.addons.Addons.isOn(kg.forester.sg.addons.AddonCatalog.VOICE_ASSISTANT)
    fun wakeWord(ctx: Context) = prefs(ctx).getString("wake", if (kg.forester.sg.data.I18n.english) CommandsEn.WAKE_WORD else "форестер")!!
    fun setWakeWord(ctx: Context, w: String) = prefs(ctx).edit().putString("wake", w.trim().lowercase()).apply()

    /** Software microphone gain, 1..4. */
    fun gain(ctx: Context) = prefs(ctx).getFloat("gain", 2f)
    fun setGain(ctx: Context, g: Float) = prefs(ctx).edit().putFloat("gain", g).apply()

    /** true: plain MIC source (more sensitive on many head units), false: VOICE_RECOGNITION. */
    fun sensitive(ctx: Context) = prefs(ctx).getBoolean("micSource", true)
    fun setSensitive(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("micSource", v).apply()

    /** true: silence is kept from the recogniser ([RmsGate]). */
    fun gateOn(ctx: Context) = prefs(ctx).getBoolean("gate", true)
    fun setGate(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("gate", v).apply()

    fun restart(ctx: Context) { stop(); start(ctx) }

    /** The driver's own phrases (Настройки, Голос, Свои команды). */
    val ownList = MutableStateFlow<List<OwnCommand>?>(null)

    /** Each language has its own list: a phrase of the other can't be heard, and its steps wouldn't be understood. */
    private val ownKey get() = if (kg.forester.sg.data.I18n.english) "own_en" else "own"
    @Volatile private var ownLoadedFrom: String? = null

    fun own(ctx: Context): List<OwnCommand> {
        if (ownLoadedFrom != ownKey) { ownLoadedFrom = ownKey; ownList.value = null }
        return ownList.value ?: runCatching {
            val arr = org.json.JSONArray(prefs(ctx).getString(ownKey, "[]"))
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> OwnCommand(o.getString("phrase"), o.getString("action")) } }
        }.getOrDefault(emptyList()).also { ownList.value = it }
    }

    fun setOwn(ctx: Context, list: List<OwnCommand>) {
        ownLoadedFrom = ownKey
        ownList.value = list
        val arr = org.json.JSONArray()
        list.forEach { arr.put(JSONObject().put("phrase", it.phrase).put("action", it.action)) }
        prefs(ctx).edit().putString(ownKey, arr.toString()).apply()
    }

    /** A command as if it was said (adb test hook, see MainActivity): no microphone or model needed. */
    /**
     * [text] as if it were said after the name: the orb shows it coming word by word, then it is carried out. For
     * trying the assistant where one can't speak (the settings' text field, adb's orbDemo).
     */
    fun rehearse(ctx: Context, text: String) {
        app = ctx.applicationContext
        val words = text.split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return
        val steps = 12 * words.size + 6
        main.removeCallbacks(stopListening)
        listening.value = true
        for (k in 0 until steps) main.postDelayed({
            level.value = (0.35 + 0.35 * kotlin.math.sin(k * 0.5) * kotlin.math.sin(k * 0.13)).toFloat().coerceIn(0f, 1f)
            partial.value = words.take(1 + k / 12).joinToString(" ")
        }, k * 100L)
        main.postDelayed({ level.value = 0f; runText(ctx, text) }, steps * 100L)
    }

    fun runText(ctx: Context, text: String) {
        app = ctx.applicationContext
        main.post {
            listening.value = true
            doneListening(text)
            execute(text)
        }
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("enabled", on).apply()
        // switched on by the driver: a hold after a call that showed only its start ends here (see CallGuard)
        if (on) { CallGuard.forget(); start(ctx) } else stop()
    }

    fun modelReady(ctx: Context) = currentModel.let { File(ctx.filesDir, "${it.dir}/am").exists() || File(ctx.filesDir, "${it.dir}/conf").exists() }

    fun start(ctx: Context) {
        app = ctx.applicationContext
        android.util.Log.i("Voice", "start: enabled=${enabled(app)} running=${service != null} model=${modelReady(app)}")
        if (!enabled(app) || !addonOn()) return
        synchronized(life) {
            run.started() // before the checks: stop(); start() with a start on its way means that one carries on for this
            if (service?.isAlive == true || !starting.compareAndSet(false, true)) return
        }
        scope.launch {
            runCatching {
                // the language may change while a model is coming: then the other's is what is wanted
                while (!modelReady(app)) {
                    val spec = currentModel
                    download(app, spec)
                    if (spec === currentModel) break
                }
                // switched off while the model was coming
                synchronized(life) {
                    if (!run.mayListen(enabled(app))) { starting.set(false); status.value = "выключено"; return@launch }
                }
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                val m = model.acquire()
                val rec = runCatching { Recognizer(m, 16000f) }.getOrElse { model.release(); throw it }
                val listening = synchronized(life) {
                    run.mayListen(enabled(app)).also { go ->
                        if (go) {
                            val myGen = ++gen
                            running = true
                            // the recogniser is native code (Vosk): in the trail, should a run end in it
                            kg.forester.sg.RunTrail.note("voice: recogniser up")
                            service = Thread({ listenLoop(rec, myGen) }, "voice").also { it.start() }
                            status.value = "слушаю «${wakeWord(app)}»"
                        } else status.value = "выключено"
                        // in the lock: a stop(); start() right after this must find the way free, or the start would be lost
                        starting.set(false)
                    }
                }
                // stopped or switched off while the model was opening
                if (!listening) {
                    rec.close(); model.release()
                    return@launch
                }
            }.onFailure {
                starting.set(false)
                android.util.Log.e("Voice", "start failed", it)
                trace("voice: start failed: ${it.javaClass.simpleName}")
                status.value = if (enabled(app)) (if (it is ModelNotThere) it.message.orEmpty() else kg.forester.sg.data.Failure.text(it, "Голос не запустился")) else "выключено"
                service = null
            }
        }
    }

    /** [wait]: until the capture thread has left, up to 3 s; the model closes when it has, whichever. */
    fun stop(wait: Boolean = true) {
        val t = synchronized(life) {
            run.stopped()
            running = false
            gen++
            service.also { service = null }
        }
        if (wait) runCatching { t?.join(3000) }
        // a start still fetching the model goes on and shows its own progress; only an assistant really off says so
        if (!starting.get()) status.value = "выключено"
    }

    /**
     * Called every half minute by the service: switched on but not listening (the capture thread died, a start
     * failed, the system killed the microphone) means start again.
     */
    fun ensure(ctx: Context) {
        app = ctx.applicationContext
        if (!addonOn()) return
        // the language was changed: its own model and grammar, and off the main thread as a stop may wait for the capture
        if (enabled(app) && service?.isAlive == true && openModel.let { it != null && it !== currentModel }) {
            android.util.Log.i("Voice", "language changed, starting again")
            scope.launch { restart(app) }
            return
        }
        if (enabled(app) && service?.isAlive != true && !starting.get()) {
            android.util.Log.i("Voice", "watchdog: not listening, starting again")
            service = null
            start(app)
        }
    }

    /**
     * The model through the packs' installer (one catalog, one queue, sha256 checked, a cut download goes on where it
     * stopped, unpacked aside and swapped in whole). A model an older version unpacked (its am/ or conf/ there) counts
     * as installed: nobody downloads it again.
     */
    private suspend fun download(ctx: Context, spec: VoiceModel) {
        status.value = "скачиваю модель распознавания (${spec.sizeMb} МБ)…"
        android.util.Log.i("Voice", "model ${spec.pack} through the packs")
        runCatching { spec.dropLeftovers(ctx.filesDir, ctx.cacheDir) }
        var shown = -1
        try {
            kg.forester.sg.packs.PackManager.await(ctx, spec.pack, cancelled = { !enabled(ctx) || spec !== currentModel }) { got, total ->
                val pct = if (total > 0) (got * 100 / total).toInt() else -1
                if (pct != shown) {
                    shown = pct
                    status.value = when {
                        pct >= 100 -> "распаковываю модель…"
                        pct >= 0 -> "скачиваю модель распознавания: $pct %"
                        else -> "скачиваю модель распознавания: ${got / 1_000_000} МБ"
                    }
                }
            }
        } catch (e: kg.forester.sg.packs.PackInstaller.Failed) {
            android.util.Log.w("Voice", "model ${spec.pack}: $e")
            // the language changed meanwhile: the other model is what is wanted, the caller goes on to it
            if (spec !== currentModel) return
            throw ModelNotThere(kg.forester.sg.data.Failure.waitingText(e, "модель"), e)
        }
    }

    /**
     * Listens until stopped. The microphone can be lost underneath: another assistant (Alice) takes it, the head
     * unit's audio service restarts. Then the read fails or, on Android 10+, gives pure zeros while the other app
     * records. Either way the capture is opened again a moment later, for as long as the voice is on.
     */
    private fun listenLoop(rec: Recognizer, myGen: Int) {
        var waiting = false
        val mic = MicGain(SystemClock.elapsedRealtime(), LowCut())
        heard.clear()
        try {
            while (running && gen == myGen) {
                // a phone call through the unit needs this microphone: don't hold it, or the other side hears nothing
                if (CallGuard.active(app)) {
                    if (!waiting) { waiting = true; trace("voice: the microphone stays free: ${CallGuard.signs.joinToString("; ")}") }
                    val left = CallGuard.holdMinutesLeft()
                    status.value = when {
                        // the unit showed only the call's start: the microphone stays the call's for a while (see CallGuard)
                        left > 0 -> "после звонка микрофон свободен ещё $left мин. Вернуть сейчас: выключите и включите помощника"
                        CallGuard.otherAppOnly -> "микрофон занят другим приложением, жду…"
                        else -> "идёт звонок: микрофон отдан телефону"
                    }
                    level.value = 0f
                    Thread.sleep(1000)
                    continue
                }
                if (waiting) { waiting = false; trace("voice: no call any more, the microphone taken again") }
                val started = capture(rec, myGen, mic)
                if (!running || gen != myGen) break
                if (CallGuard.active(app)) continue
                // pure zeros: another app took the microphone (Android 10+ does that), or the input gives no sound at all
                // (an emulator with no host microphone, a muted mic); either way try again in a moment
                trace(if (started) "voice: the microphone gives only silence, trying again" else "voice: the microphone would not start, trying again", every = 60_000)
                status.value = if (started) "микрофон молчит: его занял другой ассистент или он выключен, жду…" else "микрофон недоступен, пробую снова…"
                level.value = 0f
                Thread.sleep(2000)
            }
        } catch (_: InterruptedException) {
        } finally {
            mic.line(SystemClock.elapsedRealtime(), last = true)?.let { kg.forester.sg.ssm.SsmTrace.log(it + heard.said(), keep = true) }
            // only here, on the thread that calls the recogniser: stopping in the middle of a phrase can't close what it is using
            kg.forester.sg.RunTrail.note("voice: recogniser closing")
            rec.close()
            model.release()
        }
    }

    /** One capture, our own so we can boost quiet head-unit microphones and use the platform AGC / noise suppressor; false when it would not start. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun capture(rec: Recognizer, myGen: Int, mic: MicGain): Boolean {
        val rate = 16000
        val min = android.media.AudioRecord.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
        // the platform's gain and noise suppressor only with the sensitive mode: without it the sound is as the microphone gives
        // it, the way other assistants take it (2GIS heard well on a unit where this one, with both on top, did not, 2026-12-31)
        val sens = sensitive(app)
        val source = if (sens) android.media.MediaRecorder.AudioSource.MIC else android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION
        val ar = runCatching {
            android.media.AudioRecord(source, rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate * 2))
        }.getOrNull() ?: return false
        if (ar.state != android.media.AudioRecord.STATE_INITIALIZED) { ar.release(); return false }
        val agc = runCatching { if (sens && android.media.audiofx.AutomaticGainControl.isAvailable()) android.media.audiofx.AutomaticGainControl.create(ar.audioSessionId)?.also { it.enabled = true } else null }.getOrNull()
        val ns = runCatching { if (sens && android.media.audiofx.NoiseSuppressor.isAvailable()) android.media.audiofx.NoiseSuppressor.create(ar.audioSessionId)?.also { it.enabled = true } else null }.getOrNull()
        val buf = ShortArray(2048)
        try {
            ar.startRecording()
            if (ar.recordingState != android.media.AudioRecord.RECORDSTATE_RECORDING) return false
            CallGuard.capturing(app, ar.audioSessionId)
            trace("voice: listening, source $source" + (if (agc != null) ", automatic gain" else "") + (if (ns != null) ", noise suppressor" else ""), every = 60_000)
            status.value = "слушаю «${wakeWord(app)}»"
            var zerosSince = 0L
            // each capture learns the cabin anew. A second of buffer (not a latency, a read returns as soon as its
            // chunk is there): the pre-roll and the first chunk go to the recogniser in one go, 430 ms of audio to
            // work through while the microphone goes on, and an overrun would eat the word that opened the gate
            val gate = if (gateOn(app)) RmsGate(rate) else null
            val gateLog = GateLog(SystemClock.elapsedRealtime())
            var callCheckMs = 0L
            while (running && gen == myGen) {
                // a call has begun: let go of the microphone at once (the loop above waits for the call to end)
                val nowMs = SystemClock.elapsedRealtime()
                if (nowMs - callCheckMs >= 400) {
                    callCheckMs = nowMs
                    if (CallGuard.active(app)) {
                        trace("voice: microphone let go: ${CallGuard.signs.joinToString("; ")}")
                        return true
                    }
                }
                val n = ar.read(buf, 0, buf.size)
                if (n < 0) return true // the record died under us
                if (n == 0) continue
                // pure digital silence: the system gave the microphone to another app; a real one always hisses a little
                var sound = false
                for (i in 0 until n) if (buf[i].toInt() != 0) { sound = true; break }
                if (!sound) {
                    val now = SystemClock.elapsedRealtime()
                    if (zerosSince == 0L) zerosSince = now else if (now - zerosSince > 4000) return true
                    continue
                }
                zerosSince = 0L
                mic.apply(buf, n, gain(app))
                mic.line(SystemClock.elapsedRealtime())?.let { kg.forester.sg.ssm.SsmTrace.log(it + heard.said(), keep = true) }
                // how loud: the orb follows the voice
                var sum = 0.0
                for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                val rms = kotlin.math.sqrt(sum / n) / 32768.0
                level.value = (kotlin.math.log10(rms.coerceAtLeast(1e-4)) / 2.5 + 1.6).toFloat().coerceIn(0f, 1f)
                val hear = { audio: ShortArray, len: Int ->
                    if (rec.acceptWaveForm(audio, len)) handle(rec.result)
                    else onPartial(rec.partialResult)
                    Unit
                }
                if (gate == null) hear(buf, n)
                else {
                    gate.feed(buf, n, hear)
                    gateLog.line(SystemClock.elapsedRealtime(), gate.opened, gate.closed)?.let { kg.forester.sg.ssm.SsmTrace.log(it, keep = true) }
                }
            }
            return true
        } catch (e: Exception) {
            android.util.Log.e("Voice", "microphone", e)
            trace("voice: microphone error ${e.javaClass.simpleName}", every = 60_000)
            status.value = "ошибка микрофона: ${kg.forester.sg.data.Failure.link(e, "занят или недоступен")}"
            return true
        } finally {
            CallGuard.released()
            runCatching { ar.stop() }; ar.release(); agc?.release(); ns?.release()
        }
    }

    private val traced = HashMap<String, Long>()
    private var traceLines = 0

    /** A line for a sent log (the assistant's own lines are in logcat only): [every] ms at most for the same one. */
    private fun trace(msg: String, every: Long = 0L) = synchronized(traced) {
        val now = SystemClock.elapsedRealtime()
        if (traceLines >= 150 || (every > 0 && traced[msg]?.let { now - it < every } == true)) return@synchronized
        traced[msg] = now
        traceLines++
        kg.forester.sg.ssm.SsmTrace.log(msg, keep = true)
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** The name heard in the middle of a phrase: show that it listens before the phrase is over. */
    private fun onPartial(json: String?) {
        val text = runCatching { JSONObject(json ?: "").optString("partial") }.getOrDefault("").trim().lowercase()
        if (text.isEmpty()) return
        val words = text.split(" ").filter { it.isNotBlank() }
        val at = Commands.wakeEnd(words, wakeWord(app))
        val armed = SystemClock.elapsedRealtime() < armedUntil
        if (at >= 0 || armed) {
            main.post {
                listening.value = true
                partial.value = if (at >= 0) words.drop(at).joinToString(" ") else text
                main.removeCallbacks(stopListening)
                main.postDelayed(stopListening, 8000)
            }
        }
    }

    private val stopListening = Runnable { listening.value = false; partial.value = "" }

    /** The orb stays a moment after the command, with what was understood, then goes. */
    private fun doneListening(text: String) {
        partial.value = text
        main.removeCallbacks(stopListening)
        main.postDelayed(stopListening, 1400)
    }

    private fun handle(json: String?) = main.post { handleOnMain(json) }

    private fun handleOnMain(json: String?) {
        val text = runCatching { JSONObject(json ?: "").optString("text") }.getOrDefault("").trim().lowercase()
        if (text.isEmpty()) return
        lastHeard.value = text
        android.util.Log.i("Voice", "heard: $text")
        val words = text.split(" ").filter { it.isNotBlank() }
        // the name also when the recogniser splits it in two ("форе стер") or hears a known variant
        val wakeAt = Commands.wakeEnd(words, wakeWord(app))
        heard.phrase(wakeAt >= 0)
        val now = SystemClock.elapsedRealtime()
        val command = when {
            wakeAt >= 0 -> words.drop(wakeAt).joinToString(" ")
            now < armedUntil -> text
            else -> return
        }
        if (command.isBlank()) {
            armedUntil = now + 6000
            listening.value = true
            partial.value = ""
            main.removeCallbacks(stopListening)
            main.postDelayed(stopListening, 6000)
            beep()
            say("Слушаю…")
            return
        }
        armedUntil = 0
        listening.value = true
        doneListening(command)
        execute(command)
    }

    /** An app being looked up by its name (APP_OPEN, off the main thread): an own phrase's next step waits for it. */
    private var appLookup: kotlinx.coroutines.Job? = null

    /** [block] on the main thread once the app lookup under way, if any, has opened its app: the steps keep their order. */
    private fun afterAppLookup(block: () -> Unit) {
        val j = appLookup?.takeIf { it.isActive } ?: return block()
        // looked at again when its turn comes: the step before may have started a lookup of its own
        j.invokeOnCompletion { main.post { afterAppLookup(block) } }
    }

    /** "Поехали" without a place: the next phrase (within 8 s, no name needed) is where to. */
    private var awaitingDestination = false

    private fun execute(cmd: String, ownAllowed: Boolean = true) {
        // the driver's own phrase: its commands one after another, a moment apart for the answers to be said
        if (ownAllowed && !awaitingDestination) grammar.ownFor(cmd, own(app))?.let { (o, steps) ->
            android.util.Log.i("Voice", "own: ${o.phrase} → $steps")
            steps.forEachIndexed { i, step -> main.postDelayed({ afterAppLookup { execute(step, ownAllowed = false) } }, i * 1800L) }
            return
        }
        if (awaitingDestination) {
            awaitingDestination = false
            val c = grammar.parse(cmd)
            if (c?.intent == VoiceIntent.CANCEL) { say("Хорошо"); return }
            val dest = c?.takeIf { it.intent.name.startsWith("NAV_") && it.query != null }?.query ?: cmd
            say("Ищу: $dest")
            Nav.search(app, Nav.pkg(app, c?.app), dest, route = true)
            return
        }
        // the driver's own buttons first, when the whole command is their name ("навигатор", "открой музыку");
        // their own voice phrase may stand anywhere in the command
        shortcutFor(cmd)?.let { say(it.label); Shortcuts.launch(app, it); return }
        val c = grammar.parse(cmd) ?: run { heard.notUnderstood(); say("Не понял: $cmd"); return }
        android.util.Log.i("Voice", "command: $c")
        run(c)
    }

    /** How the assistant takes [step] (a button's name or an ordinary command), null if not at all: for the own commands editor. */
    fun describe(step: String): String? =
        shortcutFor(step)?.let { "кнопка «${it.label}»" } ?: grammar.parse(step)?.let { grammar.describe(it) }

    private val OPEN_WORDS = setOf("открой", "запусти", "покажи", "включи")
    private val OPEN_WORDS_EN = setOf("open", "launch", "show", "start", "play", "the")

    private fun shortcutFor(cmd: String): Shortcut? {
        val open = if (kg.forester.sg.data.I18n.english) OPEN_WORDS_EN else OPEN_WORDS
        val cw = cmd.lowercase().split(" ").filter { it.isNotBlank() && it !in open }
        return Shortcuts.list.value.firstOrNull { s ->
            // a button's name as the driver reads it
            val lw = tr(s.label).lowercase().split(" ").filter { it.isNotBlank() }
            (lw.size == cw.size && lw.indices.all { similar(cw[it], lw[it]) }) ||
                (s.phrase.isNotBlank() && phraseMatches(cmd.lowercase(), s.phrase.lowercase()))
        }
    }

    private fun run(c: VoiceCommand) {
        when (c.intent) {
            // --- music: the head unit's own player / radio / BT get FYT commands; anything else playing (Yandex
            // Music, Spotify, VK…) gets the standard media keys, which go to the app that plays now
            // Yandex Music in the own player: the dislike reaches Yandex (the wave stops offering it), then the next one
            VoiceIntent.DISLIKE -> if (LocalMusic.state.value.yandex) { YaMusic.dislike(app); say("Не нравится") } else run(VoiceCommand(VoiceIntent.NEXT))
            VoiceIntent.NEXT -> { if (fytPlaying()) Fyt.next() else mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT, ""); say("Следующий") }
            VoiceIntent.PREV -> { if (fytPlaying()) Fyt.prev() else mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, ""); say("Предыдущий") }
            VoiceIntent.PAUSE -> {
                if (Fyt.music.value.playing) Fyt.playPause() else if (fytPlaying()) Fyt.mute(true) else mediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, "")
                say("Пауза")
            }
            VoiceIntent.PLAY -> {
                // Media is on Yandex (zaycev.net): its queue or wave goes on, whatever the unit's own player has
                if (kg.forester.sg.data.Repo.settings.mediaSource == "yandex" && !otherAppPlaying() && YaMusic.resume(app)) say("Играю")
                else if (kg.forester.sg.data.Repo.settings.mediaSource == "zaycev" && !otherAppPlaying() && kg.forester.sg.service.zaycev.ZaycevMusic.resume(app)) say("Играю")
                else if (audio.ownSources && !otherAppPlaying()) {
                    if (!Fyt.music.value.playing) Fyt.playPause()
                    Fyt.mute(false)
                    say("Играю")
                } else playAnything()
            }
            VoiceIntent.RESTART -> {
                MediaSessions.controller(app)?.transportControls?.seekTo(0) ?: mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "")
                say("Сначала")
            }
            VoiceIntent.REWIND, VoiceIntent.FORWARD -> {
                val sign = if (c.intent == VoiceIntent.FORWARD) 1 else -1
                val ctl = MediaSessions.controller(app)
                val pos = ctl?.playbackState?.position
                if (ctl != null && pos != null) ctl.transportControls.seekTo((pos + sign * (c.number ?: 15) * 1000L).coerceAtLeast(0))
                else mediaKey(if (sign > 0) KeyEvent.KEYCODE_MEDIA_FAST_FORWARD else KeyEvent.KEYCODE_MEDIA_REWIND, "")
                say(if (sign > 0) "Вперёд" else "Назад")
            }
            VoiceIntent.SHUFFLE_ON, VoiceIntent.SHUFFLE_OFF ->
                say(if (MediaSessions.shuffle(app, c.intent == VoiceIntent.SHUFFLE_ON)) (if (c.intent == VoiceIntent.SHUFFLE_ON) "Перемешиваю" else "По порядку") else needSessions())
            VoiceIntent.REPEAT_ON, VoiceIntent.REPEAT_OFF -> {
                val mode = if (c.intent == VoiceIntent.REPEAT_OFF) 0 else if (c.target == "one") 1 else 2
                say(if (MediaSessions.repeat(app, mode)) (if (mode == 0) "Без повтора" else "Повтор") else needSessions())
            }
            VoiceIntent.LIKE -> if (LocalMusic.state.value.yandex) {
                YaMusic.current()?.let { YaMusic.setLike(app, it, true) }
                say("Нравится")
            } else {
                val ctl = MediaSessions.controller(app)
                if (ctl != null) { ctl.transportControls.setRating(android.media.Rating.newHeartRating(true)); say("Нравится") } else say(needSessions())
            }
            VoiceIntent.WHAT_PLAYING -> speak(
                when {
                    Fyt.appId.value == 1 && fytPlaying() -> Fyt.radio.value.let { r -> r.name.ifBlank { r.freqText + " " + r.bandText } }
                    Fyt.music.value.playing -> listOf(Fyt.music.value.artist, Fyt.music.value.title).filter { it.isNotBlank() }.joinToString(" — ")
                    else -> MediaSessions.nowPlaying(app) ?: if (MediaSessions.allowed(app)) "Ничего не играет" else needSessions()
                },
            )
            VoiceIntent.PLAY_QUERY -> playFromSearch(c)
            VoiceIntent.MEDIA_APP -> when {
                // «включи яндекс музыку» when signed in here: the own player goes on with it, Media shows it
                c.app == YANDEX_MUSIC && YaAuth.signedIn(app) -> {
                    source("yandex")
                    YaMusic.resume(app)
                    go(VoiceTarget.MEDIA, "Яндекс Музыка")
                }
                else -> c.app?.let { openApp(it) } ?: say("Не нашёл приложение")
            }
            VoiceIntent.SOURCE_BT -> {
                // as Media's own button does it: the tuner given back, the own player silent
                val opened = audio.radio.takeIf { it.tryable && it.drives }
                source("bt")
                quietPlayer()
                scope.launch(start = CoroutineStart.UNDISPATCHED) { opened?.off(); audio.bt.enter(byUser = true) }
                say("Bluetooth")
            }
            VoiceIntent.SOURCE_USB -> { Fyt.source(8); Fyt.openMusic(); say("Музыка") }
            // --- volume
            VoiceIntent.VOLUME_UP -> volume(c.number ?: 2)
            VoiceIntent.VOLUME_DOWN -> volume(-(c.number ?: 2))
            VoiceIntent.VOLUME_SET -> setVolume(c.number ?: 10, c.percent)
            VoiceIntent.MUTE, VoiceIntent.UNMUTE -> muteMusic(c.intent == VoiceIntent.MUTE)
            // --- head unit radio
            VoiceIntent.RADIO -> when {
                // a tuner that tells what it can only once it has been asked for (NWD, TS, Topway)
                !audio.radio.drives && audio.radio.tryable -> scope.launch {
                    leaveBt()
                    audio.radio.on()
                    if (audio.radio.drives) { fmPicked(); go(VoiceTarget.MEDIA, "Радио") } else say(NO_TUNER)
                }
                tunerThere(search = true) -> { leaveBt(); fmPicked(); radioOn(); go(VoiceTarget.MEDIA, "Радио") }
            }
            // the driver's own stations (FmRadio) first, tuned by frequency; the stock presets only without them
            VoiceIntent.RADIO_NEXT, VoiceIntent.RADIO_PREV -> if (tunerThere(search = true)) {
                FmRadio.load(app); FmRadio.step(c.intent == VoiceIntent.RADIO_NEXT)
                say(if (c.intent == VoiceIntent.RADIO_NEXT) "Следующая станция" else "Предыдущая станция")
            }
            VoiceIntent.RADIO_SEEK -> if (tunerThere(search = true)) { audio.radio.seek((c.number ?: 1) > 0); say("Ищу станцию") }
            VoiceIntent.RADIO_BAND -> if (tunerThere()) { audio.radio.band(when (c.target) { "AM" -> 0; "FM" -> 65536; else -> -1 }); say("Диапазон") }
            VoiceIntent.RADIO_FREQ, VoiceIntent.RADIO_PRESET, VoiceIntent.RADIO_NAME -> {
                FmRadio.load(app)
                val st: FmRadio.Station? = when (c.intent) {
                    VoiceIntent.RADIO_FREQ -> c.freq?.let { f -> Math.round(f * 100).toInt().takeIf { it in 8750..10800 }?.let { FmRadio.Station(it, "") } }
                    VoiceIntent.RADIO_PRESET -> c.number?.let { FmRadio.byNumber(it) }
                    else -> c.query?.let { q ->
                        FmRadio.byName(q) ?: RadioLogos.allNamed(app, RadioLogos.country(app)).entries
                            .firstOrNull { it.value.name.lowercase().replace('ё', 'е').contains(q.replace('ё', 'е')) }
                            ?.let { e -> e.key.toDoubleOrNull()?.let { FmRadio.Station(Math.round(it * 100).toInt(), e.value.name) } }
                    }
                }
                when {
                    st != null && RadioCap.TUNE in audio.radio.caps -> {
                        go(VoiceTarget.MEDIA, "Радио")
                        // the name only once the tuner is there
                        scope.launch {
                            if (FmRadio.tuneNow(st.freq, st.band)) say(st.name.ifBlank { String.format(java.util.Locale.US, "%.1f", st.freq / 100.0) })
                            else say("Не удалось настроить радио")
                        }
                    }
                    // a number past the own stations: the stock radio's slot
                    c.intent == VoiceIntent.RADIO_PRESET && (c.number ?: 0) in 1..6 && RadioCap.PRESET in audio.radio.caps -> {
                        FmRadio.toPreset(c.number!!); go(VoiceTarget.MEDIA, "Радио"); say("Станция ${c.number}")
                    }
                    !tunerThere() -> {}
                    else -> {
                        radioOn(); go(VoiceTarget.MEDIA, "Радио")
                        speak(if (c.intent == VoiceIntent.RADIO_NAME) "Такой станции нет в ваших: сохраните её в Медиа, Радио" else "Не нашёл такую станцию")
                    }
                }
            }
            // --- navigation
            VoiceIntent.NAV_ROUTE -> {
                val q = c.query
                if (q == null) { awaitingDestination = true; armedUntil = SystemClock.elapsedRealtime() + 8000; beep(); say("Куда едем?") }
                else {
                    say("Ищу: $q" + (c.via?.let { " (через $it — добавьте в навигаторе)" } ?: ""))
                    Nav.search(app, Nav.pkg(app, c.app), q, route = true)
                }
            }
            VoiceIntent.NAV_SEARCH, VoiceIntent.NAV_NEARBY -> {
                val q = c.query ?: c.target ?: return say("Что найти?")
                say("Ищу: $q")
                Nav.search(app, Nav.pkg(app, c.app), q, route = false)
            }
            VoiceIntent.NAV_HOME, VoiceIntent.NAV_WORK -> {
                val key = if (c.intent == VoiceIntent.NAV_HOME) "home" else "work"
                val p = prefs(app)
                val lat = p.getFloat("${key}Lat", Float.NaN); val lon = p.getFloat("${key}Lon", Float.NaN)
                val pkg = Nav.pkg(app, c.app)
                when {
                    !lat.isNaN() && !lon.isNaN() -> { say(if (key == "home") "Едем домой" else "Едем на работу"); Nav.routeTo(app, pkg, lat.toDouble(), lon.toDouble()) }
                    else -> speak("Сначала скажите «запомни это место как ${if (key == "home") "дом" else "работу"}», когда будете там")
                }
            }
            VoiceIntent.NAV_SAVE_PLACE -> {
                val g = kg.forester.sg.data.Repo.gps.value
                val key = if (c.target == "work") "work" else "home"
                if (g?.lat == null || g.lon == null) speak("Нет координат GPS")
                else {
                    prefs(app).edit().putFloat("${key}Lat", g.lat.toFloat()).putFloat("${key}Lon", g.lon.toFloat()).apply()
                    speak(if (key == "home") "Запомнил дом" else "Запомнил работу")
                }
            }
            VoiceIntent.NAV_TRAFFIC -> { Nav.traffic(app, Nav.pkg(app, c.app)); say("Пробки") }
            VoiceIntent.NAV_OPEN -> { c.app?.let { openApp(it) } ?: kg.forester.sg.ui.openNavigator(app); say("Навигатор") }
            // no navigator takes these from outside: open it and let its own assistant do it
            VoiceIntent.NAV_CANCEL, VoiceIntent.NAV_ETA, VoiceIntent.NAV_SOUND_OFF, VoiceIntent.NAV_SOUND_ON -> {
                kg.forester.sg.ui.openNavigator(app)
                speak("Скажите навигатору: «Слушай, Алиса, " + when (c.intent) {
                    VoiceIntent.NAV_CANCEL -> "отмени маршрут»"
                    VoiceIntent.NAV_ETA -> "сколько ехать»"
                    VoiceIntent.NAV_SOUND_OFF -> "выключи звук»"
                    else -> "включи звук»"
                })
            }
            VoiceIntent.NAV_WHERE -> whereAmI()
            // --- our app
            VoiceIntent.SCREEN -> runCatching { VoiceTarget.valueOf(c.target ?: "") }.getOrNull()?.let { go(it, screenName(it)) } ?: say("Не понял: ${c.text}")
            VoiceIntent.FULL_SCREEN -> {
                if (c.target == "nav") Shortcuts.list.value.firstOrNull { it.icon == "navigation" }?.let { Shortcuts.launch(app, it.copy(split = false)) }
                else Shortcuts.exitSplit(app)
                say("Весь экран")
            }
            VoiceIntent.READ_VALUE -> readValue(c.target ?: "")
            VoiceIntent.APP_OPEN -> {
                val q = c.query.orEmpty()
                // every app's name loads its resources (seconds on a weak unit): looked up off the main thread, answered on it
                appLookup = scope.launch {
                    val a = Shortcuts.installedApps(app, icons = false).firstOrNull { similar(it.label.lowercase(), q) || it.label.lowercase().startsWith(q) }
                    main.post { if (a != null) { say(a.label); openApp(a.pkg) } else say("Не нашёл приложение «$q»") }
                }
            }
            VoiceIntent.CANCEL -> say("Хорошо")
            VoiceIntent.HELP -> speak("Например: поехали домой, громче, следующая, найди заправку, какая температура")
            VoiceIntent.UNSUPPORTED -> speak("Это я пока не умею")
        }
    }

    private fun screenName(t: VoiceTarget) = when (t) {
        VoiceTarget.HOME -> "Главная"; VoiceTarget.DRIVE -> "Динамика"; VoiceTarget.FUEL -> "Расход"
        VoiceTarget.GEARBOX -> "АКПП"; VoiceTarget.BATTERY -> "Аккумулятор"; VoiceTarget.DTC -> "Ошибки"; VoiceTarget.MEDIA -> "Медиа"
    }

    private fun needSessions() = "Разрешите приложению доступ к уведомлениям: Настройки → Звук и голос"

    /** Answers that matter (values, what plays) are spoken too, not only shown. */
    private fun speak(t: String) { say(t); Speech.say(t) }

    private fun openApp(pkg: String) {
        Shortcuts.ofPackage(app, pkg)?.let { Shortcuts.launch(app, it); return }
        app.packageManager.getLaunchIntentForPackage(pkg)?.let { runCatching { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            ?: say("Приложение не установлено")
    }

    private val MUSIC_APPS = listOf("ru.yandex.music", "com.uma.musicvk", "com.spotify.music", "com.google.android.apps.youtube.music")
    private const val YANDEX_MUSIC = "ru.yandex.music"

    /**
     * Played by the own player's Yandex Music (signed in here): asked for in Yandex Music, or with no app named while Media
     * is on Yandex; «Моя волна» always (only Yandex has it).
     */
    private fun onYandex(c: VoiceCommand): Boolean = YaAuth.signedIn(app) &&
        (c.app == YANDEX_MUSIC || (c.app == null && (kg.forester.sg.data.Repo.settings.mediaSource == "yandex" || c.query == "Моя волна")))

    private fun playOnYandex(c: VoiceCommand) {
        val q = c.query.orEmpty()
        source("yandex")
        when {
            q == "Моя волна" -> { YaMusic.playWave(app); say("Моя волна") }
            q == "Мне нравится" && c.focus == MediaFocus.FAVORITES -> scope.launch(Dispatchers.Main) { say(YaMusic.playLiked(app)) }
            else -> { say("Ищу: $q"); scope.launch(Dispatchers.Main) { say(YaMusic.playFound(app, q, c.focus)) } }
        }
    }

    /** "Включи группу Кино": the standard play-from-search intent of the music app, else its search screen. */
    private fun playFromSearch(c: VoiceCommand) {
        val q = c.query.orEmpty()
        if (q.isBlank()) return run(VoiceCommand(VoiceIntent.PLAY))
        if (onYandex(c)) return playOnYandex(c)
        // YouTube: its search with the results, the app has no "play from search" for videos
        if (c.app == "com.google.android.youtube") {
            say("Ищу на ютубе: $q")
            val search = Intent(Intent.ACTION_SEARCH).setPackage(c.app).putExtra("query", q).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { app.startActivity(search) }.isSuccess) return
            val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { app.startActivity(Intent(web).setPackage(c.app)) }.isSuccess || runCatching { app.startActivity(web) }.isSuccess) return
            say("Не нашёл ютуб на магнитоле")
            return
        }
        val pkg = c.app ?: Shortcuts.list.value.firstOrNull { it.pkg in MUSIC_APPS }?.pkg ?: MUSIC_APPS.firstOrNull { Shortcuts.isInstalled(app, it) }
        val i = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(android.app.SearchManager.QUERY, q)
        val ms = android.provider.MediaStore.Audio::class
        when (c.focus) {
            MediaFocus.ARTIST -> i.putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, android.provider.MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE).putExtra(android.provider.MediaStore.EXTRA_MEDIA_ARTIST, q)
            MediaFocus.ALBUM -> i.putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, android.provider.MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE).putExtra(android.provider.MediaStore.EXTRA_MEDIA_ALBUM, q)
            MediaFocus.TRACK -> i.putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio").putExtra(android.provider.MediaStore.EXTRA_MEDIA_TITLE, q)
            MediaFocus.GENRE -> i.putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, android.provider.MediaStore.Audio.Genres.ENTRY_CONTENT_TYPE).putExtra("android.intent.extra.genre", q)
            MediaFocus.PLAYLIST, MediaFocus.FAVORITES -> i.putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, android.provider.MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE).putExtra("android.intent.extra.playlist", q)
            else -> i.putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
        }
        if (pkg != null) i.setPackage(pkg)
        say("Ищу: $q")
        if (i.resolveActivity(app.packageManager) != null && runCatching { app.startActivity(i) }.isSuccess) return
        val ctl = MediaSessions.controller(app)?.takeIf { pkg == null || it.packageName == pkg }
        if (ctl != null) { ctl.transportControls.playFromSearch(q, android.os.Bundle()); return }
        val web = when (pkg) {
            "com.spotify.music" -> "spotify:search:" + Uri.encode(q)
            "ru.yandex.music" -> "https://music.yandex.ru/search?text=" + Uri.encode(q)
            else -> null
        }
        if (web != null) runCatching { app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(web)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        else say("Не нашёл, чем включить «$q»")
    }

    /** Volume to [n] steps (or [percent] of the maximum): the unit's own when it has one, Android's elsewhere. */
    private fun setVolume(n: Int, percent: Boolean) {
        val v = audio.volume
        val max = (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = voiceVolumePlan(v.mcu, n, percent, max) // FYT volume goes 0…40
        scope.launch {
            when (v.set(target)) {
                VolumeSet.DONE -> say("Громкость $target")
                VolumeSet.UNKNOWN_LEVEL -> say("Не знаю текущую громкость, скажите громче или тише")
                VolumeSet.NOT_READY -> say(UNIT_NOT_READY)
            }
        }
    }

    private fun muteMusic(on: Boolean) {
        if (audio.volume.mute(on)) say(if (on) "Без звука" else "Звук включён") else say(UNIT_NOT_READY)
    }

    /** "Какая температура", "сколько бензина"…: the value spoken. */
    private fun readValue(t: String) {
        if (kg.forester.sg.data.I18n.english) return readValueEn(t)
        val e = kg.forester.sg.data.Repo.live.value
        val trip = kg.forester.sg.data.Repo.trip.value
        val ru = java.util.Locale("ru")
        // the unit agreeing with the number (91 градус, 92 градуса, 95 градусов), so the screen and the voice say it right
        fun n(x: Number?, vararg forms: String) = x?.let {
            val v = Math.round(it.toDouble())
            "$v ${forms.getOrElse(SpeechText.plural(kotlin.math.abs(v))) { forms.lastOrNull() ?: "" }}".trim()
        } ?: "нет данных"
        val deg = arrayOf("градус", "градуса", "градусов"); val ago = arrayOf("минуту", "минуты", "минут")
        // the last values are not an answer about now
        if (kg.forester.sg.data.Repo.stale.value && t in SpokenValue.LIVE) return speak("Нет свежих данных от машины")
        speak(when (t) {
            "COOLANT" -> "Двигатель ${n(e.coolantC, *deg)}"
            "INTAKE", "OUTSIDE" -> "Воздух на впуске ${n(e.intakeC, *deg)}"
            // read once in a while on some units: an old one is said with its age
            "ATF" -> kg.forester.sg.data.Repo.tcu.value.let { b -> "Коробка ${n(b?.atfC, *deg)}" + (b?.takeIf { it.atfC != null }
                ?.let { readAgoMin(it.timeMs, System.currentTimeMillis()) }?.let { ", ${n(it, *ago)} назад" } ?: "") }
            // most EJs have no oil sensor: the app's estimate, said as one
            "OIL" -> kg.forester.sg.data.Repo.guard.value.let { g ->
                g.oilC?.let { "Масло ${if (g.oilEstimated) "примерно " else ""}${n(it, *deg)}" } ?: "Нет данных о масле"
            }
            "OILP" -> kg.forester.sg.data.SensorBox.role("oilP")?.let { "Давление масла ${String.format(ru, "%.1f", it)} бар" }
                ?: "Датчика давления масла нет"
            "BATTERY" -> SpokenValue.of("Напряжение", e.batteryV?.let { String.format(ru, "%.1f", it) }, "вольт")
            "SPEED" -> if (kg.forester.sg.data.DistanceUnits.miles) "Скорость ${n(kg.forester.sg.data.SpeedShown.kmh(e)?.let { kg.forester.sg.data.DistanceUnits.speed(it) }, "миля в час", "мили в час", "миль в час")}" else "Скорость ${n(kg.forester.sg.data.SpeedShown.kmh(e), "километр в час", "километра в час", "километров в час")}"
            "RPM" -> "Обороты ${n(e.rpm, "")}"
            "BOOST" -> SpokenValue.of("Наддув", e.boostBar?.let { String.format(ru, "%.2f", it) }, "бар")
            "FUEL" -> trip.fuelLeftL?.let { "В баке ${n(it, "литр", "литра", "литров")}" } ?: e.fuelLevelPct?.let { "В баке ${n(it, "процент", "процента", "процентов")}" } ?: "Нет данных о топливе: отметьте заправку"
            "RANGE" -> if (kg.forester.sg.data.DistanceUnits.miles) "Хватит на ${n(kg.forester.sg.data.DistanceUnits.distance(trip.rangeKm), "милю", "мили", "миль")}" else "Хватит на ${n(trip.rangeKm, "километр", "километра", "километров")}"
            "CONSUMPTION" -> if (kg.forester.sg.data.DistanceUnits.miles) SpokenValue.of("Расход", trip.trip?.per100?.let { String.format(ru, "%.1f", kg.forester.sg.data.DistanceUnits.consumption(it)) }, "миль на галлон")
                else SpokenValue.of("Расход", trip.trip?.per100?.let { String.format(ru, "%.1f", it) }, "литров на сотню")
            "TRIP" -> if (kg.forester.sg.data.DistanceUnits.miles) "Проехали ${n(kg.forester.sg.data.DistanceUnits.distance(trip.trip?.distanceKm), "милю", "мили", "миль")}" else "Проехали ${n(trip.trip?.distanceKm, "километр", "километра", "километров")}"
            "TIME" -> java.text.SimpleDateFormat("H:mm", ru).format(java.util.Date())
            "VOLUME" -> "Громкость ${audio.volume.level.value ?: (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getStreamVolume(AudioManager.STREAM_MUSIC)}"
            "DTC" -> "Открываю ошибки".also { go(VoiceTarget.DTC, "Ошибки") }
            else -> "Не знаю"
        })
    }

    /** The same in English: one degree, two degrees, in the driver's units, for the head unit's voice. */
    private fun readValueEn(t: String) {
        val e = kg.forester.sg.data.Repo.live.value
        val trip = kg.forester.sg.data.Repo.trip.value
        val g = kg.forester.sg.data.Repo.guard.value
        val facts = CommandsEn.Facts(
            coolantC = e.coolantC, intakeC = e.intakeC, atfC = kg.forester.sg.data.Repo.tcu.value?.atfC,
            atfAgoMin = kg.forester.sg.data.Repo.tcu.value?.let { readAgoMin(it.timeMs, System.currentTimeMillis()) }, oilC = g.oilC, oilEstimated = g.oilEstimated,
            oilBar = kg.forester.sg.data.SensorBox.role("oilP")?.toDouble(), batteryV = e.batteryV, speedKmh = e.speedKmh?.toDouble(), rpm = e.rpm, boostBar = e.boostBar,
            fuelLeftL = trip.fuelLeftL, fuelPct = e.fuelLevelPct, rangeKm = trip.rangeKm?.toDouble(), per100 = trip.trip?.per100?.toDouble(), tripKm = trip.trip?.distanceKm?.toDouble(),
            volume = audio.volume.level.value ?: (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getStreamVolume(AudioManager.STREAM_MUSIC),
            time = java.text.SimpleDateFormat("H:mm", java.util.Locale.US).format(java.util.Date()),
        )
        if (t == "DTC") go(VoiceTarget.DTC, "Ошибки")
        if (kg.forester.sg.data.Repo.stale.value && t in SpokenValue.LIVE) return speak("No fresh data from the car")
        speak(CommandsEn.valueAnswer(t, facts))
    }

    /** Street and city by GPS (needs the network for the address), else the point in the navigator. */
    private fun whereAmI() {
        val g = kg.forester.sg.data.Repo.gps.value
        if (g?.lat == null || g.lon == null) return speak("Нет координат GPS")
        scope.launch {
            val a = runCatching {
                @Suppress("DEPRECATION")
                android.location.Geocoder(app, if (kg.forester.sg.data.I18n.english) java.util.Locale.US else java.util.Locale("ru")).getFromLocation(g.lat, g.lon, 1)?.firstOrNull()
            }.getOrNull()
            val text = a?.let { listOfNotNull(it.thoroughfare, it.subThoroughfare, it.locality).joinToString(", ") }?.ifBlank { null }
            main.post { if (text != null) speak(text) else Nav.routeTo(app, Nav.pkg(app, null), g.lat, g.lon) }
        }
    }

    private fun go(t: VoiceTarget, label: String) {
        // a screen of an add-on that is off: said, not opened (Настройки → «Дополнения» brings it back)
        if (t == VoiceTarget.MEDIA && !kg.forester.sg.addons.Addons.isOn(kg.forester.sg.addons.AddonCatalog.MEDIA)) {
            say("Медиа выключено в дополнениях")
            return
        }
        say(label)
        navigate.value = SystemClock.elapsedRealtime() to t
        val i = app.packageManager.getLaunchIntentForPackage(app.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (i != null) runCatching { app.startActivity(i) }
    }

    /** The platform's volume: on FYT units the MCU's, like the knob; elsewhere Android's stream. */
    private fun volume(steps: Int) {
        if (audio.volume.step(steps)) say(if (steps > 0) "Громче" else "Тише") else say(UNIT_NOT_READY)
    }

    private val audio get() = AudioPlatforms.current(app)

    private val UNIT_NOT_READY = "Магнитола ещё не готова, попробуйте через минуту"

    /**
     * The unit has a tuner of ours to drive; otherwise the voice says what is there and leaves the source alone.
     * [search]: one that only searches for the next station will do.
     */
    private fun tunerThere(search: Boolean = false): Boolean {
        if (if (search) audio.radio.drives else RadioCap.TUNE in audio.radio.caps) return true
        say(NO_TUNER)
        return false
    }

    private val NO_TUNER = "Радио магнитолы недоступно, включите интернет-радио в Медиа"

    /** Media's source as picked by voice; its page follows when it is open. */
    private fun source(s: String) {
        kg.forester.sg.data.Repo.settings.mediaSource = s
        sourcePicked.value++
    }

    private fun quietPlayer() { scope.launch(Dispatchers.Main) { LocalMusic.pause() } }

    /** The radio after the phone's music: the Bluetooth part left first, as Media's own button does it. */
    private fun leaveBt() { if (kg.forester.sg.data.Repo.settings.mediaSource == "bt") audio.bt.leave() }

    /** The unit's radio is what the driver listens to now, on Media's page and at the next start. */
    private fun fmPicked() {
        app.getSharedPreferences("radio", Context.MODE_PRIVATE).edit().putBoolean("internet", false).apply()
        source("radio")
        quietPlayer()
    }

    private fun radioOn() { scope.launch(start = CoroutineStart.UNDISPATCHED) { audio.radio.on() } }

    /** The head unit's own music, radio or Bluetooth audio is what plays now. */
    private fun fytPlaying(): Boolean {
        if (!audio.ownSources) return false
        val androidMusic = (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive
        // FYT radio plays past Android's audio: it counts only while no app plays music
        return Fyt.music.value.playing || (Fyt.appId.value == 1 && !androidMusic)
    }

    /** Some other app holds the music stream (Fyt's player is silent). */
    /**
     * «Включи музыку» on a unit without the FYT player (or with another app's music on): what plays goes on; else
     * the app's own player (where it stopped, or the folder played last), else another player paused in the
     * background, else the media screen to pick something. A bare media key reached nobody when nothing had
     * played since the start, and «Играю» was said over silence.
     */
    private fun playAnything() {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        Fyt.mute(false)
        if (am.isMusicActive) { say("Уже играет"); return }
        if (runCatching { LocalMusic.resume(app) }.getOrDefault(false)) { say("Играю"); return }
        val other = MediaSessions.controller(app)?.takeIf { it.packageName != app.packageName }
        if (other != null) { other.transportControls.play(); say("Играю"); return }
        go(VoiceTarget.MEDIA, "Выберите, что включить")
    }

    private fun otherAppPlaying() = (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive && !Fyt.music.value.playing

    private fun mediaKey(code: Int, label: String) {
        AudioWatch.act("media key $code (voice)")
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        say(label)
    }

    private fun say(text: String) {
        toast.value = SystemClock.elapsedRealtime() to text
    }

    private fun beep() {
        Alerts.beep(70, 150)
    }

    private fun phraseMatches(cmd: String, phrase: String): Boolean {
        val pw = phrase.split(" ").filter { it.isNotBlank() }
        val cw = cmd.split(" ")
        return pw.all { p -> cw.any { similar(it, p) } }
    }

    /** Fuzzy word match: tolerates the recogniser's spelling of unusual words (e.g. brand names). */
    fun similar(a: String, b: String): Boolean {
        if (a == b) return true
        if (a.length < 3 || b.length < 3) return false
        val d = levenshtein(a, b)
        return d <= maxOf(1, b.length / 4) || (b.length >= 5 && (a.startsWith(b.take(4)) || b.startsWith(a.take(4))))
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]; dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }
}

/** A value said aloud. */
internal object SpokenValue {
    /** What is read from the car this moment: old, it is not said ([kg.forester.sg.data.Repo.stale]). Not the speed, which may be the satellites'. */
    val LIVE = setOf("COOLANT", "INTAKE", "OUTSIDE", "ATF", "OIL", "BATTERY", "RPM", "BOOST")

    /** «Напряжение 14,1 вольт»; with nothing to say no unit either (up to 1.0-beta27 «Напряжение нет данных вольт»). */
    fun of(what: String, value: String?, unit: String): String = if (value == null) "$what: нет данных" else "$what $value $unit"
}

/** The speech model didn't come: said as it is, the watchdog ([Voice.ensure]) tries again every half minute. */
private class ModelNotThere(message: String, cause: Throwable) : java.io.IOException(message, cause)

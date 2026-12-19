package kg.forester.sg.service

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import kg.forester.sg.data.Repo
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/**
 * Warnings for the driver (IAM drop, overheating, cold engine revved, maintenance due, low tyre…): a banner on
 * every screen and, if the head unit has a Russian voice, spoken; otherwise a beep. Each warning has an id and
 * is repeated no more often than its cooldown.
 */
object Alerts {
    enum class Level { INFO, WARN, DANGER }

    /** [undoKey]: the banner saying a kind was just switched off ([muteFromBanner]); it offers «Вернуть» for that kind. */
    data class Alert(val id: String, val text: String, val level: Level, val timeMs: Long, val undoKey: String? = null)

    /** The banner shown now (the latest one), null = none. */
    val current = MutableStateFlow<Alert?>(null)
    /** Recent warnings, newest first, for the «Мониторинг» screen. */
    val history = MutableStateFlow<List<Alert>>(emptyList())

    private val lastShown = HashMap<String, Long>()
    private val lastLevel = HashMap<String, Level>()
    /** Kinds whose red warning has come up this trip: one switched off is then only a line in the history. */
    private val dangerSeen = HashSet<String>()
    private var prefs: android.content.SharedPreferences? = null
    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false

    fun init(ctx: Context) {
        if (Repo.settings.voiceAlerts) Speech.prepare(ctx)
        if (prefs == null) {
            // the list survives a restart, so a warning heard while driving can be read later
            val p = ctx.applicationContext.getSharedPreferences("alerts", Context.MODE_PRIVATE).also { prefs = it }
            val saved = runCatching {
                val a = org.json.JSONArray(p.getString("history", "[]"))
                (0 until a.length()).map { i ->
                    val o = a.getJSONObject(i)
                    Alert(o.getString("id"), o.getString("text"), Level.valueOf(o.getString("level")), o.getLong("time"))
                }
            }.getOrDefault(emptyList())
            history.value = (history.value + saved).take(50)
            save()
        }
        if (tts != null) return
        tts = TextToSpeech(ctx.applicationContext) { status ->
            val t = tts ?: return@TextToSpeech
            t.setOnUtteranceProgressListener(progress)
            // like a navigator's voice: over the music, not at the notification volume
            runCatching {
                t.setAudioAttributes(android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
            }
            // onInit comes on the main thread, and the language check is slow (see ttsSetup)
            if (status == TextToSpeech.SUCCESS) ttsSetup.execute { ttsReady = speaksChosen(t) }
        }
    }

    /**
     * The system voices' setup, one at a time: setLanguage and the voice read every voice the engine has over binder,
     * each with a Java-serialised Locale, which held the main thread 4–5 s on weak units (Android 8.1, Google TTS).
     */
    internal val ttsSetup = java.util.concurrent.ThreadPoolExecutor(
        1, 1, 30, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(),
    ) { r -> Thread(r, "tts-setup").apply { isDaemon = true } }.apply { allowCoreThreadTimeOut(true) }

    /**
     * Shows (and says) [text] unless the same [id] was raised less than [cooldownMs] ago; a more serious [level]
     * than last time gets through all the same (a warning must not hold back the danger that follows it).
     */
    fun raise(id: String, text: String, level: Level = Level.WARN, cooldownMs: Long = 10 * 60_000L, speak: Boolean = true, banner: Boolean = true) {
        val now = System.currentTimeMillis()
        synchronized(lastShown) {
            val last = lastShown[id]
            val worse = lastLevel[id]?.let { level > it } ?: false
            if (last != null && now - last < cooldownMs && !worse) return
            lastShown[id] = now
            lastLevel[id] = level
        }
        // the driver's choice for this kind in «Предупреждения»: a red one keeps its history line and its first time a trip
        val key = kg.forester.sg.data.AlertKinds.keyOf(id)
        val danger = level == Level.DANGER
        val route = synchronized(dangerSeen) {
            val first = key !in dangerSeen
            if (danger && (banner || speak)) dangerSeen.add(key)
            kg.forester.sg.data.AlertMute.route(Repo.alertMute.value, key, danger, first)
        }
        if (!route.history) return
        val a = Alert(id, text, level, now)
        if (banner && route.banner) current.value = a
        history.value = (listOf(a) + history.value).take(50)
        save()
        if (!speak || !route.voice || !Repo.settings.voiceAlerts || Repo.settings.demo) return
        // the app's own voice first, then the head unit's TTS, then a beep
        if (Speech.say(text, level = level)) return
        val beepIfNeeded = { if (level != Level.INFO) beep() }
        if (!systemSay(Speech.spoken(text), level == Level.DANGER, onFail = beepIfNeeded)) beepIfNeeded()
    }

    /** A short beep; the tone generator (a native audio session) is released when it has sounded. */
    fun beep(volume: Int = 80, ms: Int = 300) {
        runCatching {
            val g = ToneGenerator(AudioManager.STREAM_NOTIFICATION, volume)
            g.startTone(ToneGenerator.TONE_PROP_BEEP2, ms)
            main.postDelayed({ runCatching { g.release() } }, ms + 100L)
        }
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val utterances = java.util.concurrent.ConcurrentHashMap<String, Utterance>()

    private val progress = object : android.speech.tts.UtteranceProgressListener() {
        override fun onStart(id: String) { utterances[id]?.start() }
        override fun onDone(id: String) { utterances.remove(id)?.done() }
        @Deprecated("Deprecated in Java")
        override fun onError(id: String) { utterances.remove(id)?.fail() }
        override fun onError(id: String, errorCode: Int) { utterances.remove(id)?.fail() }
        // pushed out by a danger: said in part is said, never begun is not
        override fun onStop(id: String, interrupted: Boolean) {
            utterances.remove(id)?.let { if (it.startedOk) it.done() else it.fail() }
        }
    }

    /** The engine doesn't always say what became of a phrase; this looks. */
    private fun watch(id: String, u: Utterance, t0: Long) {
        main.postDelayed({
            if (utterances[id] === u) when (u.look(systemSpeaking(), android.os.SystemClock.elapsedRealtime() - t0)) {
                UtteranceStep.WAIT -> watch(id, u, t0)
                UtteranceStep.FAIL -> { utterances.remove(id); u.fail() }
                UtteranceStep.END -> { utterances.remove(id); u.done() }
            }
        }, 500)
    }

    /** The language was changed: the head unit's voice follows, whether it can or not. */
    fun languageChanged(ctx: Context) {
        val t = tts
        // after the start's own check, never across it
        if (t != null) ttsSetup.execute { ttsReady = speaksChosen(t) }
        if (Repo.settings.voiceAlerts) Speech.prepare(ctx)
    }

    /**
     * Asks the head unit's voice for the chosen language and checks it took it. Some units' engines answer «available»
     * to Russian and go on with an English voice: the phrase came out in English, the engine never said it had started,
     * and after the wait the model said it again in Russian. The voice it has now must be of the language asked for.
     */
    private fun speaksChosen(t: TextToSpeech): Boolean {
        val want = Speech.locale()
        val answer = runCatching { t.setLanguage(want) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        val voiceLang = if (android.os.Build.VERSION.SDK_INT >= 21) runCatching { t.voice?.locale?.language }.getOrNull() else null
        val ok = answer != TextToSpeech.LANG_MISSING_DATA && answer != TextToSpeech.LANG_NOT_SUPPORTED &&
            (voiceLang == null || voiceLang.equals(want.language, ignoreCase = true) || (want.language == "ru" && voiceLang.equals("rus", true)) ||
                (want.language == "en" && voiceLang.equals("eng", true)))
        kg.forester.sg.ssm.SsmTrace.log("system voice: ${runCatching { t.defaultEngine }.getOrNull()} asked $want, answer $answer, voice $voiceLang -> ${if (ok) "used" else "not used"}", keep = true)
        return ok
    }

    /** The head unit's own voice can say the chosen language. */
    val systemReady get() = ttsReady

    /**
     * [spoken] (already through [SpeechText]) by the head unit's own voice; false if it can't. True only means queued:
     * [onFail] comes if it isn't said after all, [onEnd] when it is over either way (only if true was returned).
     * [urgent]: ahead of the ordinary speech it is saying or has queued (those not begun get their [onFail]).
     */
    fun systemSay(spoken: String, urgent: Boolean = false, onEnd: () -> Unit = {}, onFail: () -> Unit = {}): Boolean {
        if (!ttsReady) return false
        val loud = android.os.Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f) }
        val id = "alert${System.nanoTime()}"
        val flush = systemFlushes(urgent, utterances.values.any { it.urgent })
        val u = Utterance(onEnd, onFail, urgent)
        utterances[id] = u
        val queued = runCatching {
            tts?.speak(spoken, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, loud, id) == TextToSpeech.SUCCESS
        }.getOrDefault(false)
        if (!queued) { utterances.remove(id); return false }
        watch(id, u, android.os.SystemClock.elapsedRealtime())
        return true
    }

    fun systemSpeaking() = ttsReady && runCatching { tts?.isSpeaking == true }.getOrDefault(false)

    private fun save() {
        val p = prefs ?: return
        val a = org.json.JSONArray()
        history.value.forEach {
            a.put(org.json.JSONObject().put("id", it.id).put("text", it.text).put("level", it.level.name).put("time", it.timeMs))
        }
        p.edit().putString("history", a.toString()).apply()
    }

    /** The banner goes away when the condition is over (e.g. the turbo has cooled down). */
    fun clear(id: String) {
        if (current.value?.id == id) current.value = null
    }

    fun dismiss() {
        current.value = null
    }

    /** A new trip: a red warning switched off in «Предупреждения» may come up once more. */
    fun newTrip() {
        synchronized(dangerSeen) { dangerSeen.clear() }
    }

    /**
     * «Не показывать такие» on [a]'s banner: its kind goes off, and in its place a banner says so, where to turn it
     * back on, and offers «Вернуть» while it lasts (the tap may have been a slip on a moving car).
     */
    fun muteFromBanner(a: Alert) {
        if (!bannerMayMute(a)) return
        val key = kg.forester.sg.data.AlertKinds.keyOf(a.id)
        val s = Repo.settings
        s.alertMute = s.alertMute.show(key, false)
        val kind = kg.forester.sg.data.AlertKinds.kind(key)
        val text = when {
            a.level == Level.DANGER || kind?.canBeDanger == true ->
                "«${kind?.title ?: a.text.take(40)}»: опасное покажется только раз за поездку. $WHERE"
            kind != null -> "«${kind.title}» больше не показывается. $WHERE"
            else -> "Такие предупреждения больше не показываются. $WHERE"
        }
        current.value = Alert(MUTED_ID, text, Level.INFO, System.currentTimeMillis(), undoKey = key)
    }

    /**
     * Whether [a]'s banner offers «Не показывать такие»: never on a red one. A danger kind is switched off only in
     * Мониторинг → «Предупреждения», where the row says what still comes through (once a trip, always in the journal).
     */
    fun bannerMayMute(a: Alert): Boolean = a.level != Level.DANGER && a.undoKey == null && a.id != MUTED_ID

    /** «Вернуть» on that banner. */
    fun undoMute(key: String) {
        val s = Repo.settings
        s.alertMute = s.alertMute.show(key, true)
        if (current.value?.undoKey == key) current.value = null
    }

    private const val MUTED_ID = "muted"
    const val WHERE = "Вернуть: Мониторинг → Предупреждения"
}

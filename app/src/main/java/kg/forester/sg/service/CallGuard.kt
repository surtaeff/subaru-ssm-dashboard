package kg.forester.sg.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import kg.forester.sg.ssm.SsmTrace

/**
 * A phone call through the head unit (Bluetooth hands-free) needs the unit's only microphone. While the assistant
 * keeps its own capture open, many units hand the call silence: the other side stops hearing the driver. So the
 * assistant lets go of the microphone for the whole call and takes it back a few seconds after it ends.
 *
 * Head units seldom say "a call" the Android way: the unit's own Bluetooth app (com.nwd.* on NWD units) talks to its
 * own module and the audio mode may never change. So whatever the unit gives counts:
 * - the audio mode (ringing, in call, in communication: the FYT Bluetooth app, messengers);
 * - on Android 10+ another app recording with a call source, or any other app that starts recording after the
 *   assistant (Android 10 lets both record and gives the sound to the app on screen, often ours, and the call hears
 *   silence), for as long as it records;
 * - a call's or a ringtone's sound playing;
 * - our player held back by a short focus loss (the Bluetooth app taking the sound), not by our own voice;
 * - Android's hands-free client audio or a SCO link up.
 * Each change goes to the log, with NWD's mcu_current_source, to see on a unit which of them it gives.
 *
 * Some of these show only the start of a call. On an NWD unit (Allwinner K2401, Android 14, 2026-11-26 log of
 * DMHB8RKL) the Bluetooth app records for 1 to 5 s, or a call's sound plays for 5 to 7 s, and then nothing at all
 * tells that the call goes on: audio mode 0, no recorder, no SCO. The assistant took the microphone back 2 s later,
 * in the middle of the call, and the other side stopped hearing the driver. So the hold after the signs is chosen by
 * what was seen ([CallHold]):
 * - a firm sign (an audio mode, a call source recording, hands-free or SCO audio) ends with the call: 3 s after it;
 * - a call's or a ringtone's sound with nothing firm: up to [FAINT_HOLD_MS] from the start;
 * - another app recording for [RECORDER_MIN_MS] or more, nothing else: [RECORDER_HOLD_MS] after it stops. That is all
 *   DMHB8RKL's unit shows of most calls («another app records (source 1)», mode 0, 1 to 34 s), but it is also what
 *   Alice or a voice message looks like: 5 min covers most calls (60 s brought the assistant back in the middle of a
 *   longer one), and after Alice the music usually comes back, which ends the hold at once;
 * - our player held back, or a recorder that went within a second: 3 s, as before;
 * - another app that records to recognise speech ([SPEECH_SOURCE]: Alice, the unit's own assistant): 3 s too. The calls in
 *   the logs were recorded with the sources 1 and 7, never with this one. And a call's sound shorter than [SOUND_MIN_MS]
 *   is a beep: on a TEYES (2026-12-31) an assistant recorded with source 6 for a moment, beeped twice for a second with
 *   a call's sound, and ours stayed deaf for the 15 minutes of a call.
 * The long holds end early when the music that stopped during the call plays again (the unit gives the sound back).
 *
 * The same unit keeps its Bluetooth app's call state in a system setting ([UnitPhone], `bt_phone_status`): 0 with no
 * call, 2 while it dials or rings, 3 while it talks (beta16 log of 2026-11-30, two calls). The call was still not
 * heard with the assistant letting go of the microphone 30 ms after the Bluetooth app began to record, so this is
 * taken as a firm sign: it may come before that app opens the microphone, and it ends with the call.
 */
object CallGuard {
    /** After the call: the hang-up tone and the unit switching the audio back, before the microphone is opened again. */
    internal const val AFTER_CALL_MS = 3000L
    /** A call seen by its sound or ringtone only: the microphone stays free this long from the first sign. */
    internal const val FAINT_HOLD_MS = 15 * 60_000L
    /** Another app recording this long (and nothing more) counts as a call's start (see [CallHold]). */
    internal const val RECORDER_MIN_MS = 1000L
    /** ... and keeps the microphone free this long after that recorder is gone. */
    internal const val RECORDER_HOLD_MS = 5 * 60_000L
    /** A call's sound this long (and nothing more) counts as a call's start: 5 and 7 s in the logs, an assistant's beep takes 1 s. */
    internal const val SOUND_MIN_MS = 3000L
    /** A look without the sound in between: the loop asks every 0.4 to 1 s. */
    private const val SOUND_GAP_MS = 2000L
    /** The music silent this long during a call: its return then ends a long hold (see [CallHold]). */
    internal const val MEDIA_QUIET_MS = 5000L
    /** Another app's capture on this long is no call but a voice service always on: listened over after that. */
    internal const val RECORDER_MAX_MS = 20 * 60_000L
    /** The same for one that recognises speech: it waits for its name all day, and a phrase is over sooner. */
    internal const val SPEECH_MAX_MS = 2 * 60_000L
    internal const val SPEECH_SOURCE = MediaRecorder.AudioSource.VOICE_RECOGNITION
    /** The unit's call state stuck this long on one value is no call any more (see [UnitPhone]). */
    internal const val UNIT_CALL_MAX_MS = 90 * 60_000L
    private const val NWD_PHONE = "bt_phone_status"
    private const val MAX_LINES = 80
    private const val OTHER_APP = "another app records"
    private const val OTHER_SPEECH = "$OTHER_APP (source $SPEECH_SOURCE)"
    private const val HFP_AUDIO = "android.bluetooth.headsetclient.profile.action.AUDIO_STATE_CHANGED"
    private const val HFP_CALL = "android.bluetooth.headsetclient.profile.action.AG_CALL_CHANGED"
    private const val EXTRA_STATE = "android.bluetooth.profile.extra.STATE"
    private const val HFP_AUDIO_CONNECTED = 2

    /** Another app's capture as Android shows it (on 10+ without the app, but with these). */
    internal data class Rec(val session: Int, val source: Int)

    /** The call going on now, or the last one, and the hold after it. */
    private val hold = CallHold()
    private val unitPhone = UnitPhone()
    @Volatile private var holdSaid = false
    /** Our capture's session while the assistant holds the microphone, 0 when it doesn't. */
    @Volatile private var ours = 0
    private val lock = Any()
    /** Other apps' captures that are no call: on before ours began (a voice service always on). */
    private val ignored = HashSet<Int>()
    /** When each other capture was first seen. */
    private val firstSeen = HashMap<Int, Long>()
    private var looked = false
    @Volatile private var playerHeld = false
    @Volatile private var playerHeldMs = 0L
    @Volatile private var hfpAudio = false
    @Volatile private var scoAudio = false
    @Volatile private var started = false
    private var said: List<String>? = null
    private var mcuSaid: String? = null
    private var mcuMs = 0L
    private var lines = 0

    /** What told of the call last time one was seen, for the log and the status line. */
    @Volatile var signs: List<String> = emptyList()
        private set

    /** Only other apps recording, nothing that says a call: the status line says so instead of "a call". */
    val otherAppOnly: Boolean get() = signs.isNotEmpty() && signs.all { it.startsWith(OTHER_APP) }

    /** True during a call and for a short while after it. Cheap enough to ask a few times a second. */
    fun active(ctx: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        val s = look(ctx, now)
        val media = mediaPlaying(ctx)
        if (s.isNotEmpty()) {
            // signs after the hold of the last ones: a new call, its hold counts from now
            if (hold.seen(now, s, media)) { holdSaid = false; SettingsDiff.begin(ctx) }
            signs = s
            return true
        }
        SettingsDiff.check(ctx, now - hold.startMs)
        val on = hold.on(now, media)
        if (hold.releasedByMedia()) line("call guard: the music plays again after the call, the microphone taken back")
        if (on && hold.long && now - hold.lastSignMs >= AFTER_CALL_MS && !holdSaid) {
            holdSaid = true
            line("call guard: the call shows no more (it showed only its start: ${hold.kind}), the microphone stays free " +
                "up to ${(hold.endMs() - now + 59_999) / 60_000} min, less if the music comes back")
        }
        return on
    }

    /** Music playing now, not our own voice: its return after a call ends a long hold (see [CallHold]). */
    private fun mediaPlaying(ctx: Context): Boolean = runCatching {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        (am?.isMusicActive == true && !Speech.speaking) || LocalMusic.state.value.playing || Fyt.music.value.playing
    }.getOrDefault(false)

    /** Minutes left of a long hold once the call's signs are gone, 0 when none. */
    fun holdMinutesLeft(): Int = hold.minutesLeft(SystemClock.elapsedRealtime())

    /** The driver wants the assistant back now (switched it on, restarted it): a long hold ends. */
    fun forget() {
        if (hold.forget()) line("call guard: the hold after a call ended by the driver")
    }

    /**
     * Signs that may show only the start of a call: another app recording with a plain source, a call's or a
     * ringtone's sound, our player held back. The audio mode, a call source, hands-free and SCO last as long as it.
     */
    internal fun faint(signs: List<String>): Boolean = signs.all {
        it.startsWith(OTHER_APP) || it == CALL_SOUNDS || it == RINGTONE || it == PLAYER_HELD
    }

    internal const val CALL_SOUNDS = "a call sounds"
    internal const val RINGTONE = "a ringtone sounds"
    internal const val PLAYER_HELD = "our player held back"

    /**
     * One call, from its first sign, and the hold after its last one, by the kind of signs seen (the strongest so
     * far): see [CallGuard]. Signs that come while a hold is on belong to the same call. Pure, for the tests.
     */
    internal class CallHold {
        enum class Kind { NONE, RECORDER, CALL, FIRM }

        var kind = Kind.NONE
            private set
        var startMs = 0L
            private set
        var lastSignMs = 0L
            private set
        private var recFirstMs = 0L
        private var recLastMs = 0L
        private var soundFirstMs = 0L
        private var soundLastMs = 0L
        /** The music was silent for [MEDIA_QUIET_MS] at some point of this call: its return is the call's end. */
        private var mediaQuiet = false
        /** Since when the music is silent now, 0 while it plays. */
        private var quietSinceMs = 0L
        private var released = false
        private var releasedNow = false

        /** A hold that outlasts the signs ([kind] RECORDER or CALL). */
        val long: Boolean get() = kind == Kind.RECORDER || kind == Kind.CALL

        /** Signs at [now]; true when they start a new call. */
        @Synchronized fun seen(now: Long, signs: List<String>, mediaPlaying: Boolean): Boolean {
            val fresh = lastSignMs == 0L || released || now >= endMs()
            if (fresh) {
                kind = Kind.NONE; startMs = now; recFirstMs = 0L; recLastMs = 0L; soundFirstMs = 0L; soundLastMs = 0L; mediaQuiet = false; quietSinceMs = 0L; released = false
            }
            if (CALL_SOUNDS in signs) {
                if (soundFirstMs == 0L || now - soundLastMs > SOUND_GAP_MS) soundFirstMs = now
                soundLastMs = now
            }
            var k = when {
                signs.any { !faint(listOf(it)) } -> Kind.FIRM
                RINGTONE in signs || (CALL_SOUNDS in signs && soundLastMs - soundFirstMs >= SOUND_MIN_MS) -> Kind.CALL
                else -> Kind.NONE
            }
            if (signs.any { it.startsWith(OTHER_APP) && it != OTHER_SPEECH }) {
                if (recFirstMs == 0L) recFirstMs = now
                recLastMs = now
                if (k == Kind.NONE && recLastMs - recFirstMs >= RECORDER_MIN_MS) k = Kind.RECORDER
            }
            if (k > kind) kind = k
            media(now, mediaPlaying)
            lastSignMs = now
            return fresh
        }

        /** The microphone still the call's at [now], no sign seen now; [mediaPlaying]: music plays. */
        @Synchronized fun on(now: Long, mediaPlaying: Boolean): Boolean {
            if (lastSignMs == 0L || released) return false
            val back = media(now, mediaPlaying)
            if (now - lastSignMs < AFTER_CALL_MS) return true
            if (long && back) { released = true; releasedNow = true; return false }
            return now < endMs()
        }

        /**
         * The music at [now]: true when it plays again after a silence of [MEDIA_QUIET_MS] in this call (a pause between
         * two songs is shorter, a call's is the call's length).
         */
        private fun media(now: Long, playing: Boolean): Boolean {
            if (!playing) {
                if (quietSinceMs == 0L) quietSinceMs = now
                if (now - quietSinceMs >= MEDIA_QUIET_MS) mediaQuiet = true
                return false
            }
            quietSinceMs = 0L
            return mediaQuiet
        }

        /** Once, after [on] ended the hold because the music came back. */
        @Synchronized fun releasedByMedia(): Boolean = releasedNow.also { releasedNow = false }

        @Synchronized fun endMs(): Long = when (kind) {
            Kind.CALL -> startMs + FAINT_HOLD_MS
            Kind.RECORDER -> lastSignMs + RECORDER_HOLD_MS
            else -> lastSignMs + AFTER_CALL_MS
        }

        @Synchronized fun minutesLeft(now: Long): Int {
            if (!long || released || lastSignMs == 0L || now - lastSignMs < AFTER_CALL_MS || now >= endMs()) return 0
            return ((endMs() - now + 59_999) / 60_000).toInt().coerceAtLeast(1)
        }

        /** The driver ended the hold: true when there was a long one. */
        @Synchronized fun forget(): Boolean {
            val had = long && !released && lastSignMs != 0L
            released = true
            return had
        }
    }

    /**
     * Our capture has begun with [session]: other apps' captures already seen at the last look (when there was no
     * call) are no call. One that came up since may be the call starting this very moment, so it still counts.
     */
    fun capturing(ctx: Context, session: Int) {
        ours = session
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val ids = recorders(am).map { it.session }.filter { it != session }
        synchronized(lock) { ids.filter { it in firstSeen }.forEach { ignored += it } }
    }

    fun released() { ours = 0 }

    /** Our player held back by a short focus loss (another app took the sound for a while), not by our own voice. */
    fun playerHeld(on: Boolean) {
        if (on == playerHeld) return
        playerHeld = on
        playerHeldMs = SystemClock.elapsedRealtime()
        line("call guard: our player ${if (on) "held back by a short focus loss" else "free again"}")
    }

    private fun recorders(am: AudioManager): List<Rec> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        runCatching { am.activeRecordingConfigurations.map { Rec(it.clientAudioSessionId, it.clientAudioSource) } }.getOrNull().orEmpty()
    else emptyList()

    private fun look(ctx: Context, now: Long): List<String> {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return emptyList()
        listen(ctx)
        val mode = runCatching { am.mode }.getOrDefault(AudioManager.MODE_NORMAL)
        val others = recorders(am).filter { it.session != ours }
        val sounds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            runCatching { am.activePlaybackConfigurations.map { it.audioAttributes.usage } }.getOrNull().orEmpty() else emptyList()
        val bt = when {
            hfpAudio -> "Bluetooth hands-free audio on"
            scoAudio -> "Bluetooth SCO audio on"
            else -> null
        }
        val phone = runCatching { android.provider.Settings.System.getString(ctx.contentResolver, NWD_PHONE) }.getOrNull()
        val unitCall = synchronized(unitPhone) {
            val was = unitPhone.last
            unitPhone.see(phone, now).also { if (phone != null && was != null && phone != was) line("call guard: $NWD_PHONE $was -> $phone") }
        }
        val s = synchronized(lock) {
            val ids = others.map { it.session }.toSet()
            firstSeen.keys.retainAll(ids)
            ignored.retainAll(ids)
            for (id in ids) firstSeen.getOrPut(id) { now }
            // what records when the assistant first looks is there for its own reasons (a call already on is rare)
            if (!looked) { looked = true; ignored += ids }
            callSigns(mode, others, ignored, firstSeen, sounds, playerHeld && now - playerHeldMs < RECORDER_MAX_MS, bt, now) +
                listOfNotNull(unitCall)
        }
        note(ctx, s, mode, others, now)
        return s
    }

    /** Each sign of a call, in words for the log; empty when nothing tells of one. */
    internal fun callSigns(mode: Int, others: List<Rec>, ignored: Set<Int>, firstSeen: Map<Int, Long>, sounds: List<Int>,
                           playerHeld: Boolean, bt: String?, now: Long): List<String> {
        val s = ArrayList<String>()
        if (mode > AudioManager.MODE_NORMAL) s += "audio mode $mode"
        for (r in others) when {
            isCallSource(r.source) -> s += "a call records (source ${r.source})"
            r.session !in ignored && now - (firstSeen[r.session] ?: now) < (if (r.source == SPEECH_SOURCE) SPEECH_MAX_MS else RECORDER_MAX_MS) -> s += "$OTHER_APP (source ${r.source})"
        }
        if (sounds.any { it == AudioAttributes.USAGE_VOICE_COMMUNICATION || it == AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING }) s += "a call sounds"
        if (AudioAttributes.USAGE_NOTIFICATION_RINGTONE in sounds) s += "a ringtone sounds"
        if (playerHeld) s += "our player held back"
        if (bt != null) s += bt
        return s
    }

    /**
     * The head unit's own call state says a call is on ([UnitPhone], NWD's `bt_phone_status`), whatever the assistant
     * does: the ECU loop lets go of the cable for the call (EcuService.callPause). Cheap, any thread.
     */
    fun unitCallOn(ctx: Context): Boolean {
        val v = runCatching { android.provider.Settings.System.getString(ctx.contentResolver, NWD_PHONE) }.getOrNull() ?: return false
        return synchronized(unitPhone) { unitPhone.see(v, SystemClock.elapsedRealtime()) } != null
    }

    /**
     * A head unit's own call state in a system setting (NWD: `bt_phone_status`, 0 no call, 2 dialling or ringing,
     * 3 talking). What it reads at the first look is taken for «no call» too (a call on just as the app starts is rare,
     * and a unit whose idle value is not 0 must not keep the assistant deaf); one value held for [UNIT_CALL_MAX_MS] is
     * stuck, no call. Pure, for the tests.
     */
    internal class UnitPhone {
        private var idle: String? = null
        var last: String? = null
            private set
        private var sinceMs = 0L

        /** The setting [v] at [now] (null: the unit has none): the sign of a call going on, or null. */
        fun see(v: String?, now: Long): String? {
            if (v == null) return null
            if (idle == null) idle = v
            if (v != last) { last = v; sinceMs = now }
            if (v == "0" || v == idle || now - sinceMs >= UNIT_CALL_MAX_MS) return null
            return "the unit's phone in a call ($NWD_PHONE $v)"
        }
    }

    internal fun isCallSource(source: Int) = when (source) {
        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        MediaRecorder.AudioSource.VOICE_CALL,
        MediaRecorder.AudioSource.VOICE_UPLINK,
        MediaRecorder.AudioSource.VOICE_DOWNLINK -> true
        else -> false
    }

    /** Every change of what is seen goes to the log; the NWD source setting too, the one thing such a unit may change. */
    @Synchronized private fun note(ctx: Context, s: List<String>, mode: Int, others: List<Rec>, now: Long) {
        if (now - mcuMs >= 2000) {
            mcuMs = now
            val v = runCatching { android.provider.Settings.System.getString(ctx.contentResolver, "mcu_current_source") }.getOrNull()
            if (v != null && v != mcuSaid) {
                if (mcuSaid != null) line("call guard: mcu_current_source $mcuSaid -> $v" +
                    // the unit's radio went off: whether something of ours did it (8N9TN2Y8, 2026-12-27)
                    if (mcuSaid == "4") " (by us: ${AudioWatch.recent()})" else "")
                mcuSaid = v
            }
        }
        if (s == said) return
        val first = said == null
        said = s
        if (first && s.isEmpty()) return
        line("call guard: " + (if (s.isEmpty()) "no call" else s.joinToString("; ")) +
            " (mode $mode, other recorders ${others.map { it.source }}, mcu_current_source=${mcuSaid ?: "-"})")
    }

    @Synchronized private fun line(msg: String) {
        if (lines >= MAX_LINES) return
        lines++
        SsmTrace.log(msg, keep = true)
    }

    /**
     * What the unit's own settings say during a call, for a sent log: the system and global settings at a call's first
     * sign and what changed 20 s and 2 min later. An NWD unit shows a call in nothing else we look at; one of these
     * may be its call state, a better end of the call than [FAINT_HOLD_MS]. Only the first calls of a run.
     */
    internal object SettingsDiff {
        private const val MAX_CALLS = 3
        private const val MAX_KEYS = 12
        private val CHECKS = longArrayOf(20_000L, 120_000L)
        private var calls = 0
        private var before: Map<String, String?>? = null
        private var next = 0

        @Synchronized fun begin(ctx: Context) {
            if (calls >= MAX_CALLS) { before = null; return }
            calls++
            before = runCatching { read(ctx) }.getOrNull()
            next = 0
        }

        @Synchronized fun check(ctx: Context, sinceStartMs: Long) {
            val b = before ?: return
            if (next >= CHECKS.size || sinceStartMs < CHECKS[next]) return
            val at = CHECKS[next++] / 1000
            val now = runCatching { read(ctx) }.getOrNull() ?: return
            val d = diff(b, now)
            SsmTrace.log("call guard: settings $at s after the call's start: " + (if (d.isEmpty()) "no change" else d.joinToString("; ")), keep = true)
            if (next >= CHECKS.size) before = null
        }

        private fun read(ctx: Context): Map<String, String?> {
            val out = HashMap<String, String?>()
            for ((tag, uri) in listOf("system" to android.provider.Settings.System.CONTENT_URI, "global" to android.provider.Settings.Global.CONTENT_URI)) {
                runCatching {
                    ctx.contentResolver.query(uri, arrayOf("name", "value"), null, null, null)?.use { c ->
                        while (c.moveToNext() && out.size < 2000) out["$tag.${c.getString(0)}"] = c.getString(1)
                    }
                }
            }
            return out
        }

        /** The keys that came, went or changed, as `key a -> b`; the clock and screen keys that move all the time left out. */
        fun diff(a: Map<String, String?>, b: Map<String, String?>): List<String> = (a.keys + b.keys).sorted()
            .filter { a[it] != b[it] && !it.contains("screen_brightness") && !it.endsWith("time") && !it.contains("_time_") }
            .take(MAX_KEYS)
            .map { "$it ${a[it]?.take(30) ?: "-"} -> ${b[it]?.take(30) ?: "-"}" }
    }

    /** Android's own hands-free client (units that pair the phone through Android's Bluetooth): the call's audio link. */
    private fun listen(ctx: Context) {
        if (started) return
        started = true
        val f = IntentFilter().apply { addAction(HFP_AUDIO); addAction(HFP_CALL); addAction(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) }
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    HFP_AUDIO -> {
                        hfpAudio = i.getIntExtra(EXTRA_STATE, 0) == HFP_AUDIO_CONNECTED
                        line("call guard: hands-free audio ${if (hfpAudio) "on" else "off"}")
                    }
                    HFP_CALL -> line("call guard: hands-free call changed")
                    AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED -> {
                        val on = i.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, 0) == AudioManager.SCO_AUDIO_STATE_CONNECTED
                        if (on != scoAudio) line("call guard: SCO audio ${if (on) "on" else "off"}")
                        scoAudio = on
                    }
                }
            }
        }
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(ctx.applicationContext, r, f, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        }.onFailure { line("call guard: no Bluetooth broadcasts: $it") }
    }
}

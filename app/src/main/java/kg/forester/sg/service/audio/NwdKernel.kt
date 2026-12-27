package kg.forester.sg.service.audio

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import kg.forester.sg.service.AudioWatch
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/*
 * NWD's own switchboard. com.nwd.kernel tells in the system settings which source the speakers have ("mcu_current_source")
 * and changes it when asked by a broadcast. The phone's music has no source of its own: it plays under Android's (0). There
 * is a source -125 for the phone's calls, and asking for it silences the amplifier: only 0 and 4 are ever asked for here.
 * The names and values are those that open projects for these units agree on (StradaOS, calm-launcher, gdm-launcher,
 * radio-plus-open, litedash, nwd-canallinone); up to beta27 the action went out without its "com.nwd.action." and nobody
 * heard it, while the log said the source had been changed.
 */
internal const val NWD_ANDROID = 0
internal const val NWD_RADIO = 4
internal const val NWD_CHANGE_SOURCE = "com.nwd.action.ACTION_REQUEST_CHANGE_SOURCE"
internal const val NWD_EXTRA_SOURCE = "extra_source_id"
internal const val NWD_KERNEL = "com.nwd.kernel"
/** An app of the unit's comes or goes: its number, 1 it comes, the event. */
internal const val NWD_APP_IN_OUT = "com.nwd.action.ACTION_APP_IN_OUT"
internal const val NWD_EXTRA_APP = "extra_app_id"
private const val NWD_GAP_MS = 3000L
private const val NWD_SWITCH_MS = 2500L

/**
 * The source to ask NWD's kernel for, or null for no request. Only a unit that is on Android (0) or the radio (4)
 * is switched, and not twice within three seconds: a second request while the first is under way restarts the radio.
 */
internal fun nwdSourceRequest(current: Int?, wantRadio: Boolean, lastMs: Long, now: Long): Int? {
    val want = if (wantRadio) NWD_RADIO else NWD_ANDROID
    if (current != NWD_ANDROID && current != NWD_RADIO) return null
    if (current == want || now - lastMs < NWD_GAP_MS) return null
    return want
}

/** The source as the kernel reads it: a byte, an int is ignored. */
internal fun nwdSourceExtra(source: Int): Byte = source.toByte()

internal object NwdKernel {
    private val lock = Mutex()
    @Volatile private var lastMs = -10_000L
    /** The Bluetooth part pausing the phone as it is left ([NwdBt.leave]): the radio is asked for only after that. */
    @Volatile var leaving: Job? = null

    private fun setting(ctx: Context, name: String): Int? =
        runCatching { Settings.System.getString(ctx.contentResolver, name)?.trim()?.toIntOrNull() }.getOrNull()

    /** Who has the speakers, null when the unit doesn't tell. */
    fun source(ctx: Context): Int? = setting(ctx, "mcu_current_source")

    /** What of Android's sound the unit lets through, by bits ([NWD_ARM_BT] the phone's music). */
    fun arm(ctx: Context): Int? = setting(ctx, "nwd_arm_volume_type")

    fun musicActive(ctx: Context): Boolean =
        runCatching { (ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive }.getOrDefault(false)

    /** The unit's side for the log. */
    fun state(ctx: Context): String =
        "source ${source(ctx) ?: "-"}, arm ${arm(ctx) ?: "-"}, unit mute ${setting(ctx, "mcu_mute_state") ?: "-"}, music active ${musicActive(ctx)}"

    /**
     * Asks for the radio's source or Android's and waits for it; true when the unit is there. What must be safe before it is
     * made safe first ([SourceSwitch]): with our player still holding the audio focus NWD's system may end the app.
     */
    suspend fun request(ctx: Context, radio: Boolean, why: String): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val want = if (radio) NWD_RADIO else NWD_ANDROID
            if (source(ctx) == want) return@withLock true
            val rest = lastMs + NWD_GAP_MS - now()
            if (rest > 0) delay(rest)
            if (nwdSourceRequest(source(ctx), radio, lastMs, now()) == null) {
                SsmTrace.log("nwd: $why: source ${source(ctx) ?: "not told"}, $want not asked for", keep = true)
                return@withLock source(ctx) == want
            }
            if (!SourceSwitch.prepare(ctx, radio, why)) return@withLock false
            // it may have changed while that was made safe
            val src = nwdSourceRequest(source(ctx), radio, lastMs, now()) ?: return@withLock source(ctx) == want
            val before = state(ctx)
            lastMs = now()
            AudioWatch.act("nwd source $src")
            runCatching {
                ctx.sendBroadcast(Intent(NWD_CHANGE_SOURCE).setPackage(NWD_KERNEL).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    .putExtra(NWD_EXTRA_SOURCE, nwdSourceExtra(src)))
            }.onFailure { SsmTrace.log("nwd: $why: source $src not asked for: $it", keep = true) }
            val until = now() + NWD_SWITCH_MS
            while (source(ctx) != want && now() < until) delay(100)
            val there = source(ctx) == want
            SsmTrace.log("nwd: $why: source $src asked for, ${if (there) "taken" else "NOT taken"} after ${now() - lastMs} ms; before: $before; after: ${state(ctx)}", keep = true)
            there
        }
    }

    private fun now() = SystemClock.elapsedRealtime()
}

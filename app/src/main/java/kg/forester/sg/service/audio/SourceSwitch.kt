package kg.forester.sg.service.audio

import android.content.Context
import android.os.SystemClock
import kg.forester.sg.CrashHistory
import kg.forester.sg.RunTrail
import kg.forester.sg.service.LocalMusic
import kg.forester.sg.service.Speech
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Before a head unit is asked for another source. On NWD the system is known to end an app that still holds the audio
 * focus when the radio takes the speakers (gdm-launcher), so nothing may hang on this process living on:
 * the player is paused and gives its focus back, our voice has finished, 600 ms pass, and meanwhile the trip, the fuel
 * count, the drive's CSV, the settings and the journal's end are on the disk.
 */
internal object SourceSwitch {
    /** The running service's: the trip and the CSV written now. */
    @Volatile var saveDrive: (() -> Unit)? = null

    const val FOCUS_GAP_MS = 600L
    private const val QUIET_WAIT_MS = 8000L
    /** Alive this long after the request: the switch didn't end us. */
    private const val WATCH_MS = 10_000L
    private const val FILE = "source-switch.txt"
    private const val TAIL_CHARS = 24_000

    /** False: our own sound didn't stop, so the source must not be asked for. [toRadio]: the speakers go away from Android. */
    suspend fun prepare(ctx: Context, toRadio: Boolean, why: String): Boolean {
        if (toRadio) {
            withContext(Dispatchers.Main) { runCatching { LocalMusic.letGoOfFocus() }.onFailure { SsmTrace.log("source switch: the player didn't let go: $it", keep = true) } }
            if (!quiet()) { SsmTrace.log("source switch: $why: our own sound goes on, not asked for", keep = true); return false }
        }
        withContext(Dispatchers.IO) { save(ctx, why) }
        // something of ours may have begun to sound while the disk was busy
        if (toRadio && loud()) { SsmTrace.log("source switch: $why: our own sound is back, not asked for", keep = true); return false }
        return true
    }

    private fun loud() = Speech.speaking || LocalMusic.state.value.playing

    /** Nothing of ours has sounded for [FOCUS_GAP_MS]; a phrase that is being said holds a focus of its own and is let finish. */
    private suspend fun quiet(): Boolean {
        val began = SystemClock.elapsedRealtime()
        var since = began
        while (true) {
            delay(50)
            val now = SystemClock.elapsedRealtime()
            if (loud()) since = now
            if (now - since >= FOCUS_GAP_MS) return true
            if (now - began > QUIET_WAIT_MS) return false
        }
    }

    private fun save(ctx: Context, why: String) {
        val t0 = SystemClock.elapsedRealtime()
        runCatching { saveDrive?.invoke() }.onFailure { SsmTrace.log("source switch: the trip wasn't saved: $it", keep = true) }
        // what apply() still holds in memory: an empty commit waits until it is on the disk
        for (p in listOf("settings", "music", "radio")) runCatching { ctx.getSharedPreferences(p, Context.MODE_PRIVATE).edit().commit() }
        SsmTrace.log("source switch: $why: trip, log and settings saved in ${SystemClock.elapsedRealtime() - t0} ms", keep = true)
        RunTrail.note("source switch: $why")
        val f = File(ctx.filesDir, FILE)
        runCatching { f.writeText(SsmTrace.lines().takeLast(TAIL_CHARS)) }
        audioScope.launch(Dispatchers.IO) { delay(WATCH_MS); runCatching { f.delete() } }
    }

    /** At the process start: the run before ended within [WATCH_MS] of a switch, so its journal's end goes into this one's. */
    fun afterRestart(ctx: Context) {
        val f = File(ctx.filesDir, FILE)
        if (!f.isFile) return
        val tail = runCatching { f.readText() }.getOrDefault("")
        f.delete()
        val said = "the run before ended within ${WATCH_MS / 1000} s of asking the unit for another source"
        CrashHistory.add(said)
        SsmTrace.log("$said; its journal up to then:\n$tail\n--- end of it ---", keep = true)
    }
}

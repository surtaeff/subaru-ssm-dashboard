package kg.forester.sg.service

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import kg.forester.sg.ssm.SsmTrace

/**
 * A phone goes to sleep with the screen off, and the log of the drive with it: 7XNZ9E2R (Honor, Android 15, 2026-12-30) stood
 * still for 230 and 73 s with the cable in and the engine running. While the ECU answers, the phone's CPU is kept awake; the
 * lock runs out by itself [HOLD_MS] after the last sample. Not on a head unit: its sleep is the ignition's business.
 */
class LinkAwake(private val hold: (Long) -> Unit) {
    private var heldAt = NONE

    /** An ECU sample at [nowMs] (monotonic). The lock is taken again every [RENEW_MS], not at each of ten samples a second. */
    @Synchronized
    fun sample(nowMs: Long) {
        if (heldAt != NONE && nowMs - heldAt in 0 until RENEW_MS) return
        heldAt = nowMs
        hold(HOLD_MS)
    }

    companion object {
        const val HOLD_MS = 60_000L
        const val RENEW_MS = 20_000L
        private const val NONE = Long.MIN_VALUE

        fun of(ctx: Context): LinkAwake {
            val app = ctx.applicationContext
            val lock = runCatching { app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sg:link").apply { setReferenceCounted(false) } }.getOrNull()
            var told = false
            return LinkAwake { ms ->
                if (lock != null && !HeadUnitSign.headUnit(app)) runCatching { lock.acquire(ms) }
                    .onFailure { if (!told) { told = true; SsmTrace.log("the phone cannot be kept awake: $it") } }
            }
        }
    }
}

/**
 * Android (or the maker's own power saving, which looks at no lock) froze the app while the ECU was being read: the log has a
 * hole, and only the driver can allow the work in the background. Kept until the next time the app is on the screen.
 */
object FreezeNote {
    /** Shorter ones are left alone: a hole of a few seconds is not worth a question. */
    const val LEAST_MS = 20_000L
    /** The ECU counts as being read when its last sample came this shortly before the freeze. */
    const val FRESH_MS = 5_000L
    private const val PREFS = "diag"
    private const val KEY = "frozenLinkedMs"

    /** When the last ECU sample came, by uptimeMillis, the clock of [kg.forester.sg.MainWatch]. */
    @Volatile var sampleAt = 0L

    /** Whether a freeze of [frozenMs] that ended at [nowMs] cut into the reading of the ECU, last heard at [sampleAt]. */
    fun cut(frozenMs: Long, nowMs: Long, sampleAt: Long): Boolean =
        frozenMs >= LEAST_MS && sampleAt > 0 && sampleAt >= nowMs - frozenMs - FRESH_MS

    /** Called by the watch when it wakes from a freeze. */
    fun frozen(ctx: Context, frozenMs: Long, nowMs: Long = SystemClock.uptimeMillis()) {
        if (!cut(frozenMs, nowMs, sampleAt) || HeadUnitSign.headUnit(ctx)) return
        SsmTrace.log("the freeze cut into the reading of the ECU", keep = true)
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // the longest one until the driver has seen it
        p.edit().putLong(KEY, maxOf(frozenMs, p.getLong(KEY, 0L))).apply()
    }

    fun pending(ctx: Context): Long = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY, 0L)
    fun seen(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()

    fun unrestricted(ctx: Context): Boolean =
        runCatching { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }.getOrDefault(true)

    /** «3 мин 50 с», «45 с». */
    fun words(ms: Long): String { val s = (ms + 500) / 1000; return if (s < 60) "$s с" else "${s / 60} мин ${s % 60} с" }
}

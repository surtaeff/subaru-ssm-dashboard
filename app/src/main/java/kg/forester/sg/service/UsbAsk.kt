package kg.forester.sg.service

/**
 * When the app may ask Android for a USB device. Android has two windows of its own for the same cable: «Открыть
 * CarPulse для управления устройством?» on plug-in, and the one an app calls up with requestPermission. An OK without
 * the tick in the first erases the choice kept by the tick in the second (UsbConfirmActivity, Android 10-13), so with
 * both on screen at once the driver ticks one, presses OK in the other and is asked again on every start (Антон,
 * 2026-12-25 in TG). A kept choice gives the access itself, a moment after the device shows in the list.
 *
 * So the system goes first: the app asks only when there is still no access after [graceMs] with itself in front, or
 * [awayMs] when something else is (the system's own window, or another app: they look the same from here). Then again
 * no sooner than [againMs] and [MAX] times a connection at most: each request puts one more window on top.
 */
class UsbAsk(private val graceMs: Long = GRACE_MS, private val awayMs: Long = AWAY_MS, private val againMs: Long = AGAIN_MS) {
    private class Wait(val since: Long) { var askedAt = -1L; var times = 0 }

    private val waits = HashMap<String, Wait>()
    private var lastAsk = -1L

    /** The devices on USB now: one that went is asked for anew when it comes back. */
    @Synchronized fun present(names: Set<String>) { waits.keys.retainAll(names) }

    /** No access to [name] at [now] (elapsedRealtime): true when the app is to ask for it, which counts as asked. */
    @Synchronized fun due(name: String, now: Long, inFront: Boolean): Boolean {
        val w = waits.getOrPut(name) { Wait(now) }
        val ok = when {
            w.times >= MAX -> false
            w.times > 0 -> now - w.askedAt >= againMs
            else -> now - w.since >= if (inFront) graceMs else awayMs
        }
        // one window at a time: two devices (the cable and a board) one after the other
        if (!ok || (lastAsk >= 0 && now - lastAsk < BETWEEN_MS)) return false
        w.askedAt = now
        w.times++
        lastAsk = now
        return true
    }

    /** Access to [name] is there: what to write in the log, null when it was never waited for. */
    @Synchronized fun granted(name: String, now: Long): String? = waits.remove(name)?.let { w ->
        val s = (now - w.since) / 1000
        if (w.times == 0) "access came by itself in $s s" else "access given in $s s, asked ${w.times}x"
    }

    /** The driver asked to connect by hand: at once, and counted anew. */
    @Synchronized fun again() { waits.replaceAll { _, _ -> Wait(-awayMs) }; lastAsk = -1L }

    companion object {
        const val GRACE_MS = 6_000L
        const val AWAY_MS = 20_000L
        const val AGAIN_MS = 60_000L
        const val BETWEEN_MS = 5_000L
        const val MAX = 3
    }
}

package kg.forester.sg.service

/**
 * How the screen is pressed, a line a minute in the log. On a bench a phone's panel pressed by itself while the cable to the ECU
 * was at work, and a finger could not scroll: a log had no trace of it, and from outside it looks like a fault of the app.
 */
class TouchStats(private val say: (String) -> Unit) {
    private var from = 0L
    private var downAt = 0L
    private var presses = 0
    private var brief = 0
    private var most = 0

    fun down(now: Long) {
        if (presses > 0 && now - from >= SPAN_MS) {
            if (presses >= MANY) say("touches: $presses in ${(now - from) / 1000} s, $brief shorter than $BRIEF_MS ms, up to $most at once")
            presses = 0; brief = 0; most = 0
        }
        if (presses == 0) from = now
        presses++; downAt = now
        if (most == 0) most = 1
    }

    /** One more finger, or what the panel takes for one, beside those already there: [count] in all. */
    fun more(count: Int) { presses++; if (count > most) most = count }

    fun up(now: Long) { if (now - downAt < BRIEF_MS) brief++ }

    companion object {
        const val SPAN_MS = 60_000L
        const val BRIEF_MS = 40L
        /** Fewer in a minute are just somebody using the app. */
        const val MANY = 40
    }
}

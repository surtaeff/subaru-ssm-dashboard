package kg.forester.sg.data

/**
 * The usual time between the readings of a source, from the readings themselves: 64-144 ms while the ECU streams,
 * 0.5-2 s with plain requests, 1-3 s on an ELM327. The median, so a single hole doesn't move it; the larger of the last
 * fifteen intervals' and the last three's, so a link that has just become slower is known as such after two readings.
 */
class UsualGap {
    private val gaps = LongArray(KEEP)
    private var count = 0

    /** When the newest reading came, [NONE] before the first. */
    @Volatile var lastMs = NONE
        private set

    @Synchronized fun tick(nowMs: Long) {
        val before = lastMs
        lastMs = nowMs
        if (before == NONE || nowMs < before) return
        gaps[count % KEEP] = nowMs - before
        count++
    }

    /** The readings have ended: the time until the next one is no interval. The usual one is kept, the source may be back as it was. */
    @Synchronized fun pause() { lastMs = NONE }

    @Synchronized fun reset() { lastMs = NONE; count = 0 }

    /** The usual interval, 0 while there have been fewer than three. */
    @Synchronized fun ms(): Long {
        if (count < 3) return 0L
        return maxOf(median(minOf(count, KEEP)), median(3))
    }

    /** Of the newest [n]. */
    private fun median(n: Int): Long {
        val a = LongArray(n) { gaps[(count - 1 - it) % KEEP] }
        a.sort()
        return a[n / 2]
    }

    companion object {
        const val NONE = Long.MIN_VALUE
        private const val KEEP = 15
    }
}

/**
 * Are the values on the screens still the car's of now? The link says CONNECTED through a silence of seconds (a mute ECU,
 * a cable that has lost its answers), and the last reading then looked like a live one: 68 holes of 2.5-6 s in the logs of
 * 1.0-beta24 alone, none of them shown. Old after three usual intervals of this link ([UsualGap]) and never before
 * [MIN_MS]: the stream itself pauses 1-2 s for the transmission, and an ELM327 brings a reading every 1-3 s.
 */
class SampleAge {
    private val usual = UsualGap()

    fun sample(nowMs: Long) = usual.tick(nowMs)

    /** The values were wiped (the link is gone, the demo is over): dashes are not old. */
    fun lost() = usual.pause()

    /** How old the newest reading may be. */
    fun limitMs(): Long = usual.ms().let { if (it == 0L) FIRST_MS else (it * 3).coerceIn(MIN_MS, MAX_MS) }

    fun stale(nowMs: Long): Boolean {
        val last = usual.lastMs
        return last != UsualGap.NONE && nowMs - last >= limitMs()
    }

    companion object {
        const val MIN_MS = 2000L
        const val MAX_MS = 10_000L
        /** While the link's pace is not known yet. */
        const val FIRST_MS = 4000L
    }
}

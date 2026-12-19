package kg.forester.sg.service

/**
 * C-05: the SSM1 values with their reads counted. The loop kept the last value of a read that failed (`?: continue`)
 * and published it again every round with a fresh time, so a value that stopped answering (a loose K-line, an
 * address the unit doesn't stream) stood still on the gauges, in the log and in the rules for good.
 *
 * Now a value read every round ([fast]: rpm, speed, throttle) goes after [FAST_MISSES] failed reads in a row (two
 * rounds, about 1–2 s at SSM1's pace), one read in turn after [SLOW_MISSES] failed turns of its own (about three
 * of its rounds), and one no longer asked for (unticked on «Датчики») at once. A read whose byte the conversion
 * refuses counts as failed.
 */
class Ssm1Values {
    private val values = HashMap<String, Double>()
    private val misses = HashMap<String, Int>()

    /** A read of [key]: its value, or null when the read failed or gave nothing usable. */
    fun read(key: String, value: Double?) {
        if (value == null) { misses[key] = (misses[key] ?: 0) + 1; return }
        values[key] = value
        misses[key] = 0
    }

    /**
     * The values still good: [fast] the keys read every round, [asked] every key the loop still reads (the fast
     * ones, the snapshot's slower ones, the ticked ones).
     */
    fun fresh(fast: Set<String>, asked: Set<String>): Map<String, Double> {
        val gone = values.keys.filter { k ->
            val m = misses[k] ?: 0
            k !in asked || m >= if (k in fast) FAST_MISSES else SLOW_MISSES
        }
        gone.forEach { values.remove(it); misses.remove(it) }
        return HashMap(values)
    }

    companion object {
        const val FAST_MISSES = 2
        const val SLOW_MISSES = 3
    }
}

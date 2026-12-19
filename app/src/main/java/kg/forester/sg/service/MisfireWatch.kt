package kg.forester.sg.service

/**
 * The ECU's misfire counters per cylinder (RomRaider's «Roughness Monitor Cylinder #1…#6», P63/P64/P69/P70/P151/P152,
 * capability byte 55: 6 of the 11 ROMs in the logs report them). How a counter runs (a window or a sum since the key,
 * where it resets) isn't documented, so only its rises count: a drop is a reset, never a negative count.
 * Fed only with the engine warm and past the start; [reset] when it isn't, so the warm-up's misfires and a restart's
 * new counts don't add up.
 */
class MisfireWatch(private val windowMs: Long = 60_000L) {
    enum class Verdict { NONE, ONE, SEVERAL }

    data class Result(val verdict: Verdict, val cylinder: Int = 0, val counts: List<Int> = emptyList())

    private var last: List<Int?>? = null
    private val rises = ArrayDeque<Pair<Long, IntArray>>()

    fun reset() { last = null; rises.clear() }

    /** One sample of the counters (null = not read this time); what the last [windowMs] say. */
    fun feed(counts: List<Int?>, now: Long): Result {
        val prev = last
        last = counts
        if (prev != null && prev.size == counts.size) {
            val d = IntArray(counts.size) { i ->
                val a = prev[i]; val b = counts[i]
                if (a == null || b == null || b < a) 0 else (b - a).coerceAtMost(MAX_STEP)
            }
            if (d.any { it > 0 }) rises.addLast(now to d)
        }
        while (rises.isNotEmpty() && now - rises.first().first > windowMs) rises.removeFirst()
        val sum = IntArray(counts.size)
        for ((_, d) in rises) for (i in d.indices) sum[i] += d[i]
        val sorted = sum.withIndex().sortedByDescending { it.value }
        val top = sorted.firstOrNull() ?: return Result(Verdict.NONE)
        val second = sorted.getOrNull(1)?.value ?: 0
        // one cylinder far ahead of the rest is that cylinder's: a dead one's 40 a minute with the odd count the crank
        // signal puts next door (2 there) said nothing at all while «the others» had to stay at 1 or less
        return when {
            top.value >= ONE && second <= maxOf(1, top.value / 4) -> Result(Verdict.ONE, top.index + 1, sum.toList())
            sum.count { it >= SEVERAL } >= 2 -> Result(Verdict.SEVERAL, 0, sum.toList())
            else -> Result(Verdict.NONE, 0, sum.toList())
        }
    }

    companion object {
        /** One cylinder this many in a minute while the others stay at 0–1: its plug, coil or injector. */
        const val ONE = 5
        /** Two or more cylinders this many each: something they share (fuel, air, the mixture). */
        const val SEVERAL = 3
        /** A jump bigger than this in one sample is a counter that started over high, not misfires. */
        private const val MAX_STEP = 50
    }
}

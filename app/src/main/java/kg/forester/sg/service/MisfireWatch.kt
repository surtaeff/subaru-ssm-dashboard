package kg.forester.sg.service

/**
 * The ECU's misfire counters per cylinder (RomRaider's «Roughness Monitor Cylinder #1…#6», P63/P64/P69/P70/P151/P152,
 * capability byte 55: 6 of the 11 ROMs in the logs report them). How a counter runs (a window or a sum since the key,
 * where it resets) isn't documented, so only its rises count: a drop is a reset, never a negative count.
 * Fed only with the engine warm and past the start; [reset] when it isn't, so the warm-up's misfires and a restart's
 * new counts don't add up.
 *
 * Plain requests read the counters about once a second (EcuService, SlowRound), the samples in between carry the last
 * read; a counter not read this time (null) keeps its last read as the base for [HOLD_MS], so the rise across that
 * gap still counts. Only the rises are summed, so how often they are read doesn't change the minute's count.
 *
 * How many are a fault: the factory sets P0301–P0304 at more than 1.0 % of the ignitions in 1000 revolutions (Impreza
 * 2006, docs/knowledge/factory-manuals.md). Five a minute, the whole rule up to beta27, is 0.3 % at idle and next to
 * nothing on the move. A dead cylinder misses 25 %.
 */
class MisfireWatch(private val windowMs: Long = 60_000L) {
    enum class Verdict { NONE, ONE, SEVERAL }

    /** [heavy]: from [SHARE] of the ignitions on, a fault by the factory's measure; fewer are worth a remark. */
    data class Result(val verdict: Verdict, val cylinder: Int = 0, val counts: List<Int> = emptyList(), val heavy: Boolean = false)

    /** Each counter's last read and when; a list of another length (another engine) starts them over. */
    private var last: Array<Pair<Int, Long>?> = emptyArray()
    private val rises = ArrayDeque<Pair<Long, IntArray>>()
    private val revs = ArrayDeque<Pair<Long, Int>>()
    private var revSum = 0L

    fun reset() { last = emptyArray(); rises.clear(); revs.clear(); revSum = 0L }

    /** One sample of the counters (null = not read this time) at [rpm]; what the last [windowMs] say. */
    fun feed(counts: List<Int?>, now: Long, rpm: Int? = null): Result {
        if (rpm != null) { revs.addLast(now to rpm); revSum += rpm }
        while (revs.isNotEmpty() && now - revs.first().first > windowMs) revSum -= revs.removeFirst().second
        if (last.size != counts.size) last = arrayOfNulls<Pair<Int, Long>>(counts.size)
        val d = IntArray(counts.size) { i ->
            val b = counts[i] ?: return@IntArray 0
            val a = last[i]
            last[i] = b to now
            if (a == null || now - a.second > HOLD_MS || b < a.first) 0 else (b - a.first).coerceAtMost(MAX_STEP)
        }
        if (d.any { it > 0 }) rises.addLast(now to d)
        while (rises.isNotEmpty() && now - rises.first().first > windowMs) rises.removeFirst()
        val sum = IntArray(counts.size)
        for ((_, d) in rises) for (i in d.indices) sum[i] += d[i]
        // every cylinder fires once in two revolutions. Never more than the factory's own window of 1000 of them: should the
        // counter be that window's and start over with it, the share of a whole fast minute would never be reached
        val perRev = counts.size / 2f
        val window = if (revs.isEmpty()) 0f else minOf(revSum.toFloat() / revs.size * windowMs / 60_000f, 1000f)
        val heavy = sum.sum() >= SHARE * perRev * window
        val sorted = sum.withIndex().sortedByDescending { it.value }
        val top = sorted.firstOrNull() ?: return Result(Verdict.NONE)
        val second = sorted.getOrNull(1)?.value ?: 0
        // one cylinder far ahead of the rest is that cylinder's: a dead one's 40 a minute with the odd count the crank
        // signal puts next door (2 there) said nothing at all while «the others» had to stay at 1 or less
        return when {
            top.value >= ONE && second <= maxOf(1, top.value / 4) -> Result(Verdict.ONE, top.index + 1, sum.toList(), heavy)
            sum.count { it >= SEVERAL } >= 2 -> Result(Verdict.SEVERAL, 0, sum.toList(), heavy)
            else -> Result(Verdict.NONE, 0, sum.toList())
        }
    }

    companion object {
        /** One cylinder this many in a minute while the others stay at 0–1: its plug, coil or injector. */
        const val ONE = 5
        /** Two or more cylinders this many each: something they share (fuel, air, the mixture). */
        const val SEVERAL = 3
        const val SHARE = 0.01f
        /** A jump bigger than this in one sample is a counter that started over high, not misfires. */
        private const val MAX_STEP = 50
        /** A counter's last read is its base this long (a few slow rounds); older, the next read starts it over. */
        const val HOLD_MS = 10_000L
    }
}

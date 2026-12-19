package kg.forester.sg.service

/**
 * The slow round of plain requests: the ECU's own values that only a count over a minute takes (the misfire counters,
 * EngineGuard.slowRoles) are asked about once a second, not in every round. On the K-line each address costs 4 bytes a
 * round (3 in the request, 1 in the answer): the 4 counters of a four (6 of an H6) made every round 13–16 % longer, so
 * the gauges moved less often, for values MisfireWatch only takes the rises of.
 *
 * A round leaves them out ([plan]) until [EVERY_MS] have passed since the start of the last round that read them
 * ([answered]); a round that didn't answer leaves them due, so the next one asks again. That is one read at most
 * [EVERY_MS] plus one round apart: under 2 s on any cable that reads a round in under a second. In between, their last
 * values stand (Repo.rrValues keeps them), and a count that hasn't moved adds no rise.
 *
 * A stream (A8 01) can't leave an address out of some of its frames: there they ride along, 1 byte a frame (stopping
 * the stream to read them apart is what a fragile ECU falls silent on, see StreamCare). A cable of one address per
 * request has SlowPoll, which already asks them in turn with the rest.
 */
internal class SlowRound(private val everyMs: Long = EVERY_MS) {
    /** The start of the last round that read them; null: never yet (the first round asks them). */
    private var lastMs: Long? = null
    /** The start of the round now asking them, until it answers. */
    private var askedMs: Long? = null

    /** Whether a round starting at [now] asks the slow ones. */
    fun due(now: Long): Boolean = lastMs.let { it == null || now - it >= everyMs || now < it }

    /**
     * The addresses of the slow ones a round starting at [now] leaves for later: none when they are due (then that round
     * is noted as asking them), else all of [slow].
     */
    fun later(slow: Set<Int>, now: Long): Set<Int> {
        if (slow.isEmpty()) return emptySet()
        if (!due(now)) return slow
        askedMs = now
        return emptySet()
    }

    /** [read] for a round starting at [now]: without [slow] unless they are due (see [later]). */
    fun plan(read: IntArray, slow: Set<Int>, now: Long): IntArray {
        val out = later(slow, now)
        return if (out.isEmpty()) read else read.filter { it !in out }.toIntArray()
    }

    /** The round that asked them answered: the next ones leave them out for [everyMs] from its start. */
    fun answered() {
        askedMs?.let { lastMs = it }
        askedMs = null
    }

    /** The round that asked them got no answer: still due. */
    fun lost() { askedMs = null }

    companion object {
        /** About once a second: a rise in a counter is seen within 2 s, the minute's count is the same. */
        const val EVERY_MS = 1000L
    }
}

package kg.forester.sg.ssm

/**
 * A value the ECU answers for but never fills: the alternator duty read 0 on all 13 ECU/ROM pairs of the logs (2 to
 * 1809 samples each, engines running), so «Генератор» sat at 0 % and the log column said nothing. One value the same
 * for [minMs] while the engine went from idle (≤1200 rpm) to driving (≥2500 rpm) is no reading: given as null («—»
 * on the cards, empty in the log) until it moves. A real one moves between idle and 2500 rpm (the pedal can't stay
 * put from idle to 2500 either). A wastegate is judged by boost instead (see [feed]): its 0 % off boost is real.
 *
 * [zeroIsNone]: a 0 is no reading until another value has come. The alternator duty is one: 0 in each of the 6,084
 * reads of the logs up to 2026-12 (19 cars, the engine known to run in 3,824 of them), so its first five minutes of
 * «0 %» were as untrue as the rest.
 */
class DeadValue(private val minMs: Long = 5 * 60_000L, private val zeroIsNone: Boolean = false) {
    private var value: Float? = null
    private var since = 0L
    private var idleSeen = false
    private var revsSeen = false

    var dead = false
        private set

    /** Another value than 0 has come. */
    var seen = false
        private set

    /**
     * [v] as it is, or null while it is a dead one. A missing sample ([v] null) changes nothing. [busy]: when a live
     * value must have moved, where that isn't 2500 rpm: a wastegate's is boost (its 0 % through a gentle drive at
     * 2500 rpm is a real 0, and it read «—»). [known]: the value stands in this very unit's own definition, so it is given
     * even while it stands still ([dead] only tells of it): an old unit does hold its wastegate at 0 % under boost.
     */
    fun feed(v: Float?, rpm: Int?, now: Long, busy: Boolean? = null, known: Boolean = false): Float? {
        if (v == null) return null
        if (v != 0f) seen = true
        if (v != value || now < since) {
            value = v; since = now; idleSeen = false; revsSeen = false; dead = false
        }
        if (rpm != null) {
            if (rpm in 400..1200) idleSeen = true
            if (busy ?: (rpm >= 2500)) revsSeen = true
        }
        if (!dead && idleSeen && revsSeen && now - since >= minMs) dead = true
        return if (!known && (dead || (zeroIsNone && !seen))) null else v
    }

    fun reset() { value = null; since = 0L; idleSeen = false; revsSeen = false; dead = false; seen = false }
}

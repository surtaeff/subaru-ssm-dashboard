package kg.forester.sg.ssm

/**
 * A value the ECU answers for but never fills: the alternator duty read 0 on all 13 ECU/ROM pairs of the logs (2 to
 * 1809 samples each, engines running), so «Генератор» sat at 0 % and the log column said nothing. One value the same
 * for [minMs] while the engine went from idle (≤1200 rpm) to driving (≥2500 rpm) is no reading: given as null («—»
 * on the cards, empty in the log) until it moves. A real one moves between idle and 2500 rpm (the pedal can't stay
 * put from idle to 2500 either); a wastegate at 0 through a gentle drive is «—» until the first boost, and back.
 */
class DeadValue(private val minMs: Long = 5 * 60_000L) {
    private var value: Float? = null
    private var since = 0L
    private var idleSeen = false
    private var revsSeen = false

    var dead = false
        private set

    /** [v] as it is, or null while it is a dead one. A missing sample ([v] null) changes nothing. */
    fun feed(v: Float?, rpm: Int?, now: Long): Float? {
        if (v == null) return null
        if (v != value || now < since) {
            value = v; since = now; idleSeen = false; revsSeen = false; dead = false
        }
        if (rpm != null) {
            if (rpm in 400..1200) idleSeen = true
            if (rpm >= 2500) revsSeen = true
        }
        if (!dead && idleSeen && revsSeen && now - since >= minMs) dead = true
        return if (dead) null else v
    }

    fun reset() { value = null; since = 0L; idleSeen = false; revsSeen = false; dead = false }
}

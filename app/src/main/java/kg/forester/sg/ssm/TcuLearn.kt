package kg.forester.sg.ssm

/**
 * Subaru's «facilitation of learning control» of a 4EAT after Clear Memory 2 (4AT(diag)-16), walked through step by step:
 * the unit starts it by itself once it has seen the lever go P, R, N, D, N, a full stroke of the gas and D at idle.
 * There is no command for it, so this one only watches (nothing is sent but reads) and counts the seconds.
 *
 * Fed by [see] with what is read; [next] is the driver's own word where there is nothing to read.
 */
class TcuLearn {
    enum class Step { WARM, REVERSE, OFF, ON, P, R, N, D, N2, GAS, START, DRIVE, LEARNING, FINISH }

    enum class Note {
        /** The ignition was back before [OFF_MS]. */
        EARLY,
        /** The lever was in another position than the next one: from P again. */
        ORDER,
        /** The engine was started before the lever and the gas were done: from the ignition off again. */
        ENGINE,
    }

    /** [range]: [TcuSnapshot.range], null not read or between two positions. [gasPct]: the pedal, or the throttle without one. */
    class Seen(val connected: Boolean, val range: String? = null, val rpm: Int? = null, val gasPct: Float? = null)

    var step = Step.WARM
        private set
    var note: Note? = null
        private set
    /** Since when the awaited state lasts: the lever in its position, the line silent. 0: it does not yet. */
    private var sinceMs = 0L
    private var lastMs = 0L
    private var floored = false

    private fun go(to: Step) { step = to; sinceMs = 0L; floored = false }

    private fun back(to: Step, why: Note) { go(to); note = why }

    fun see(s: Seen, now: Long) {
        val slept = lastMs != 0L && now - lastMs > ASLEEP_MS
        val before = lastMs
        lastMs = now
        val running = s.connected && (s.rpm ?: 0) > RUNNING_RPM
        when (step) {
            Step.WARM, Step.REVERSE, Step.LEARNING, Step.FINISH -> Unit
            Step.OFF -> {
                // a head unit falls asleep with the ignition: the silence began when it did
                if (sinceMs == 0L && slept) sinceMs = before
                if (sinceMs == 0L && !s.connected) sinceMs = now
                if (sinceMs != 0L) {
                    if (now - sinceMs >= OFF_MS) { go(Step.ON); note = null }
                    else if (s.connected) back(Step.OFF, Note.EARLY)
                }
            }
            Step.ON -> if (running) back(Step.OFF, Note.ENGINE) else if (s.connected && s.range != null) go(Step.P)
            Step.P, Step.R, Step.N, Step.D, Step.N2 -> if (running) back(Step.OFF, Note.ENGINE) else lever(s.range, now)
            Step.GAS -> {
                val gas = s.gasPct
                if (running) back(Step.OFF, Note.ENGINE)
                else if (gas != null && gas >= FULL_PCT) floored = true
                else if (gas != null && gas <= CLOSED_PCT && floored) go(Step.START)
            }
            Step.START -> if (running) go(Step.DRIVE)
            Step.DRIVE -> if (s.range == "D") go(Step.LEARNING)
        }
    }

    private fun lever(range: String?, now: Long) {
        val at = range?.let { if (it == "P" || it == "N") NEUTRAL else it }
        val i = LEVER.indexOfFirst { it.first == step }
        when (at) {
            LEVER[i].second -> {
                if (sinceMs == 0L) sinceMs = now
                if (now - sinceMs >= HOLD_MS) { note = null; go(Step.entries[step.ordinal + 1]) }
            }
            // still where the last step left it, or on the way
            null, LEVER.getOrNull(i - 1)?.second -> sinceMs = 0L
            // the first one is awaited from wherever the lever stands
            else -> if (i == 0) sinceMs = 0L else back(Step.P, Note.ORDER)
        }
    }

    /** By hand: the engine is warm, everything is switched off, or what can't be read on this car is done. */
    fun next() {
        if (step == Step.FINISH) return
        note = null
        go(Step.entries[step.ordinal + 1])
    }

    /** The pedal has been to the floor: it is to be let go now. */
    val gasFloored: Boolean get() = floored

    /** Seconds left of what is being waited for, null when nothing is counted. */
    fun leftS(now: Long): Int? {
        val whole = when (step) {
            Step.OFF -> OFF_MS
            Step.P, Step.R, Step.N, Step.D, Step.N2 -> HOLD_MS
            else -> return null
        }
        return if (sinceMs == 0L) null else ((whole - (now - sinceMs) + 999) / 1000).toInt().coerceAtLeast(0)
    }

    companion object {
        /** The manual's «30 seconds or more» and «more than 3 seconds», each with a second to spare. */
        const val OFF_MS = 31_000L
        const val HOLD_MS = 4_000L
        /** No [see] for this long: the phone or the head unit slept. */
        const val ASLEEP_MS = 5_000L
        const val RUNNING_RPM = 300
        const val FULL_PCT = 80f
        const val CLOSED_PCT = 15f
        /** The manual's window of the fluid's temperature. */
        val ATF_C = 60..90
        private const val NEUTRAL = "P/N"
        /** The unit tells P and N apart by nothing. */
        private val LEVER = listOf(Step.P to NEUTRAL, Step.R to "R", Step.N to NEUTRAL, Step.D to "D", Step.N2 to NEUTRAL)

        /** Read while it goes: the lever and the fluid's temperature, only what the unit lists. */
        fun addresses(init: EcuInit): IntArray = listOfNotNull(
            TcuParams.RANGE,
            if (init.supports(17, 1)) TcuParams.ATF_NEW else if (init.supports(16, 6)) TcuParams.ATF_OLD else null,
        ).toIntArray()
    }
}

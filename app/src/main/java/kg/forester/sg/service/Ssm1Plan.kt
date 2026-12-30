package kg.forester.sg.service

import kg.forester.sg.ssm.SsmP1Defs

/**
 * What a round of an SSM1 unit asks besides the revs, the speed and the throttle. The unit gives one value at a time, so
 * a turn for everybody alike showed the ignition timing, the airflow and the mixture once in 4 s, as rarely as the
 * coolant (the log of a GF8 of 2026-12-30). Now what lives by the second goes first, what warms up or charges for
 * minutes waits longer, and nothing is forgotten: the longer a value waits against its own [every], the nearer its turn.
 */
class Ssm1Plan {
    private val last = HashMap<String, Int>()
    private var round = 0

    /**
     * The [slots] keys of [keys] to read this round; one never read yet comes before any other. A value wanted every round
     * (the boost of a unit that gives it) brings a slot of its own: the round is 0.12 s longer, the rest wait no longer.
     */
    fun next(keys: List<String>, slots: Int): List<String> {
        round++
        last.keys.retainAll(keys.toSet())
        return keys.sortedByDescending { k -> (last[k]?.let { (round - it).toDouble() } ?: NEVER) / every(k) }
            .take(slots + keys.count { every(it) == 1 }).onEach { last[it] = round }
    }

    companion object {
        private const val NEVER = 10_000.0
        /** Values a round besides the fast ones: with the quick reads of [kg.forester.sg.ssm.SsmP1Client], and without. */
        const val SLOTS_QUICK = 3
        const val SLOTS = 2

        private val LIVE = setOf("MB_ADVS", "MB_ADVSRAW", "MB_TIM", "MB_QA", "MB_QARAW", "MB_O2", "MB_RTRD", "MB_RTRDRAW")

        /** Once in so many rounds, when there is room for all. */
        fun every(key: String): Int {
            val base = SsmP1Defs.baseKey(key)
            return when {
                // the boost builds up and is gone within a second: every round
                base == "MB_MAPREL" -> 1
                base == "MB_TW" || base == "MB_BAROKPA" -> 12
                // the probe's own minimum and maximum, and the battery
                base == "MB_VB" || "min" in key || "max" in key -> 8
                base in LIVE -> 3
                else -> 4
            }
        }
    }
}

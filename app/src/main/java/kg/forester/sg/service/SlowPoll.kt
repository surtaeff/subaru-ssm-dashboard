package kg.forester.sg.service

import kg.forester.sg.ssm.EcuParams

/**
 * Plain requests on a cable that asks one address per request (ELM327: A8 00 and one address fill its single CAN
 * frame). Every address is a request of its own, about 95 ms over Bluetooth, and a list of 28 made one round 2.8 s
 * (VWBNW9VF, JDM Legacy GT 2008 on an alps 8227L with 1 GB, beta15 log of 2026-11-30): the gauges moved once every
 * three seconds.
 *
 * So what moves with the pedal ([PRIORITY]: rpm, speed, gas, boost and manifold pressure, airflow, injection, the
 * mixture and the timing, knock correction; plus [alsoEvery], the ROM's own knock pulls and pressure) is asked every
 * round, the rest [slice] addresses at a time in turn; an address not asked this round keeps the value it last read.
 * Coolant, intake air, battery and the like change over seconds and come back every few rounds. Addresses next to each
 * other (a two- or four-byte value) are asked together. A list the cable can take whole in [slice] more requests is
 * read whole every round, and so is any address with no value yet: the first round, and the one after a lost round
 * ([forget]), read everything.
 */
internal class SlowPoll(private val slice: Int = SLICE) {
    /** More addresses for every round: the ROM's own values the alerts take as they happen (EngineGuard.pedalRoles). */
    var alsoEvery: Set<Int> = emptySet()
        set(v) { if (v != field) { field = v; key = emptyList() } }
    private val last = HashMap<Int, Byte>()
    private var key: List<Int> = emptyList()
    /** Where the turn of the rest goes on next round. */
    private var next = 0
    private var units: List<IntArray> = emptyList()
    /** How many addresses the last short round asked. */
    private var lastAsked = 0

    fun everyRound(a: Int) = a in PRIORITY || a in alsoEvery

    /** The addresses of [read] to ask this round, in [read]'s order. */
    fun plan(read: IntArray): IntArray {
        use(read)
        if (units.sumOf { it.size } <= slice || read.any { it !in last }) return read
        val take = HashSet<Int>()
        var n = 0
        var i = 0
        while (i < units.size && n < slice) {
            val u = units[(next + i) % units.size]
            take += u.toList(); n += u.size; i++
        }
        next = (next + i) % units.size
        return read.filter { everyRound(it) || it in take }.toIntArray().also { lastAsked = it.size }
    }

    /** The bytes for all of [read]: those of [asked] fresh from [got], the others as they last read. */
    fun fill(read: IntArray, asked: IntArray, got: ByteArray): ByteArray {
        asked.forEachIndexed { i, a -> if (i < got.size) last[a] = got[i] }
        return ByteArray(read.size) { last[read[it]] ?: 0 }
    }

    /** A round was lost: no value from before it is shown as new, the next round reads everything. */
    fun forget() = last.clear()

    /** Rounds it takes the rest of [read] to come round once, about: 1 when it is read whole. */
    fun rounds(read: IntArray): Int {
        use(read)
        val rest = units.sumOf { it.size }
        return if (rest <= slice) 1 else (rest + slice - 1) / slice
    }

    /** About how many short rounds take the time of one whole read of [read]: 1 when it is read whole. */
    fun shortRounds(read: IntArray): Int {
        if (rounds(read) == 1 || lastAsked == 0) return 1
        return maxOf(1, Math.round(read.distinct().size.toDouble() / lastAsked).toInt())
    }

    /**
     * A new list: its rest made into runs. The turn goes on where it was (a list that changes back and forth, the
     * watched addresses joined and then not, must not start the turn over each time and leave its tail unread).
     */
    private fun use(read: IntArray) {
        val list = read.toList()
        if (list == key) return
        key = list
        units = units(read)
        next = if (units.isEmpty()) 0 else next % units.size
    }

    /** What is left out of the addresses read every round, as runs of addresses next to each other. */
    private fun units(read: IntArray): List<IntArray> {
        val rest = read.filter { !everyRound(it) }.distinct()
        val set = rest.toHashSet()
        val out = ArrayList<IntArray>()
        val done = HashSet<Int>()
        for (a in rest) {
            if (a in done) continue
            var lo = a
            while (lo - 1 in set) lo--
            val run = ArrayList<Int>()
            var x = lo
            while (x in set) { run += x; x++ }
            done += run
            out += run.toIntArray()
        }
        return out
    }

    companion object {
        /** Addresses asked of the rest each round. */
        const val SLICE = 4

        val PRIORITY: Set<Int> = setOf(
            EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.SPEED, EcuParams.THROTTLE, EcuParams.PEDAL,
            EcuParams.BOOST, EcuParams.MAP, EcuParams.MAF_H, EcuParams.MAF_L, EcuParams.INJ_PW, EcuParams.KNOCK,
            // the lean-on-boost alert and the fuel count take the mixture with the boost; a knock event keeps the timing
            EcuParams.AF_SENSOR, EcuParams.TIMING,
        )
    }
}

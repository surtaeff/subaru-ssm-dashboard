package kg.forester.sg.service

import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.ReadAges

/**
 * Plain requests that don't ask for everything each time: what a needle or an alert follows at once is in every round,
 * the rest in turn, and every byte keeps the time it was read ([ages]), so an old one is never taken for a new one.
 *
 * - The K-line ([kline]): one request carries them all, but every address costs 3 bytes in it and 1 in the answer at 4800
 *   baud. 60 addresses took 559 ms a round (MM4VK3FK, 2026-12-25), 1.8 a second; [KLINE_ROUND] of them take about 210 ms.
 * - A cable of one address per request (ELM327: A8 00 and one address fill its single CAN frame): each is a request of its
 *   own, about 95 ms over Bluetooth, and a list of 28 made one round 2.8 s (VWBNW9VF, JDM Legacy GT 2008 on an alps 8227L
 *   with 1 GB, beta15 log of 2026-11-30). There [PRIORITY] goes every round and about [SLICE] of the rest.
 *
 * What is asked in turn is a value, not an address ([Wants.together]: a four-byte float is asked whole), the one longest
 * overdue against its own pace first ([MEDIUM_MS] … [RARE_MS]; with a long list the paces are a proportion, it slows them
 * all alike). One whose time has not come yet ([DUE]) is not asked to fill the round: a shorter round is over sooner, and
 * the needles come more often (until 1.0-beta29 every round carried [KLINE_ROUND] addresses, needed or not). The knock
 * pair, FBKC and FLKC, is one value here: the pull shown is their sum, and the ECU moves a pull from
 * one to the other, so a fresh one with an old one read as no pull at all or as twice the pull.
 */
internal class SlowPoll(private val kline: Boolean = false, private val slice: Int = SLICE) {

    /** What is known of the watched addresses, besides the standard list: made by [EngineGuard.wantsOf]. */
    class Wants(
        /** In every round. */
        val every: Set<Int> = emptySet(),
        /** The knock pair: every second round on the K-line, every round on a cable of one address per request. */
        val knock: Set<Int> = emptySet(),
        val medium: Set<Int> = emptySet(),
        /** What moves over many seconds (temperatures, learning, counters). */
        val calm: Set<Int> = emptySet(),
        /** The addresses to ask in one round: the bytes of one value, or values compared with each other. */
        val together: List<IntArray> = emptyList(),
        /** The ROM's own manifold pressure, needed now: the standard one-byte ones need no hurry then. */
        val pressure: Set<Int> = emptySet(),
        /** Asked about every [RARE_MS]: the driver's «реже» ([kg.forester.sg.data.PollRates]), and what is only kept at hand. */
        val rare: Set<Int> = emptySet(),
    )

    /** The addresses a K-line round asks in all (see [roundFor]). */
    var round: Int = KLINE_ROUND

    var wants: Wants = Wants()
        set(v) { if (v !== field) { field = v; key = null } }

    private class Piece(val addrs: IntArray, val paceMs: Int) {
        /** The knock pair's: strictly every second round. */
        val alternate: Boolean get() = paceMs == 0
    }

    private val last = HashMap<Int, Byte>()
    /** When each byte of [last] was read. */
    private val at = HashMap<Int, Long>()
    private var key: List<Int>? = null
    private var hot: Set<Int> = emptySet()
    private var pieces: List<Piece> = emptyList()
    /** The rounds since the knock pair was asked. */
    private var knockAgo = 1
    /** How many addresses a short round asks and how long it takes, both averaged. */
    private var askedAvg = 0.0
    private var roundMs = 0.0
    private var filledMs = 0L
    private var plannedMs = 0L

    /** Whether [a] is asked in every round. */
    fun everyRound(a: Int) = a in hot

    private val room: Int get() = if (kline) maxOf(round - hot.size, SLICE) else slice

    /**
     * The addresses of [read] to ask in the round starting at [now] (any monotonic clock), in [read]'s order. All of them
     * when they fit, when one has no value yet, or after a break of [BREAK_MS]; what is older than [limitMs] joins the
     * round whatever its length (the stream or the dyno's short list ran meanwhile). [standing]: the engine doesn't turn,
     * the battery's voltage is asked every round (the starter's dip lasts under a second).
     */
    fun plan(read: IntArray, now: Long, standing: Boolean = false): IntArray {
        use(read)
        plannedMs = now
        if (pieces.sumOf { it.addrs.size } <= room || now - filledMs !in 0..BREAK_MS || read.any { it !in at }) { knockAgo = 0; return read }
        val limit = limitMs(read)
        fun age(p: Piece) = p.addrs.maxOf { now - (at[it] ?: 0L) }
        fun waits(p: Piece) = if (p.alternate) knockAgo < 1 else age(p) < p.paceMs * (if (p.paceMs in CALM_SLOW_CABLE_MS until RARE_MS) DUE_CALM else DUE)
        val take = HashSet<Int>()
        var n = 0
        fun late(p: Piece) = age(p) > maxOf(limit, p.paceMs * 3L / 2)
        val order = pieces.sortedByDescending { p ->
            when {
                p.alternate -> if (knockAgo >= 1) Double.MAX_VALUE else -1.0
                // on a link that keeps no pace at all a rare one never comes first by its share: its turn is due now, and it
                // goes in the others' place, not on top of them («Щадящий обмен»: a fourth request for it, the needles 0.3 s later)
                p.paceMs >= RARE_MS && late(p) -> 1e6 + age(p)
                else -> age(p).toDouble() / p.paceMs
            }
        }
        var knockTaken = false
        for (p in order) {
            if (waits(p) || (n > 0 && n + p.addrs.size > room && (p.paceMs >= RARE_MS || !late(p)))) continue
            for (a in p.addrs) take += a
            n += p.addrs.size
            if (p.alternate) knockTaken = true
        }
        knockAgo = if (knockTaken) 0 else knockAgo + 1
        if (standing) take += EcuParams.BATTERY
        return read.filter { it in hot || it in take }.toIntArray()
    }

    /** The bytes for all of [read] after a round answered at [now]: those of [asked] fresh from [got], the others as last read. */
    fun fill(read: IntArray, asked: IntArray, got: ByteArray, now: Long): ByteArray {
        if (asked.size < read.size) {
            askedAvg = if (askedAvg == 0.0) asked.size.toDouble() else askedAvg * 0.8 + asked.size * 0.2
            val d = (now - plannedMs).coerceAtLeast(0L).toDouble()
            roundMs = if (roundMs == 0.0) d else roundMs * 0.8 + d * 0.2
        }
        filledMs = now
        asked.forEachIndexed { i, a -> if (i < got.size) { last[a] = got[i]; at[a] = now } }
        return ByteArray(read.size) { last[read[it]] ?: 0 }
    }

    /** How old each byte of [read] is at [now]. */
    fun ages(read: IntArray, now: Long): ReadAges {
        fun age(a: Int) = (now - (at[a] ?: now)).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val knock = wants.knock.ifEmpty { setOf(EcuParams.KNOCK) }
        return ReadAges(read, IntArray(read.size) { age(read[it]) }, knock = knock.filter { it in at }.maxOfOrNull { age(it) })
    }

    /** Nothing read so far counts: the next round reads everything. */
    fun forget() { last.clear(); at.clear() }

    /** No value but the rare ones is shown older than this: three turns of the rest, [LIMIT_MIN_MS] at least. */
    fun limitMs(read: IntArray): Long = maxOf(LIMIT_MIN_MS, 3 * turnMs(read))

    /** Told of every new plan: the cards' dots show it ([kg.forester.sg.data.PollPace]). */
    var onPlan: ((Map<Int, Int>) -> Unit)? = null

    /** How often each address of [read] is asked for, ms: 0 in every round (the knock pair, every second one, too). */
    fun paces(read: IntArray): Map<Int, Int> {
        use(read)
        val out = HashMap<Int, Int>()
        for (a in hot) out[a] = 0
        for (p in pieces) for (a in p.addrs) out[a] = p.paceMs
        return out
    }

    /** About how long the rest of [read] takes to come round once. */
    fun turnMs(read: IntArray): Long = (rounds(read) * roundMs).toLong()

    /** Rounds it takes the rest of [read] to come round once, about: 1 when it is read whole. */
    fun rounds(read: IntArray): Int {
        use(read)
        val rest = pieces.sumOf { it.addrs.size }
        return if (rest <= room) 1 else (rest + room - 1) / room
    }

    /** The share of [read] a round of [asked] addresses is, 1 for all of it: what it counts for in a comparison (ModeScore). */
    fun share(read: IntArray, asked: IntArray): Double = if (read.isEmpty()) 1.0 else (asked.size.toDouble() / read.size).coerceAtMost(1.0)

    /** About how many short rounds take the time of one whole read of [read]: 1 when it is read whole. */
    fun shortRounds(read: IntArray): Int {
        if (rounds(read) == 1 || askedAvg == 0.0) return 1
        return maxOf(1, Math.round(read.distinct().size / askedAvg).toInt())
    }

    private fun use(read: IntArray) {
        val list = read.toList()
        if (list == key) return
        key = list
        hot = hotOf(list.toHashSet())
        pieces = piecesOf(list)
        onPlan?.invoke(paces(read))
    }

    private fun hotOf(read: Set<Int>): Set<Int> {
        val out = HashSet<Int>(if (kline) KLINE_EVERY else PRIORITY)
        // one pressure is enough for the needle: the ROM's own, else the absolute byte with the barometer, else the relative one
        out -= setOf(EcuParams.MAP, EcuParams.BOOST)
        val own = wants.pressure.isNotEmpty() && read.containsAll(wants.pressure) && EcuParams.ATM in read
        if (!own) {
            out += EcuParams.MAP
            if (EcuParams.MAP !in read || EcuParams.ATM !in read) out += EcuParams.BOOST
        }
        // the fuel is counted from the injectors only without a MAF, the knock byte is the pull only without the ROM's own
        if (EcuParams.MAF_H in read) out -= EcuParams.INJ_PW else out += EcuParams.INJ_PW
        if (wants.knock.isNotEmpty()) out -= EcuParams.KNOCK else out += EcuParams.KNOCK
        out += wants.pressure
        out += wants.every
        // the pair is a byte each on some ROMs, or the driver wants it faster: no turns then
        if (!kline || wants.knock.size <= 2 || wants.knock.any { it in wants.every }) out += wants.knock
        // a value is asked whole, whichever of its bytes is wanted at once
        for (t in wants.together) if (t.any { it in out }) for (a in t) out += a
        out.retainAll(read)
        return out
    }

    /** What is left out of [hot], as the values it is made of. */
    private fun piecesOf(read: List<Int>): List<Piece> {
        val rest = read.filter { it !in hot }.distinct()
        val left = rest.toHashSet()
        // values that share a byte, or are compared, are one
        val root = HashMap<Int, Int>()
        fun find(a: Int): Int { var x = a; while (root[x] != null && root[x] != x) x = root.getValue(x); return x }
        fun join(a: Int, b: Int) { val x = find(a); val y = find(b); if (x != y) root[y] = x }
        val known = HashSet<Int>()
        val groups = wants.together + listOf(wants.knock.toIntArray()) + WORDS
        for (g in groups) {
            val mine = g.filter { it in left }
            known += mine
            for (i in 1 until mine.size) join(mine[0], mine[i])
        }
        // extended addresses nobody has told of, next to each other: likely the bytes of one value
        for (a in rest) if (a > 0xFF && a !in known && a + 1 in left && a + 1 !in known) join(a, a + 1)
        return rest.groupBy { find(it) }.values.map { l -> Piece(l.toIntArray(), l.minOf { a -> paceOf(a) }) }
    }

    private fun paceOf(a: Int): Int = when (a) {
        in wants.knock -> 0
        in wants.rare -> RARE_MS
        in wants.medium, in MEDIUM -> MEDIUM_MS
        in wants.calm, in CALM -> if (kline) CALM_MS else CALM_SLOW_CABLE_MS
        else -> SLOW_MS
    }

    companion object {
        /** Addresses a round on the K-line: about 210 ms, close to the stream's 144 for 60 of them. */
        const val KLINE_ROUND = 20
        /** «Щадящий обмен»: three requests of eight with their gaps, about a second. */
        const val GENTLE_ROUND = 24
        /** Addresses asked of the rest each round on a cable of one address per request. */
        const val SLICE = 4

        const val MEDIUM_MS = 700
        const val SLOW_MS = 1500
        const val CALM_MS = 3000
        const val RARE_MS = 10_000
        /** A value is asked for again from this share of its pace on: it is there by its time, not a round after. */
        const val DUE = 0.8
        /**
         * The slow ones may come sooner: all of them due in the same moment stood in a line behind the pedal's, and the
         * last one waited 4.0 s (3.2 s this way, at 0.1 of a round a second less).
         */
        const val DUE_CALM = 0.6
        /** The same on a cable of one address per request: its turns take 6-9 s, and the coolant must not wait for two of them. */
        const val CALM_SLOW_CABLE_MS = 2000
        const val LIMIT_MIN_MS = 5000L
        /** This long from a round's answer to the next round: a break (the transmission's turn and the codes take less). */
        const val BREAK_MS = 6000L

        /**
         * The addresses of a K-line round where one request may carry [limit] of them (0: any number): a round that goes
         * just over it costs a second request for nothing. «Щадящий обмен» ([gentle]) has its own.
         */
        fun roundFor(limit: Int, gentle: Boolean): Int = when {
            gentle -> GENTLE_ROUND
            limit <= 0 || limit >= KLINE_ROUND -> KLINE_ROUND
            limit >= KLINE_ROUND * 2 / 3 -> limit
            else -> (KLINE_ROUND + limit - 1) / limit * limit
        }

        private val WORDS = listOf(intArrayOf(EcuParams.RPM_H, EcuParams.RPM_L), intArrayOf(EcuParams.MAF_H, EcuParams.MAF_L))

        /** Every round on a cable of one address per request, as far as [hotOf] leaves them there. */
        val PRIORITY: Set<Int> = setOf(
            EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.SPEED, EcuParams.THROTTLE, EcuParams.PEDAL,
            EcuParams.BOOST, EcuParams.MAP, EcuParams.MAF_H, EcuParams.MAF_L, EcuParams.INJ_PW, EcuParams.KNOCK,
            // the lean-on-boost alert and the fuel count take the mixture with the boost; a knock event keeps the timing
            EcuParams.AF_SENSOR, EcuParams.TIMING,
        )

        /** The same on the K-line: the needles, and the air with the mixture the fuel is counted from. */
        val KLINE_EVERY: Set<Int> = setOf(
            EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.SPEED, EcuParams.THROTTLE, EcuParams.BOOST, EcuParams.MAP,
            EcuParams.MAF_H, EcuParams.MAF_L, EcuParams.AF_SENSOR, EcuParams.KNOCK,
        )

        private val MEDIUM = setOf(EcuParams.TIMING, EcuParams.PEDAL, EcuParams.INJ_PW, EcuParams.KNOCK, EcuParams.MAP)
        private val CALM = setOf(EcuParams.BOOST, EcuParams.COOLANT, EcuParams.INTAKE, EcuParams.BATTERY, EcuParams.ATM, EcuParams.AF_LEARN,
            EcuParams.FUEL_LEVEL_V, EcuParams.FUEL_LEVEL_OHM)
    }
}

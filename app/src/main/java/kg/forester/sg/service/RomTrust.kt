package kg.forester.sg.service

import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.RrParam

/**
 * Whether the extended parameters of this ROM can be believed. They are addresses in the ECU's memory taken from
 * RomRaider's base by the ROM id; with a wrong address, or another program under the same id, any byte there reads as a
 * number. Some of them measure what a standard parameter does: the manifold pressure and the A/F correction and learning.
 * Those are held against the standard one ([judge]), and a clear disagreement over many reads says it.
 *
 * NBRM9WKE (5242164007): E51 0 kPa and E88 2440 kPa with the standard pressure at 27–37, E82 +103…+505 % with the
 * correction near 0, and an FBKC of exactly 0 that hid any pull. The eight other cars whose journals have both (4,333
 * pairs of pressure, 1,492 of the trims, the engine running) agree: five of them off, in pulls, never two reads running.
 *
 * One value off while another kind agrees is one wrong address: only that one goes. None that agrees: the whole set.
 */
class RomTrust {
    private enum class What(val unit: String, val off: Float, val moved: Float) {
        MAP("kPa", 20f, 5f), REL("kPa", 20f, 5f), SEA("kPa", 20f, 5f), CORRECTION("%", 15f, 1.5f), LEARNING("%", 15f, 1.5f)
    }

    private class Fresh(val v: Float, val at: Long)

    /** One extended value against the standard: reads running that disagree, and those that agreed. */
    private class Record {
        var run = 0
        var since = 0L
        var low = 0f
        var high = 0f
        var off = 0
        var agreed = 0
        var agreedLow = Float.MAX_VALUE
        var agreedHigh = -Float.MAX_VALUE
        var last = 0f to 0f
    }

    private var rom = ""
    private val fresh = HashMap<String, Fresh>()
    private val records = HashMap<String, Record>()

    /** The ids that are not to be believed: a dash on the screens and in the log, no role in the guard. */
    @Volatile var dropped: Set<String> = emptySet()
        private set

    /** What [judge] found, for the journal. */
    var note = ""
        private set

    /** The ECU's [romId] at a connection: the same one keeps what was found, another starts afresh. True when [dropped] changed. */
    fun start(romId: String): Boolean {
        if (romId == rom) { fresh.clear(); return false }
        rom = romId
        return reset()
    }

    /** Forgets it all: another ROM, or the driver's own definitions have changed. True when [dropped] changed. */
    fun reset(): Boolean {
        fresh.clear(); records.clear()
        val was = dropped
        dropped = emptySet()
        return was.isNotEmpty()
    }

    /** The values [got] of [list] just read, before anything is taken out of them. */
    fun read(list: List<RrParam>, got: Map<String, Double>, now: Long) {
        for (p in list) {
            val w = WHAT[p.id] ?: continue
            if (p.kind != RrParam.Kind.EXT || !p.units.startsWith(w.unit)) continue
            fresh[p.id] = Fresh((got[p.id] ?: continue).toFloat(), now)
        }
    }

    /**
     * The values read since the last sample against [e], the standard ones as the ECU gives them. [all]: what this ECU
     * has, for the case that the whole set goes. True when [dropped] has changed.
     */
    fun judge(e: EcuSnapshot, now: Long, all: List<RrParam>): Boolean {
        if (fresh.isEmpty()) return false
        val running = (e.rpm ?: 0) >= 400
        var found = false
        for ((id, f) in fresh) {
            if (!running || id in dropped || kotlin.math.abs(now - f.at) > AGE_MS) continue
            val w = WHAT.getValue(id)
            val std = standard(w, e) ?: continue
            val r = records.getOrPut(id) { Record() }
            // (written so that a value that is no number is off as well)
            if (kotlin.math.abs(f.v - std) <= w.off) {
                r.run = 0
                r.agreed++
                r.agreedLow = minOf(r.agreedLow, std)
                r.agreedHigh = maxOf(r.agreedHigh, std)
                continue
            }
            if (r.run == 0) { r.since = now; r.low = std; r.high = std }
            r.run++
            r.off++
            r.low = minOf(r.low, std)
            r.high = maxOf(r.high, std)
            r.last = f.v to std
            // the standard one has to live: a dead byte would convict a good address
            if (r.run >= RUN && now - r.since >= RUN_MS && r.high > r.low) found = true
        }
        fresh.clear()
        if (!found) return false
        val off = records.filter { (id, r) -> id !in dropped && r.run >= RUN && now - r.since >= RUN_MS && r.high > r.low }.keys
        val good = records.any { (id, r) -> id !in off && id !in dropped && agrees(WHAT.getValue(id), r) }
        val gone = if (good) off else all.filter { ofTheRom(it) }.map { it.id }.toSet() + off
        note = "RomRaider: ROM $rom, the extended values don't agree with the standard ones (" +
            off.sorted().joinToString { id -> records.getValue(id).let { r -> "$id %.1f against %.1f, ${r.run} reads running".format(java.util.Locale.US, r.last.first, r.last.second) } } +
            "): " + (if (good) "only these are left out, others agree" else "all ${gone.size} of this ROM are left out, the standard ones are used")
        dropped = dropped + gone
        return true
    }

    private fun agrees(w: What, r: Record) = r.agreed >= RUN && r.agreed >= r.off * 10 && r.agreedHigh - r.agreedLow >= w.moved

    companion object {
        /** Reads running that disagree, over at least this long: a pull with the two values read apart gives one or two. */
        const val RUN = 30
        const val RUN_MS = 15_000L
        /** A value read longer ago than this has nothing to do with the sample. */
        const val AGE_MS = 1500L

        private val WHAT = mapOf(
            "E51" to What.MAP, "E129" to What.MAP, "E20" to What.MAP, "E88" to What.MAP, "E98" to What.MAP,
            "E113" to What.REL, "E72" to What.REL, "E21" to What.SEA, "E89" to What.SEA,
            "E82" to What.CORRECTION, "E30" to What.CORRECTION, "E81" to What.CORRECTION,
            "E83" to What.LEARNING, "E17" to What.LEARNING, "E48" to What.LEARNING,
        )

        private val ID = Regex("E\\d+|CB42_.*")

        /** An address of this ROM's memory from the base (CarBerry's list with it), not a standard one nor the driver's own. */
        fun ofTheRom(p: RrParam): Boolean = p.kind == RrParam.Kind.EXT && ID.matches(p.id)

        /** The standard value for [w], null where the ECU has none or it is no measure: the MAP byte ends at 255 kPa. */
        private fun standard(w: What, e: EcuSnapshot): Float? {
            val map = e.mapKpa?.takeIf { it in 15f..249f }
            return when (w) {
                What.MAP -> map
                What.REL -> e.atmKpa?.takeIf { it in EngineGuard.ATM_OK }?.let { a -> map?.minus(a) }
                What.SEA -> map?.minus(101.325f)
                What.CORRECTION -> e.afCorrPct?.takeIf { it in -40f..40f }
                What.LEARNING -> e.afLearnPct?.takeIf { it in -40f..40f }
            }
        }
    }
}

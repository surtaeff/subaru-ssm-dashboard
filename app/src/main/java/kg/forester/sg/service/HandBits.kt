package kg.forester.sg.service

import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.RomRaider
import kg.forester.sg.ssm.RrParam
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Capability bits the driver set by hand ([kg.forester.sg.data.EcuCaps]) on an address the ECU really lacks: SSM
 * answers any address, the same 0xFF (or 0x00) on every read. Z259PJUQ (A41009, bits 8.2 … 55.7 by hand): the fuel
 * sender 5.10 V (0x2E = 0xFF) on all 1231 reads; MGHQMW3K (bit 10.6): the MAF voltage 5.10 V (0x1D = 0xFF) on all
 * 111, which would also have raised «ДМРВ в потолке» on a turbo car.
 *
 * Every value behind a hand-set bit stays hidden for its first [READS] reads. One that answered only 0xFF in them,
 * or only 0x00 where 0 is out of the value's range (timing −64°, MAP 0 kPa, an A/F correction of −100 %), is left
 * out for the rest of the connection and told in the journal once a run; any other answer frees it at once. A value
 * of several bytes is judged as a whole: a negative 16-bit value has 0xFF in its high byte and is no sentinel.
 *
 * Reads closer than [GAP_MS] count once: a round's base read and the watched parameters' read of the same bytes.
 */
class HandBits(private val log: (String) -> Unit = { kg.forester.sg.ssm.SsmTrace.log(it) }) {

    /** One value behind a hand-set [bit]: its [addrs] judged together; [ids] the RomRaider parameters it feeds. */
    class Group(val addrs: IntArray, val bit: Pair<Int, Int>, val label: String, val zeroBad: Boolean, val ids: Set<String>, val base: Boolean) {
        internal var reads = 0
        internal var allFF = true
        internal var allZero = true
        internal var lastMs: Long? = null
        @Volatile internal var state = State.PROBING
    }

    enum class State { PROBING, OK, JUNK }

    @Volatile private var groups: List<Group> = emptyList()
    @Volatile private var byAddr: Map<Int, List<Group>> = emptyMap()
    @Volatile private var hiddenAddrs: Set<Int> = emptySet()
    @Volatile private var hiddenIdSet: Set<String> = emptySet()
    /** The base addresses found junk (not those still looked at): what the dyno's short list leaves out. */
    @Volatile private var junkAddrs: Set<Int> = emptySet()
    private val told = HashSet<String>()
    private var rom = ""
    /** The connection's inits: the ECU's own and with the hand-set bits (null: nothing set up). */
    private var rawInit: EcuInit? = null
    private var appliedInit: EcuInit? = null

    private fun byHand(byte: Int, bit: Int): Boolean {
        val raw = rawInit ?: return false
        val applied = appliedInit ?: return false
        return byte >= 8 && byte - 8 in raw.capabilities.indices && !raw.supports(byte, bit) && applied.supports(byte, bit)
    }

    /**
     * A new connection: the values [raw] (the ECU's own init) leaves out and [applied] (with the hand-set bits) lets
     * in. [base] the base poll list, [rr] the engine unit's RomRaider parameters this ROM has (with the hand-set bits).
     */
    @Synchronized
    fun setup(raw: EcuInit, applied: EcuInit, base: IntArray, rr: List<RrParam>, all: List<RrParam>) {
        rom = applied.romId
        rawInit = raw; appliedInit = applied
        val out = ArrayList<Group>()
        // the base list: the MAF and the rpm are two bytes, the rest one
        val pairs = mapOf(EcuParams.MAF_H to EcuParams.MAF_L, EcuParams.RPM_H to EcuParams.RPM_L)
        val seen = HashSet<Int>()
        for (a in base) {
            if (a in seen) continue
            val cap = EcuParams.capabilityOf(a) ?: continue
            if (!byHand(cap.first + 8, cap.second)) continue
            val lo = pairs[a]
            val addrs = if (lo != null && lo in base) intArrayOf(a, lo) else intArrayOf(a)
            seen += addrs.toList()
            out += Group(addrs, cap.first + 8 to cap.second, "%02X".format(a), a in ZERO_BAD, emptySet(), base = true)
        }
        addRr(out, rr, all)
        install(out)
    }

    /**
     * The engine unit's RomRaider parameters as the list changed while connected (another logger profile, definitions
     * or own addresses edited): the new ones behind a hand-set bit are looked at too, the rest keep what was found.
     */
    @Synchronized
    fun extend(rr: List<RrParam>, all: List<RrParam>) {
        if (rawInit == null) return
        val out = ArrayList(groups)
        if (addRr(out, rr, all)) install(out)
    }

    /** The RomRaider ones (standard parameters only: switches are single bits, the extended ones have no bit) into [out]; true when any was added. */
    private fun addRr(out: MutableList<Group>, rr: List<RrParam>, all: List<RrParam>): Boolean {
        var added = false
        for (p in rr) {
            if (p.kind != RrParam.Kind.STD || p.addr < 0 || p.capByte < 0 || !byHand(p.capByte, p.capBit)) continue
            if (out.any { p.id in it.ids }) continue
            val addrs = RomRaider.readList(listOf(p), all)
            if (addrs.isEmpty()) continue
            added = true
            val same = out.firstOrNull { it.addrs.contentEquals(addrs) }
            if (same != null) { out[out.indexOf(same)] = same.withId(p.id); continue }
            out += Group(addrs, p.capByte to p.capBit, "${"%02X".format(p.addr)} (${p.id} ${p.nameEn.ifEmpty { p.name }})", addrs.size == 1 && zeroOutOfRange(p), setOf(p.id), base = false)
        }
        return added
    }

    /** [g] feeding [id] too, with what was found of it so far. */
    private fun Group.withId(id: String) = Group(addrs, bit, label, zeroBad, ids + id, base).also { n ->
        n.reads = reads; n.allFF = allFF; n.allZero = allZero; n.lastMs = lastMs; n.state = state
    }

    private fun install(out: List<Group>) {
        groups = out
        val map = HashMap<Int, MutableList<Group>>()
        out.forEach { g -> g.addrs.forEach { map.getOrPut(it) { ArrayList() } += g } }
        byAddr = map
        publish()
    }

    /** Nothing set by hand (another connection kind, or no ECU). */
    @Synchronized
    fun clear() {
        rawInit = null; appliedInit = null
        groups = emptyList(); byAddr = emptyMap(); publish()
    }

    /** One read of [read] ([raw] in its order) at [nowMs]. */
    fun see(read: IntArray, raw: ByteArray, nowMs: Long) {
        val m = byAddr
        if (m.isEmpty()) return
        var touched: HashSet<Group>? = null
        read.forEachIndexed { i, a ->
            if (i < raw.size) m[a]?.forEach { g -> if (g.state == State.PROBING) (touched ?: HashSet<Group>().also { touched = it }) += g }
        }
        val t = touched ?: return
        synchronized(this) {
            var changed = false
            for (g in t) {
                if (g.state != State.PROBING) continue
                val last = g.lastMs
                if (last != null && nowMs - last < GAP_MS) continue
                // the whole value in this read, or it doesn't count
                val bytes = g.addrs.map { a -> read.indexOf(a).takeIf { it in raw.indices }?.let { raw[it].toInt() and 0xFF } ?: -1 }
                if (bytes.any { it < 0 }) continue
                g.lastMs = nowMs
                g.reads++
                if (bytes.any { it != 0xFF }) g.allFF = false
                if (bytes.any { it != 0 }) g.allZero = false
                if (!g.allFF && !(g.zeroBad && g.allZero)) { g.state = State.OK; changed = true; continue }
                if (g.reads >= READS) {
                    g.state = State.JUNK; changed = true
                    val what = if (g.allFF) "0xFF" else "0x00"
                    if (told.add("$rom ${g.bit.first}.${g.bit.second} ${g.label}"))
                        log("bit ${g.bit.first}.${g.bit.second} set by hand, the ECU answers $what at ${g.label} on $READS reads: left out")
                }
            }
            if (changed) publish()
        }
    }

    /** True while the base value at [addr] is being looked at, or was found junk. */
    fun hides(addr: Int): Boolean = addr in hiddenAddrs

    /** The RomRaider parameters to leave out: still being looked at, or junk. */
    fun hiddenIds(): Set<String> = hiddenIdSet

    /** [fixed] (what the init itself rules out) plus what [hides], as the decode's skip set, live. */
    fun skipping(fixed: Set<Int>): Set<Int> = object : AbstractSet<Int>() {
        override val size: Int get() = (fixed + hiddenAddrs).size
        override fun iterator(): Iterator<Int> = (fixed + hiddenAddrs).iterator()
        override fun contains(element: Int): Boolean = element in fixed || element in hiddenAddrs
    }

    /**
     * [fixed] plus the base addresses found junk, live: for the dyno's short list, which must not lose the throttle or
     * the speed while they are still looked at (the decode's [skipping] hides their values meanwhile, the read goes on).
     */
    fun skippingJunk(fixed: Set<Int>): Set<Int> = object : AbstractSet<Int>() {
        override val size: Int get() = (fixed + junkAddrs).size
        override fun iterator(): Iterator<Int> = (fixed + junkAddrs).iterator()
        override fun contains(element: Int): Boolean = element in fixed || element in junkAddrs
    }

    fun state(bit: Pair<Int, Int>): State? = groups.filter { it.bit == bit }.let { gs ->
        when {
            gs.isEmpty() -> null
            gs.any { it.state == State.JUNK } -> State.JUNK
            gs.any { it.state == State.PROBING } -> State.PROBING
            else -> State.OK
        }
    }

    private fun publish() {
        val gs = groups
        val hid = gs.filter { it.state != State.OK }
        hiddenAddrs = hid.filter { it.base }.flatMapTo(HashSet()) { it.addrs.toList() }
        hiddenIdSet = hid.flatMapTo(HashSet()) { it.ids }
        junkAddrs = gs.filter { it.base && it.state == State.JUNK }.flatMapTo(HashSet()) { it.addrs.toList() }
        junk.value = gs.filter { it.state == State.JUNK }.mapTo(HashSet()) { it.bit }
    }

    companion object {
        /** Reads looked at before a value is let through or left out. */
        const val READS = 10
        /** Reads closer than this count once (one round's base and watched reads of the same bytes). */
        const val GAP_MS = 100L

        /** The hand-set bits found junk in this connection, for the bits' dialog. */
        val junk = MutableStateFlow<Set<Pair<Int, Int>>>(emptySet())
        val junkBits: StateFlow<Set<Pair<Int, Int>>> get() = junk

        /**
         * Base addresses where a raw 0 is out of range: timing, MAP, atmosphere, battery, boost, A/F, knock, AVCS,
         * throttle motor. Not the A/F sensor's λ: it reads 0 while the sensor isn't heated (key on, engine off), and
         * decode gives no λ for a 0 anyway; ten of them at a key-on connection left a real sensor out all drive.
         */
        val ZERO_BAD = setOf(
            EcuParams.TIMING, EcuParams.MAP, EcuParams.ATM, EcuParams.BATTERY, EcuParams.BOOST, EcuParams.AF_CORR,
            EcuParams.AF_LEARN, EcuParams.KNOCK, EcuParams.AVCS, EcuParams.THROTTLE_MOTOR,
        )

        /** A RomRaider value whose raw 0 lies far outside its gauge (an A/F correction: −100 % on a ±20 % gauge). */
        fun zeroOutOfRange(p: RrParam): Boolean {
            val (lo, hi) = p.gauge ?: return false
            val v = p.expr?.eval(0.0) { _, _ -> null } ?: return false
            val span = hi - lo
            return v < lo - span / 2 || v > hi + span / 2
        }
    }
}

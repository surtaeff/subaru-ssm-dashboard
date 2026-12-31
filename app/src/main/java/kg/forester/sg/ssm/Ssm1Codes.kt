package kg.forester.sg.ssm

/**
 * The trouble codes of a pre-1999 unit out of its bytes: each of FreeSSM's code blocks is a byte of flags for the codes that
 * are there now and one for those in the memory.
 */
object Ssm1Codes {
    /** [id]: FreeSSM's name of it ("DTC_23_QA"); [bit]: 1 to 8, as FreeSSM numbers them. */
    data class Hit(val code: String, val en: String, val id: String, val cur: Int, val mem: Int, val bit: Int, val now: Boolean, val stored: Boolean) {
        /**
         * FreeSSM's variants (DTC_14_Lseries: injectors 1 and 2) mean something else than the plain code of the later units
         * and keep their own text; these few are the plain ones by another name.
         */
        val plain get() = id.count { it == '_' } == 1 || en.isEmpty() || id in SAME
    }

    private val SAME = setOf("DTC_23_QA", "DTC_13_CAM")
    private const val NOTHING = 0x3A

    /** What to read for the codes, and round them on a unit whose place of them was only found ([SsmP1Defs.Rom.area]). */
    fun addresses(rom: SsmP1Defs.Rom): List<Int> = (rom.dc.flatMap { listOfNotNull(it.cur, it.mem) } + rom.area.flatten()).distinct().sorted()

    /**
     * The codes in [bytes]; null when the unit has none known, or a unit alike doesn't keep them there: an index an A301xx
     * has nothing at reads as one and the same byte (0x3A), which would pass for half a dozen codes.
     */
    fun of(base: SsmP1Defs.Base, rom: SsmP1Defs.Rom, bytes: Map<Int, Int?>): List<Hit>? {
        if (rom.dc.isEmpty()) return null
        if (rom.seen != null) {
            val all = rom.dc.flatMap { listOfNotNull(it.cur, it.mem) }.map { bytes[it] }
            if (all.any { it == null }) return null
            // 31 and 45 of an A301xx are the same bit of their bytes: with both there the four are alike, and the rest are not
            val one = all.distinct().singleOrNull()
            if (one != null && one != 0 && (one == NOTHING || rom.area.flatten().all { bytes[it] == one })) return null
        }
        val out = LinkedHashMap<String, Hit>()
        for (blk in rom.dc) for ((bit, id) in blk.bits) {
            val mask = 1 shl (bit - 1)
            val now = ((blk.cur?.let { bytes[it] } ?: 0) and mask) != 0
            val stored = ((blk.mem?.let { bytes[it] } ?: 0) and mask) != 0
            if (!now && !stored) continue
            // a code FreeSSM sets a bit for but has no text of (DTC_49_SYS_ERR): its number from the name
            val d = base.dtcs[id] ?: Regex("DTC_(\\d\\d)").find(id)?.let { SsmP1Defs.Dtc(it.groupValues[1], "") } ?: continue
            val was = out[d.code]
            out[d.code] = Hit(d.code, d.en, id, blk.cur ?: 0, blk.mem ?: 0, bit, now || was?.now == true, stored || was?.stored == true)
        }
        return out.values.toList()
    }

    /** Bits among the codes that the table has no code for: «0060 bit 2». Without them «no codes» would not be true. */
    fun strange(rom: SsmP1Defs.Rom, bytes: Map<Int, Int?>): List<String> = rom.area.flatten().mapNotNull { a ->
        val known = rom.dc.filter { it.cur == a || it.mem == a }.flatMap { it.bits.keys }
        val more = (1..8).filter { (bytes[a] ?: 0) and (1 shl (it - 1)) != 0 && it !in known }
        if (more.isEmpty()) null else "%04X bit %s".format(a, more.joinToString("+"))
    }
}

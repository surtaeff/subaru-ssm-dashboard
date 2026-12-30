package kg.forester.sg.ssm

/**
 * The first page of a pre-1999 unit's memory, read byte by byte: where the units of 1994-98 (7440xx, A301xx) keep their
 * trouble codes nobody has published, only their live values (0x0007-0x0022 on the A301xx). A map with a sensor plugged in
 * and one without it differ in that sensor's bit. Read only, and nothing new to the unit: P1kachu/ssm1-gc8 dumps an A301xx
 * from 0x0000 to 0xFFFF the same way.
 */
object Ssm1Map {
    const val FROM = 0x0000
    const val TO = 0x00FF
    /** So many bytes are read between two rounds of the gauges: half a second, the needles go on. */
    const val AT_A_TIME = 4
    /** This many bytes in a row with no answer: the unit is gone. */
    private const val SILENT = 16

    data class Change(val addr: Int, val was: Int, val now: Int) {
        /** "0045 00→08 (bit 4)", the bits as FreeSSM numbers them, 1 to 8. */
        fun text(): String {
            val bits = (1..8).filter { (was xor now) and (1 shl (it - 1)) != 0 }
            return "%04X %02X→%02X (bit %s)".format(addr, was, now, bits.joinToString("+"))
        }
    }

    /** What was read last while the app runs, and of which ROM. */
    @Volatile private var last: Pair<String, Map<Int, Int?>>? = null

    /** The map through [read], a few addresses at a time; null when the line is gone. [progress] in per cent. */
    suspend fun take(progress: (Int) -> Unit, read: suspend (List<Int>) -> List<Int?>?): Map<Int, Int?>? {
        val map = LinkedHashMap<Int, Int?>()
        var silent = 0
        for (addrs in (FROM..TO).chunked(AT_A_TIME)) {
            val got = read(addrs) ?: return null
            addrs.forEachIndexed { i, a ->
                map[a] = got.getOrNull(i)
                silent = if (map[a] == null) silent + 1 else 0
            }
            if (silent >= SILENT) return null
            progress(map.size * 100 / (TO - FROM + 1))
        }
        return map
    }

    /** The map for the log, sixteen bytes a line; "--" is a byte the unit gave no answer for. */
    fun lines(map: Map<Int, Int?>): List<String> = map.keys.sorted().chunked(16).map { row ->
        "%04X: ".format(row.first()) + row.joinToString(" ") { a -> map[a]?.let { "%02X".format(it) } ?: "--" }
    }

    /** The bytes that differ, but for the live values the app knows ([known]): those move by themselves. */
    fun changes(was: Map<Int, Int?>, now: Map<Int, Int?>, known: Set<Int>): List<Change> = now.keys.sorted().mapNotNull { a ->
        val w = was[a]; val n = now[a]
        if (a in known || w == null || n == null || w == n) null else Change(a, w, n)
    }

    /** Keeps [map] of [romId] and says what changed since the one before; null when there was none of this ROM. */
    @Synchronized fun compare(romId: String, map: Map<Int, Int?>, known: Set<Int>): List<Change>? {
        val was = last?.takeIf { it.first == romId }?.second
        last = romId to map
        return was?.let { changes(it, map, known) }
    }
}

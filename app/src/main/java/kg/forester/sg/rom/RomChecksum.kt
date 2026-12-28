package kg.forester.sg.rom

import java.nio.ByteBuffer

/**
 * The checksum of a 32-bit Subaru (Denso) ROM: near its end a table of up to 17 records, each an area's first and last
 * address and a difference; the area's 32-bit words and the difference add up to [TOTAL]. Zeros with [TOTAL] switch a record
 * off. The constant, the addresses and the count are the same in RomRaider and ScoobyRom (both read 2026-12-29); written
 * anew here. The 16-bit ROMs count another way that is not known here: they are only looked at.
 */
object RomChecksum {
    const val TOTAL = 0x5AA5A55A
    private const val RECORDS = 17
    private const val RECORD = 12

    /** [OFF]: every record is switched off, there is nothing to put right. [UNKNOWN]: no such table, so no saving either. */
    enum class State { OK, BAD, OFF, UNKNOWN }

    class Record(val at: Int, val start: Int, val end: Int, val diff: Int) { val off: Boolean get() = start == 0 && end == 0 }

    /** 512 KB, 1 MB and 1.5 MB: 0x480 before the end; null for a size with no table known. */
    fun tableAt(size: Int): Int? = if (size == 0x80000 || size == 0x100000 || size == 0x180000) size - 0x480 else null

    /** The records that can be ones: the table ends at the first that names no area of this ROM. */
    fun records(b: ByteArray): List<Record> {
        val table = tableAt(b.size) ?: return emptyList()
        val w = ByteBuffer.wrap(b)
        val out = ArrayList<Record>()
        for (i in 0 until RECORDS) {
            val at = table + i * RECORD
            val r = Record(at, w.getInt(at), w.getInt(at + 4), w.getInt(at + 8))
            if (!(r.off || (r.start >= 0 && r.start % 4 == 0 && r.end > r.start && r.end <= b.size))) break
            out += r
        }
        return out
    }

    private fun diff(b: ByteArray, r: Record): Int {
        if (r.off) return TOTAL
        val w = ByteBuffer.wrap(b)
        var sum = 0
        var a = r.start
        while (a < r.end && a + 4 <= b.size) { sum += w.getInt(a); a += 4 }
        return TOTAL - sum
    }

    fun state(b: ByteArray): State {
        val r = records(b)
        return when {
            r.isEmpty() -> State.UNKNOWN
            // a run of plain zeros is no table: a record that is off still holds the constant
            r.all { it.off } -> if (r.all { it.diff == TOTAL }) State.OFF else State.UNKNOWN
            r.all { diff(b, it) == it.diff } -> State.OK
            else -> State.BAD
        }
    }

    /** At least one area adds up with its record: the table is what it is taken for. */
    fun anyRight(b: ByteArray): Boolean = records(b).any { !it.off && diff(b, it) == it.diff }

    /** Puts the differences right in place; how many were not. */
    fun fix(b: ByteArray): Int {
        val w = ByteBuffer.wrap(b)
        var n = 0
        for (r in records(b)) { val d = diff(b, r); if (d != r.diff) { w.putInt(r.at + 8, d); n++ } }
        return n
    }

    /** The table's own bytes: not a difference between two ROMs. */
    fun span(size: Int): IntRange = tableAt(size)?.let { it until it + RECORDS * RECORD } ?: IntRange.EMPTY
}

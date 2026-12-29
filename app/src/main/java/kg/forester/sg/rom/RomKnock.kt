package kg.forester.sg.rom

import kg.forester.sg.data.KnockCell
import kg.forester.sg.data.KnockPull
import kotlin.math.abs

/** The driver's timing pulls laid over a table by rpm and load: which cells to look at. It only shows, nothing in the ROM changes by it. */
object RomKnock {
    private fun rpm(a: RomAxis?) = a?.scaling?.units?.trim().equals("rpm", true)
    private fun load(a: RomAxis?) = a?.scaling?.units?.trim().equals("g/rev", true)

    /** One axis in rpm, the other in g/rev. */
    fun fits(t: RomTable): Boolean = !t.switch && ((rpm(t.x) && load(t.y)) || (load(t.x) && rpm(t.y)))

    /**
     * The pulls by cell, each at the cell nearest to it (the ECU reckons between the cells round it, so the neighbours have
     * their part in it); past the end of an axis its last line, as the ECU does.
     */
    fun over(t: RomTable, g: RomGrid, pulls: List<KnockPull>): Map<Int, KnockCell> {
        if (!fits(t) || (g.x + g.y).any { !it.isFinite() }) return emptyMap()
        fun near(a: DoubleArray, v: Double) = a.indices.minByOrNull { abs(a[it] - v) }!!
        val m = HashMap<Int, KnockCell>()
        for (p in pulls) {
            val across = if (rpm(t.x)) p.rpm.toDouble() else p.load.toDouble()
            val down = if (rpm(t.x)) p.load.toDouble() else p.rpm.toDouble()
            val i = t.cell(near(g.x, across), near(g.y, down))
            val c = m[i] ?: KnockCell()
            m[i] = c.copy(count = c.count + 1, worstDeg = minOf(c.worstDeg, p.deg))
        }
        return m
    }
}

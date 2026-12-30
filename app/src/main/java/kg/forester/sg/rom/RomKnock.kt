package kg.forester.sg.rom

import kg.forester.sg.data.DistanceUnits
import kg.forester.sg.data.KnockCell
import kg.forester.sg.data.KnockPull
import kg.forester.sg.data.Mixture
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
            m[i] = if (p.deg < c.worstDeg) KnockCell(c.count + 1, 0, p.deg, p.boostKpa, p.afr) else c.copy(count = c.count + 1)
        }
        return m
    }

    /** The boost and the mixture at the deepest pull of [cells], as the driver chose to see them; null where it has neither (an older row). */
    fun moment(cells: Collection<KnockCell>): String? {
        val w = cells.minByOrNull { it.worstDeg } ?: return null
        val boost = w.boostKpa?.let { "${if (it < 0f) "разрежение" else "наддув"} ${DistanceUnits.pressureText(abs(it))} ${DistanceUnits.pressureUnit}" }
        val afr = w.afr?.let { "${Mixture.label("AFR")} ${Mixture.text(it)}" }
        return listOfNotNull(boost, afr).takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    /** [moment] as the editor says it, or why there is none: a pull without it beside others with it read as a fault. */
    fun momentLine(cells: Collection<KnockCell>): String? = when {
        cells.isEmpty() -> null
        moment(cells) != null -> "В момент самого глубокого отката: ${moment(cells)}"
        cells.sumOf { it.count } > 1 -> "Наддува и смеси у самого глубокого отката нет: они записываются с beta42"
        else -> "Наддува и смеси у этого отката нет: они записываются с beta42"
    }
}

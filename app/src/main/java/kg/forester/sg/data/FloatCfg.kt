package kg.forester.sg.data

/** A value in a small window over the other apps. [x], [y]: its place as shares of the screen's free room, so it holds on a turned or another screen. */
data class FloatCfg(val id: String, val x: Float, val y: Float, val size: Int = FloatList.NORMAL)

/** The floating widgets (Alexander, 2026-12-28, as Torque has them), kept as "id@x@y@size;…". */
object FloatList {
    const val NORMAL = 1
    /** Small, usual, large. */
    val SIZES = 0..2
    const val MAX = 8

    fun parse(s: String): List<FloatCfg> = s.split(';').mapNotNull { part ->
        val f = part.split('@')
        val x = f.getOrNull(1)?.toFloatOrNull() ?: return@mapNotNull null
        val y = f.getOrNull(2)?.toFloatOrNull() ?: return@mapNotNull null
        if (f[0].isBlank() || !x.isFinite() || !y.isFinite()) null
        else FloatCfg(f[0], x.coerceIn(0f, 1f), y.coerceIn(0f, 1f), (f.getOrNull(3)?.toIntOrNull() ?: NORMAL).coerceIn(SIZES))
    }.distinctBy { it.id }.take(MAX)

    fun format(l: List<FloatCfg>): String = l.joinToString(";") { "${it.id}@${it.x}@${it.y}@${it.size}" }

    /** One under another at the left edge, a second column to the right of it. */
    fun add(l: List<FloatCfg>, id: String): List<FloatCfg> {
        if (l.size >= MAX || l.any { it.id == id }) return l
        val spot = (0 until MAX).map { (if (it < 4) 0.02f else 0.25f) to 0.12f + 0.22f * (it % 4) }
            .firstOrNull { (x, y) -> l.none { kotlin.math.abs(it.x - x) < 0.1f && kotlin.math.abs(it.y - y) < 0.1f } } ?: (0.5f to 0.5f)
        return l + FloatCfg(id, spot.first, spot.second)
    }

    fun remove(l: List<FloatCfg>, id: String): List<FloatCfg> = l.filter { it.id != id }

    fun place(l: List<FloatCfg>, id: String, x: Float, y: Float): List<FloatCfg> =
        l.map { if (it.id == id) it.copy(x = x.coerceIn(0f, 1f), y = y.coerceIn(0f, 1f)) else it }

    fun resize(l: List<FloatCfg>, id: String, d: Int): List<FloatCfg> = l.map { if (it.id == id) it.copy(size = (it.size + d).coerceIn(SIZES)) else it }

    /** What is on the screen now: over the other apps only, CarPulse has the same values on its own screens. */
    fun shown(on: Boolean, allowed: Boolean, appVisible: Boolean, l: List<FloatCfg>): List<FloatCfg> = if (on && allowed && !appVisible) l else emptyList()
}

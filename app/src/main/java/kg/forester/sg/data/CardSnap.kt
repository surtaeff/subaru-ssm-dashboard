package kg.forester.sg.data

/**
 * Where a card of the free layout lands: where the finger lets go of it, drawn to a line only when an edge of it comes
 * within [nearX], [nearY] (12 dp, as fractions of the area) of one. The lines are the grid's ([cells] across and down)
 * and the edges of the [others], so cards of different sizes line up; with no grid nothing draws it. Until beta27 it
 * jumped to the nearest cell, up to 5 % of the width and 8 % of the height away («приборы двигать неудобно», user 888).
 * A card nobody touches stays to the last digit where the layout has it. [minW], [minH]: the smallest card.
 */
class CardSnap(
    cells: Pair<Int, Int>?, others: List<FreeRect>,
    private val nearX: Float, private val nearY: Float, private val minW: Float, private val minH: Float,
) {
    /** A place, and the lines that drew the card there, for the marks on the screen. */
    data class Place(val rect: FreeRect, val lineX: Float? = null, val lineY: Float? = null)

    private val linesX = if (cells == null) emptyList() else (0..cells.first).map { it / cells.first.toFloat() } + others.flatMap { listOf(it.x, it.x + it.w) }
    private val linesY = if (cells == null) emptyList() else (0..cells.second).map { it / cells.second.toFloat() } + others.flatMap { listOf(it.y, it.y + it.h) }

    /** [r] moved: whichever of its edges is nearer a line sticks to it. */
    fun moved(r: FreeRect): Place {
        val (x, lx) = pull(r.x, r.w, linesX, nearX)
        val (y, ly) = pull(r.y, r.h, linesY, nearY)
        return Place(r.copy(x = x, y = y), lx, ly)
    }

    /** [r] sized by its right bottom corner. */
    fun sized(r: FreeRect): Place {
        val (w, lx) = grow(r.x, r.w, minW, linesX, nearX)
        val (h, ly) = grow(r.y, r.h, minH, linesY, nearY)
        return Place(r.copy(w = w, h = h), lx, ly)
    }

    private fun pull(at: Float, size: Float, lines: List<Float>, near: Float): Pair<Float, Float?> {
        val last = (1f - size).coerceAtLeast(0f)
        var best = at.coerceIn(0f, last)
        var line: Float? = null
        var off = near
        for (l in lines) for (to in floatArrayOf(l, l - size)) {
            val d = kotlin.math.abs(to - at)
            // a hair over the end is the end: 0.7 + 0.3 is not quite 1 in floats
            if (d < off && to > -HAIR && to < last + HAIR) { off = d; best = to.coerceIn(0f, last); line = l }
        }
        return best to line
    }

    private fun grow(at: Float, size: Float, least: Float, lines: List<Float>, near: Float): Pair<Float, Float?> {
        val room = 1f - at
        // a card saved closer to the edge than the smallest one is wide
        if (room <= least) return room.coerceAtLeast(0.02f) to null
        val now = size.coerceIn(least, room)
        val l = lines.filter { it - at >= least && it <= 1f }.minByOrNull { kotlin.math.abs(it - (at + now)) }
        return if (l != null && kotlin.math.abs(l - (at + now)) < near) (l - at) to l else now to null
    }

    companion object {
        private const val HAIR = 0.0005f

        /** «10x6» as saved in the settings; null: no grid. */
        fun cells(grid: String): Pair<Int, Int>? =
            grid.split('x').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 && it[0] > 0 && it[1] > 0 }?.let { it[0] to it[1] }
    }
}

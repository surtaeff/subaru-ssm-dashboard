package kg.forester.sg.data

/**
 * The edits of a board's card list (BoardEdit saves what these return). Pure, so the round trip «add-on off → edit
 * → on» is tested: an add-on's cards hidden while it is off are never dropped, moved past or changed, and come back in
 * their place, size and look.
 */
object BoardOps {
    /** Swap [id] with the nearest card shown before (-1) or after (+1); hidden ones ([shown] false) are stepped over. */
    fun move(l: List<TileCfg>, id: String, dir: Int, shown: (TileCfg) -> Boolean = { it.on }): List<TileCfg> {
        val out = l.toMutableList()
        val i = out.indexOfFirst { it.id == id }
        var j = i + dir
        while (j in out.indices && !shown(out[j])) j += dir
        if (i < 0 || j !in out.indices) return l
        val t = out[i]; out[i] = out[j]; out[j] = t
        return out
    }

    /** [a] and [b] change places, each keeps its width: a card of the rows dragged onto another. */
    fun swap(l: List<TileCfg>, a: String, b: String): List<TileCfg> {
        val i = l.indexOfFirst { it.id == a }
        val j = l.indexOfFirst { it.id == b }
        if (i < 0 || j < 0 || i == j) return l
        return l.toMutableList().also { it[i] = l[j]; it[j] = l[i] }
    }

    fun resize(l: List<TileCfg>, id: String, delta: Int, maxSpan: Int) =
        l.map { if (it.id == id) it.copy(span = (it.span + delta).coerceIn(1, maxSpan)) else it }

    fun setStyle(l: List<TileCfg>, id: String, style: String) = l.map { if (it.id == id) it.copy(style = style) else it }

    fun hide(l: List<TileCfg>, id: String) = l.map { if (it.id == id) it.copy(on = false) else it }

    /** Shows a hidden card after the last one switched on ([free]: the free layout gives it a place if it has none). */
    fun add(l: List<TileCfg>, id: String, free: Boolean): List<TileCfg> {
        val out = l.toMutableList()
        val i = out.indexOfFirst { it.id == id }
        if (i < 0) return l
        val t = out.removeAt(i).copy(on = true).let { if (free && it.free == null) it.copy(free = FreeRect(0.35f, 0.3f, 0.3f, 0.4f)) else it }
        out.add(out.indexOfLast { it.on } + 1, t)
        return out
    }

    /** Puts [id] at [r], on top of the other cards. */
    fun place(l: List<TileCfg>, id: String, r: FreeRect): List<TileCfg> {
        val out = l.map { if (it.id == id) it.copy(free = r) else it }.toMutableList()
        val i = out.indexOfFirst { it.id == id }
        if (i >= 0) out.add(out.removeAt(i))
        return out
    }
}

package kg.forester.sg.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kg.forester.sg.data.Board
import kg.forester.sg.data.HomeLayout
import kg.forester.sg.data.TileCfg
import kg.forester.sg.data.tr

// The schematic picture of a preset (moved from PresetsUi.kt): what a card shows until its real picture is drawn (Thumbs).

/** A small picture of a layout: each card where it would be, drawn by its kind; Home with its 3D band on top. */
internal fun DrawScope.drawLayout(
    board: Board, tiles: List<TileCfg>, free: Boolean, rowWeight: (TileCfg) -> Float, names: CardNames, homeCluster: Int?, small: Boolean,
    /** The frame of a styled look's cards, over each card; null for the plain ones. */
    frame: Color? = null,
) {
    val gap = size.width * 0.012f
    val placed = ArrayList<Pair<TileCfg, Rect>>()
    if (free) tiles.forEach { t ->
        val r = t.free ?: return@forEach
        placed += t to Rect(r.x * size.width + gap / 2, r.y * size.height + gap / 2, (r.x + r.w) * size.width - gap / 2, (r.y + r.h) * size.height - gap / 2)
    } else {
        val columns = if (homeCluster != null) HomeLayout.columnsFor(tiles, small) else board.columns
        val rows = board.rows(tiles, columns)
        val weights = rows.map { r -> r.maxOf(rowWeight) }
        val band = if (homeCluster != null) HomeLayout.clusterWeight(homeCluster) else 0f
        val total = (weights.sum() + band).takeIf { it > 0f } ?: return
        val room = size.height - gap * (rows.size + 1 + if (band > 0f) 1 else 0)
        var y = gap
        if (band > 0f) {
            val h = room * band / total
            drawCluster(Rect(gap, y, size.width - gap, y + h))
            y += h + gap
        }
        rows.forEachIndexed { i, row ->
            val h = room * weights[i] / total
            val spans = if (board.stretch) row.sumOf { it.span }.toFloat() else columns.toFloat()
            var x = gap
            val wAll = size.width - gap * ((if (board.stretch) row.size else columns) + 1)
            row.forEach { t ->
                val w = wAll * t.span / spans + if (board.stretch) 0f else gap * (t.span - 1)
                placed += t to Rect(x, y, x + w, y + h)
                x += w + gap
            }
            y += h + gap
        }
    }
    placed.forEach { (t, r) ->
        drawTile(t, r, names)
        if (frame != null) drawRoundRect(frame, r.topLeft, r.size, CornerRadius(minOf(r.width, r.height) * 0.12f), style = Stroke(1.5f))
    }
}

/** The 3D block of Home: the car between the two dials. */
private fun DrawScope.drawCluster(r: Rect) {
    drawRoundRect(C.CardHi, r.topLeft, r.size, CornerRadius(r.height * 0.1f))
    val d = minOf(r.height * 0.42f, r.width * 0.12f)
    listOf(r.left + r.width * 0.14f, r.right - r.width * 0.14f).forEach { x -> ring(Offset(x, r.center.y), d, C.Violet, 0.6f) }
    val car = Size(r.width * 0.3f, r.height * 0.36f)
    drawRoundRect(C.Border, Offset(r.center.x - car.width / 2, r.center.y - car.height / 2), car, CornerRadius(car.height * 0.4f))
}

private fun DrawScope.drawTile(t: TileCfg, r: Rect, names: CardNames) {
    val corner = CornerRadius(minOf(r.width, r.height) * 0.12f)
    val c = r.center
    val name = Metrics.of(t.id, emptyList())?.short ?: names[t.id]?.first ?: ExtraCards[t.id]?.first ?: ""
    when {
        t.id == "defi" -> {
            drawRoundRect(Color(0xFF040508), r.topLeft, r.size, corner)
            // the J of the tachometer: up the left, round the corner, along the top
            val s = r.height * 0.12f
            val path = Path().apply {
                moveTo(r.left + r.width * 0.08f, r.bottom - r.height * 0.12f)
                lineTo(r.left + r.width * 0.08f, r.top + r.height * 0.42f)
                quadraticTo(r.left + r.width * 0.08f, r.top + r.height * 0.16f, r.left + r.width * 0.26f, r.top + r.height * 0.16f)
                lineTo(r.right - r.width * 0.06f, r.top + r.height * 0.16f)
            }
            drawPath(path, Color(0xFFE9ECF2), style = Stroke(s, cap = StrokeCap.Butt))
            drawLine(Color(0xFFE5262B), Offset(r.right - r.width * 0.2f, r.top + r.height * 0.16f), Offset(r.right - r.width * 0.06f, r.top + r.height * 0.16f), s)
            label("88", Offset(r.left + r.width * 0.62f, r.top + r.height * 0.7f), r.height * 0.3f, Color(0xFFF4F5F8), r.width * 0.5f)
        }
        t.id == kg.forester.sg.data.TableCfg.CARD -> {
            drawRoundRect(C.Card, r.topLeft, r.size, corner)
            for (k in 0 until 7) {
                val y = r.top + r.height * (0.14f + 0.12f * k)
                drawLine(C.Sub, Offset(r.left + r.width * 0.07f, y), Offset(r.left + r.width * 0.42f, y), r.height * 0.025f)
                drawLine(MinMarkColor, Offset(r.left + r.width * 0.50f, y), Offset(r.left + r.width * 0.60f, y), r.height * 0.025f)
                drawLine(C.Ink, Offset(r.left + r.width * 0.65f, y), Offset(r.left + r.width * 0.78f, y), r.height * 0.04f)
                drawLine(MaxMarkColor, Offset(r.left + r.width * 0.83f, y), Offset(r.left + r.width * 0.93f, y), r.height * 0.025f)
            }
        }
        t.id == "navcluster" || t.id == "navmap" || t.id == "minimap" -> {
            drawRoundRect(Color(0xFF070B14), r.topLeft, r.size, corner)
            val road = Color(0xFF3D5172)
            for (k in 1..4) drawLine(road, Offset(r.left + r.width * (0.3f + k * 0.08f), r.top), Offset(r.left + r.width * (0.25f + k * 0.1f), r.bottom), r.height * 0.02f)
            drawLine(road, Offset(r.left + r.width * 0.2f, r.top + r.height * 0.4f), Offset(r.right - r.width * 0.2f, r.top + r.height * 0.55f), r.height * 0.03f)
            drawLine(Color(0xFF4FC3F7), Offset(c.x, r.bottom - r.height * 0.1f), Offset(c.x, r.top + r.height * 0.62f), r.height * 0.04f)
            if (t.id == "navcluster") {
                val d = minOf(r.height * 0.9f, r.width * 0.3f) / 2
                listOf(r.left + r.width * 0.015f + d, r.right - r.width * 0.015f - d).forEach { x ->
                    drawCircle(Color(0xFF070B14), d, Offset(x, c.y))
                    ring(Offset(x, c.y), d * 0.9f, Color(0xFF4FC3F7), 0.6f)
                }
            }
        }
        t.id in kg.forester.sg.data.GAUGE_PANELS -> {
            drawRoundRect(Color(0xFF06080D), r.topLeft, r.size, corner)
            ring(Offset(c.x, c.y + r.height * 0.08f), minOf(r.width, r.height) * 0.36f, Color(0xFF4FC3F7), 0.6f)
            label(name, Offset(c.x, r.bottom - r.height * 0.08f), r.height * 0.1f, Color(0xFFE8EAEE), r.width * 0.9f)
        }
        t.id == "gmeter" -> {
            drawRoundRect(C.Card, r.topLeft, r.size, corner)
            val d = minOf(r.width, r.height) * 0.38f
            drawCircle(C.Border, d, c, style = Stroke(r.height * 0.02f))
            drawCircle(C.Border, d * 0.5f, c, style = Stroke(r.height * 0.02f))
            drawCircle(C.Violet, d * 0.12f, Offset(c.x + d * 0.3f, c.y - d * 0.2f))
        }
        t.id.startsWith("chart") || t.id == "chart" -> {
            drawRoundRect(C.Card, r.topLeft, r.size, corner)
            val line = Path().apply {
                val n = 8
                (0..n).forEach { k ->
                    val x = r.left + r.width * (0.06f + 0.88f * k / n)
                    val y = r.top + r.height * (0.62f - 0.3f * kotlin.math.sin(k * 0.9f + t.id.length).toFloat())
                    if (k == 0) moveTo(x, y) else lineTo(x, y)
                }
            }
            drawPath(line, C.Violet, style = Stroke(r.height * 0.05f, cap = StrokeCap.Round))
            label(name, Offset(c.x, r.top + r.height * 0.24f), r.height * 0.16f, C.Sub, r.width * 0.9f)
        }
        t.id == "tach" || t.id == "speedo" || t.style.isNotEmpty() && !t.style.startsWith("sd:") && !t.style.startsWith("nav:") -> {
            drawRoundRect(C.Card, r.topLeft, r.size, corner)
            val st = dialStyle(DialOptions.parse(t.style).base)
            val d = minOf(r.width, r.height) * 0.42f
            drawCircle(st.face.lastOrNull() ?: C.Bg, d, c)
            ring(c, d * 0.86f, st.arc?.lastOrNull() ?: st.needle, 0.55f, st.track)
            label(name, Offset(c.x, c.y + d * 0.2f), d * 0.32f, st.numbers, d * 1.6f)
        }
        else -> {
            drawRoundRect(C.CardHi, r.topLeft, r.size, corner)
            label(name, Offset(c.x, c.y + r.height * 0.08f), minOf(r.height * 0.28f, r.width * 0.16f), C.Sub, r.width * 0.9f)
        }
    }
}

private fun DrawScope.ring(c: Offset, rad: Float, col: Color, share: Float, track: Color = Color(0x33FFFFFF)) {
    val tl = Offset(c.x - rad, c.y - rad)
    val sz = Size(rad * 2, rad * 2)
    val st = Stroke(rad * 0.14f, cap = StrokeCap.Round)
    drawArc(track, 135f, 270f, false, tl, sz, style = st)
    drawArc(col, 135f, 270f * share, false, tl, sz, style = st)
}

/** [text] centred at [at], smaller as far as it needs to fit [maxWidth]. */
private fun DrawScope.label(text: String, at: Offset, size: Float, col: Color, maxWidth: Float) {
    if (text.isEmpty() || size < 4f) return
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = col.toArgb(); textSize = size; textAlign = android.graphics.Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    val s = tr(text)
    val w = p.measureText(s)
    if (w > maxWidth && w > 0f) p.textSize = size * maxWidth / w
    if (p.textSize < 4f) return
    drawContext.canvas.nativeCanvas.drawText(s, at.x, at.y, p)
}

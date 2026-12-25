package kg.forester.sg.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kg.forester.sg.service.DynoCalc
import kg.forester.sg.service.DynoPoint
import kotlin.math.abs

private fun tick(v: Float) = if (abs(v - v.toInt()) < 0.01f) "${v.toInt()}" else "%.1f".format(v)

/**
 * The power (left scale) and torque (right scale) of a pull over the rpm, on a grid of round numbers; [ref], the pull
 * compared with, on the same scales in the same colours, dashed and paler, the difference in % under them. [percent]:
 * each curve to its own peak, for where the curve moved and not how high it is. Circles: the torque's peak and where
 * the power starts to fall.
 */
@Composable
fun DynoChart(cur: List<DynoPoint>, ref: List<DynoPoint>?, percent: Boolean, modifier: Modifier) {
    val a = remember(cur, percent) { if (percent) DynoCalc.percentOfPeak(cur) else cur }
    val b = remember(ref, percent) { ref?.let { if (percent) DynoCalc.percentOfPeak(it) else it } }
    val diff = remember(a, b) { b?.let { DynoCalc.diffPct(a, it) } ?: emptyList() }
    val all = remember(a, b) { a + (b ?: emptyList()) }
    if (all.isEmpty()) return
    val axes = remember(all) { DynoCalc.axes(all.maxOf { it.hp }, all.maxOf { it.nm }) }
    val ticks = remember(all) { DynoCalc.rpmTicks(all.minOf { it.rpm }, all.maxOf { it.rpm }) }
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) }
    val violet = C.Violet
    val blue = C.Blue
    val ink = rememberAxisInk()
    Canvas(modifier) {
        val lineH = ink.line
        val gap = 5.dp.toPx()
        val hpText = (0..axes.lines).map { tick(axes.hpStep * it) }
        val nmText = (0..axes.lines).map { tick(axes.nmStep * it) }
        // the difference in % under the curves, where its number has a place of its own under the scale's zero
        val plotBottom = size.height - lineH - 2.dp.toPx()
        val top = lineH / 2
        val strip = b != null && diff.isNotEmpty() && plotBottom - top > lineH * 9
        val most = maxOf(2f, diff.maxOfOrNull { abs(it.second) } ?: 0f)
        val mostText = "±%.0f %%".format(most)
        val left = (hpText.map(ink::width) + if (strip) ink.width(mostText) else 0f).max() + gap
        val right = nmText.maxOf(ink::width) + gap
        val w = size.width - left - right
        val stripH = if (strip) maxOf((plotBottom - top) * 0.2f, lineH * 2.2f) else 0f
        val bottom = plotBottom - stripH
        val h = bottom - top
        val r0 = ticks.first().toFloat()
        val r1 = ticks.last().toFloat()
        fun x(r: Int) = left + (r - r0) / (r1 - r0) * w
        val hpTop = axes.lines * axes.hpStep
        val nmTop = axes.lines * axes.nmStep
        fun yHp(v: Float) = bottom - v / hpTop * h
        fun yNm(v: Float) = bottom - v / nmTop * h

        val thousands = ticks.filter { it % 1000 == 0 }
        for (r in ticks) drawLine(C.Border, Offset(x(r), top), Offset(x(r), plotBottom), if (r % 1000 == 0) 2f else 1f)
        spacedLabels(thousands.map(::x), thousands.map { ink.width("$it") }, size.width, gap * 2).forEachIndexed { i, lx ->
            if (lx != null) ink.draw(this, "${thousands[i]}", lx, size.height - lineH / 2, C.Sub)
        }
        // every line, or as many of them as their numbers have room for
        val every = kotlin.math.ceil(lineH * 1.1f / (h / axes.lines).coerceAtLeast(1f)).toInt().coerceAtLeast(1)
        for (i in 0..axes.lines) {
            val y = bottom - h * i / axes.lines
            drawLine(C.Border, Offset(left, y), Offset(left + w, y), if (i == 0) 2f else 1f)
            if (i % every != 0) continue
            ink.draw(this, hpText[i], left - gap, y, violet, Paint.Align.RIGHT)
            ink.draw(this, nmText[i], left + w + gap, y, blue)
        }

        fun line(c: List<DynoPoint>, y: (DynoPoint) -> Float, color: Color, width: Float, dashed: Boolean) {
            if (c.size < 2) return
            val path = Path()
            c.forEachIndexed { i, q -> if (i == 0) path.moveTo(x(q.rpm), y(q)) else path.lineTo(x(q.rpm), y(q)) }
            drawPath(path, color, style = Stroke(width, pathEffect = if (dashed) dash else null))
        }
        fun marks(c: List<DynoPoint>, hp: Color, nm: Color) {
            c.maxByOrNull { it.nm }?.let { drawCircle(nm, 4.dp.toPx(), Offset(x(it.rpm), yNm(it.nm))) }
            DynoCalc.dropAfter(c)?.let { r -> c.firstOrNull { it.rpm == r } }?.let { drawCircle(hp, 4.dp.toPx(), Offset(x(it.rpm), yHp(it.hp))) }
        }
        if (b != null) {
            line(b, { yHp(it.hp) }, violet.copy(alpha = 0.45f), 4f, true)
            line(b, { yNm(it.nm) }, blue.copy(alpha = 0.45f), 3f, true)
            marks(b, violet.copy(alpha = 0.45f), blue.copy(alpha = 0.45f))
        }
        line(a, { yHp(it.hp) }, violet, 4f, false)
        line(a, { yNm(it.nm) }, blue, 3f, false)
        marks(a, violet, blue)
        if (strip) {
            val mid = (bottom + plotBottom) / 2
            differenceStrip(diff, ::x, left, left + w, bottom, plotBottom, w / ((r1 - r0) / 100f), most)
            ink.draw(this, mostText, left - gap, mid, C.Sub, Paint.Align.RIGHT)
        }
    }
}

/** Bars of the difference in %, up in green for more than the pull compared with, down in red for less; [most] fills it. */
private fun DrawScope.differenceStrip(
    diff: List<Pair<Int, Float>>, x: (Int) -> Float, left: Float, right: Float, top: Float, bottom: Float, per100: Float, most: Float,
) {
    val mid = (top + bottom) / 2
    drawLine(C.Border, Offset(left, mid), Offset(right, mid), 2f)
    val half = (bottom - top) / 2 - 3f
    val rpmStep = diff.zipWithNext { p, q -> q.first - p.first }.minOrNull() ?: 100
    val bar = (per100 * rpmStep / 100f * 0.7f).coerceAtLeast(2f)
    for ((r, d) in diff) {
        val len = d / most * half
        val color = if (d >= 0f) C.Green else C.Red
        drawRect(color, Offset(x(r) - bar / 2, if (d >= 0f) mid - len else mid), Size(bar, abs(len)))
    }
}

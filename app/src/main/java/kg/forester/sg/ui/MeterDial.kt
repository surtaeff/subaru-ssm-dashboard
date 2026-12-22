package kg.forester.sg.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kg.forester.sg.data.tr
import kotlin.math.cos
import kotlin.math.sin

/**
 * An instrument that shows the value now and the trip's lowest and highest at once: as marks on the scale and as numbers
 * under the big one. [Meter.NEEDLE]: a needle whose number sits in the opening of the scale, where the needle never goes.
 * [Meter.LED]: a ring of segments, the one at the value glowing, the number in the middle.
 */
@Composable
internal fun MeterDial(
    value: State<Float?>, max: Float, step: Float, labelDiv: Float, unit: String, scaleNote: String?, redFrom: Float?,
    modifier: Modifier, style: DialStyle, min: Float, format: String, range: () -> Pair<Float, Float>?, warn: WarnRule?, name: String? = null,
) {
    val reading = remember(value, min, max) { derivedStateOf { (value.value ?: min).coerceIn(min, max) } }
    val anim = rememberSmooth(reading, max - min) { value.value != null }
    val text by rememberDigits { value.value?.let { format.format(it) } ?: "—" }
    val peaks = rememberUpdatedState(range)
    val shown = rememberUpdatedState(text)
    val dial = remember(style, min, max, step, labelDiv, unit, scaleNote, redFrom, format, warn, reading, anim, value, name) {
        Modifier.drawWithCache {
            val art = MeterArt(style, min, max, step, labelDiv, unit, scaleNote, redFrom, format, size, size.minDimension / density, name)
            val base = obtainGraphicsLayer().apply {
                compositingStrategy = CompositingStrategy.Offscreen
                record { with(art) { base() } }
            }
            onDrawBehind {
                anim.quantum = (max - min) * 0.5f / (size.minDimension * 1.9f).coerceAtLeast(1f)
                drawLayer(base)
                val v = value.value
                val hot = warn?.hits(v) == true || (redFrom != null && v != null && v >= redFrom)
                with(art) { live(anim.value.floatValue.takeIf { v != null }, shown.value, peaks.value(), hot) }
            }
        }
    }
    Box(modifier.graphicsLayer(), contentAlignment = Alignment.Center) { Box(Modifier.fillMaxSize().then(dial)) }
}

/** The drawing of a [MeterDial] at one size, apart from Compose's state so the USB display draws the same one. */
internal class MeterArt(
    private val st: DialStyle, private val min: Float, private val max: Float, private val step: Float, private val labelDiv: Float,
    unit: String, private val note: String?, private val redFrom: Float?, private val format: String, size: Size, sideDp: Float,
    private val name: String? = null,
) {
    private val led = st.meter == Meter.LED
    private val r = size.minDimension / 2f * 0.985f
    private val c = Offset(size.width / 2f, size.height / 2f)
    private val unitText = tr(unit)
    /** What is left out as the dial gets small: every other number, then the trip's figures in numbers. */
    private val all = sideDp >= 120f
    private val figures = sideDp >= 90f
    private val big = designNumeralScale(st)
    private val widest = listOf(format.format(min), format.format(max)).maxBy { it.length }
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        fontFeatureSettings = "tnum"
    }

    private fun at(deg: Float, rad: Float): Offset {
        val a = Math.toRadians(deg.toDouble())
        return Offset(c.x + r * rad * cos(a).toFloat(), c.y + r * rad * sin(a).toFloat())
    }

    /** The size [text] gets: [size] of the radius, less when it would be wider than [width] of it. */
    private fun fitted(text: String, size: Float, width: Float): Float {
        p.textSize = r * size
        val w = p.measureText(text)
        return if (w > r * width) p.textSize * r * width / w else p.textSize
    }

    private fun DrawScope.put(text: String, x: Float, y: Float, px: Float, col: Color, align: android.graphics.Paint.Align = android.graphics.Paint.Align.CENTER) {
        p.textSize = px
        p.textAlign = align
        p.color = col.toArgb()
        drawContext.canvas.nativeCanvas.drawText(text, x, y, p)
    }

    fun DrawScope.base() {
        drawCircle(Brush.radialGradient(st.face, c, r), r, c)
        if (led) ledBase() else needleBase()
        for ((v, label) in designLabels(st, min, max, step, labelDiv, all)) {
            val deg = MeterMath.deg(v, min, max)
            val o = at(deg, if (led) 0.70f else 0.66f)
            val px = fitted(label, (if (led) 0.125f else 0.16f) * big, 0.30f)
            put(label, o.x, o.y + px * 0.36f, px, if (redFrom != null && v >= redFrom) st.red else st.numbers)
        }
        // with the name on the face the unit and its «x1000» share the line under it
        val y = if (led) -0.36f else -0.30f
        if (name != null) {
            val top = tr(name)
            val under = listOfNotNull(unitText.ifEmpty { null }, note).joinToString(" ")
            // between the needle's numbers there is a line more than over the ring's big one
            put(top, c.x, c.y + r * (if (led) 0.70f else -0.32f), fitted(top, 0.13f, if (led) 0.9f else 0.66f), st.numbers)
            if (under.isNotEmpty()) put(under, c.x, c.y + r * (if (led) y else -0.17f), fitted(under, 0.11f, 0.62f), st.unit)
            return
        }
        if (unitText.isNotEmpty()) put(unitText, c.x, c.y + r * y, fitted(unitText, 0.13f, 0.66f), st.unit)
        if (note != null && all) put(note, c.x, c.y + r * (y + 0.12f), r * 0.09f, st.unit.copy(alpha = 0.7f))
    }

    private fun DrawScope.needleBase() {
        drawCircle(st.red, r * 0.99f, c, style = Stroke(r * 0.02f))
        drawCircle(st.rim, r * 0.965f, c, style = Stroke(r * 0.022f))
        val steps = Math.round((max - min) / step).coerceIn(1, 40)
        val n = steps * 5
        for (i in 0..n) {
            val v = min + (max - min) * i / n
            val major = i % 5 == 0
            val col = if (redFrom != null && v >= redFrom) st.red else if (major) st.tickMajor else st.tickMinor
            val deg = MeterMath.deg(v, min, max)
            drawLine(col, at(deg, if (major) 0.80f else 0.86f), at(deg, 0.92f), r * (if (major) 0.026f else 0.012f))
        }
    }

    private fun DrawScope.ledBase() {
        drawCircle(st.rim, r * 0.99f, c, style = Stroke(r * 0.02f))
        val redSeg = redFrom?.takeIf { it < max }?.let { MeterMath.segment(it, min, max) } ?: Int.MAX_VALUE
        for (i in 0 until MeterMath.SEGMENTS) segment(i, if (i >= redSeg) st.red.copy(alpha = 0.55f) else st.track)
    }

    private fun DrawScope.segment(i: Int, col: Color, from: Float = 0.80f, to: Float = 0.93f, width: Float = 0.045f) {
        val deg = MeterMath.segmentDeg(i)
        drawLine(col, at(deg, from), at(deg, to), r * width)
    }

    /** [v]: where the needle or the lit segment stands, null = no reading (the number then says so, nothing points). */
    fun DrawScope.live(v: Float?, text: String, range: Pair<Float, Float>?, hot: Boolean) {
        if (led) {
            range?.let { (lo, hi) ->
                segment(MeterMath.segment(lo, min, max), st.lowMark, 0.78f, 0.95f, 0.055f)
                segment(MeterMath.segment(hi, min, max), st.highMark, 0.78f, 0.95f, 0.055f)
            }
            if (v != null) {
                val i = MeterMath.segment(v, min, max)
                val col = if (hot) st.red else st.needle
                segment(i, col.copy(alpha = 0.18f), 0.75f, 1.0f, 0.24f)
                segment(i, col.copy(alpha = 0.35f), 0.74f, 0.98f, 0.14f)
                segment(i, col, 0.76f, 0.97f, 0.075f)
            }
        } else {
            range?.let { (lo, hi) -> mark(MeterMath.deg(lo, min, max), st.lowMark); mark(MeterMath.deg(hi, min, max), st.highMark) }
            if (v != null) needle(MeterMath.deg(v, min, max))
            drawCircle(st.hub ?: st.rim, r * 0.085f, c)
            drawCircle(st.needle, r * 0.04f, c)
        }
        if (!st.hideValue) {
            val px = if (led) fitted(widest, MeterMath.LED_NUM * big.coerceAtMost(1.1f), MeterMath.LED_NUM_W)
                else fitted(widest, MeterMath.NEEDLE_NUM * big.coerceAtMost(1f), MeterMath.NEEDLE_NUM_W)
            // a value past the scale's end may be longer than the widest number on it
            p.textSize = px
            val w = p.measureText(text)
            val top = r * (if (led) MeterMath.LED_NUM_W else MeterMath.NEEDLE_NUM_W)
            put(text, c.x, c.y + r * (if (led) MeterMath.LED_BASE else MeterMath.NEEDLE_BASE), if (w > top) px * top / w else px, if (hot) st.red else st.value)
        }
        if (range != null && figures) figures(range)
    }

    /** The trip's lowest and highest in numbers, each after a triangle in its mark's colour. */
    private fun DrawScope.figures(range: Pair<Float, Float>) {
        val lo = format.format(range.first)
        val hi = format.format(range.second)
        // on the ring: above the first and the last number of the scale, whose tops are at 0.45
        val y = c.y + r * (if (led) 0.39f else 0.83f)
        val room = if (led) 1.0f else 0.84f
        val gap = 0.10f
        val tri = 0.09f
        val px = fitted(lo + hi, if (led) 0.18f else 0.155f, room - gap - 2 * tri - 0.06f)
        p.textSize = px
        val wl = p.measureText(lo)
        val wh = p.measureText(hi)
        var x = c.x - (wl + wh + r * (gap + 2 * tri)) / 2
        fun one(text: String, w: Float, up: Boolean, col: Color) {
            val h = px * 0.5f
            val s = r * 0.065f
            val path = Path().apply {
                val a = y - px * 0.08f
                if (up) { moveTo(x, a); lineTo(x + s, a); lineTo(x + s / 2, a - h) } else { moveTo(x, a - h); lineTo(x + s, a - h); lineTo(x + s / 2, a) }
                close()
            }
            drawPath(path, col)
            put(text, x + r * tri, y, px, st.numbers, android.graphics.Paint.Align.LEFT)
            x += r * (tri + gap) + w
        }
        one(lo, wl, false, st.lowMark)
        one(hi, wh, true, st.highMark)
    }

    private fun DrawScope.mark(deg: Float, col: Color) {
        val tip = at(deg, 0.88f)
        val path = Path().apply {
            moveTo(tip.x, tip.y)
            at(deg - 4.5f, 1.0f).let { lineTo(it.x, it.y) }
            at(deg + 4.5f, 1.0f).let { lineTo(it.x, it.y) }
            close()
        }
        drawPath(path, col)
        drawPath(path, Color.Black.copy(alpha = 0.6f), style = Stroke(r * 0.01f))
    }

    private fun DrawScope.needle(deg: Float) {
        val a = Math.toRadians(deg.toDouble())
        val nx = -sin(a).toFloat() * r
        val ny = cos(a).toFloat() * r
        val tip = at(deg, MeterMath.TIP)
        val tail = at(deg + 180f, MeterMath.TAIL)
        val h = MeterMath.HALF
        val path = Path().apply {
            moveTo(tail.x + nx * h, tail.y + ny * h)
            lineTo(tail.x - nx * h, tail.y - ny * h)
            lineTo(tip.x - nx * 0.007f, tip.y - ny * 0.007f)
            lineTo(tip.x + nx * 0.007f, tip.y + ny * 0.007f)
            close()
        }
        drawLine(Color.Black.copy(alpha = 0.35f), tail + Offset(r * 0.015f, r * 0.02f), tip + Offset(r * 0.015f, r * 0.02f), r * 0.035f, StrokeCap.Round)
        drawPath(path, st.needle)
    }
}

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
import androidx.compose.ui.geometry.CornerRadius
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
import androidx.compose.ui.platform.LocalContext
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
    val ctx = LocalContext.current
    val lcd = remember(style.readout) {
        if (style.readout?.segments != true) null
        else runCatching { androidx.core.content.res.ResourcesCompat.getFont(ctx, kg.forester.sg.R.font.dseg7_bold_italic) }.getOrNull()
    }
    val dial = remember(style, min, max, step, labelDiv, unit, scaleNote, redFrom, format, warn, reading, anim, value, name, lcd) {
        Modifier.drawWithCache {
            val art = MeterArt(style, min, max, step, labelDiv, unit, scaleNote, redFrom, format, size, size.minDimension / density, name, lcd)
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
    /** The segment font, for a number on an LCD («Цифры в центре»). */
    private val lcd: android.graphics.Typeface? = null,
) {
    private val led = st.meter == Meter.LED
    private val r = size.minDimension / 2f * 0.985f
    private val c = Offset(size.width / 2f, size.height / 2f)
    private val unitText = tr(unit)
    /** What is left out as the dial gets small: every other number, then the trip's figures in numbers. */
    private val all = sideDp >= 120f
    private val figures = sideDp >= 90f
    private val big = designNumeralScale(st)
    private val widest = ReadingMath.widest(format, min, max)
    private val ro = st.readout
    private val face = if (ro?.segments == true && lcd != null) lcd else android.graphics.Typeface.DEFAULT_BOLD
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        fontFeatureSettings = "tnum"
    }
    private val labels = designLabels(st, min, max, step, labelDiv, all)
    private val labelSize = (if (led) 0.125f else 0.16f) * big

    /** How wide the number at its longest is, in its own text sizes. */
    private val wide = longest()
    /** The box of the number in text sizes: the digits alone, or with the frame round them. */
    private val boxW = wide + (if (ro == null) 0f else if (ro.segments) MeterMath.LCD_PAD else MeterMath.FRAME_PAD)
    private val boxH = if (ro == null) MeterMath.DIGIT else if (ro.segments) MeterMath.LCD_H else MeterMath.FRAME_H
    /** The number's text size, the largest the scale and the needle leave it; a driver's own size only lowers it. */
    private val numPx = r * st.reading.coerceAtMost(1f) *
        (if (led) MeterMath.ledSize(boxW, boxH, halfLabel()) else MeterMath.needleSize(boxW, boxH, halfLabel()))
    /** The last text on the segments and the unlit digits behind it: a frame of the needle makes no strings. */
    private var litOf = ""
    private var lit = ""
    private var unlit = ""

    private fun longest(): Float {
        p.typeface = face
        p.textSize = 100f
        val w = p.measureText(if (ro?.segments == true) ReadingMath.unlit(widest, widest, 1) else widest)
        p.typeface = android.graphics.Typeface.DEFAULT_BOLD
        return w / 100f
    }

    /** Half the width of the scale's widest number, in shares of the radius. */
    private fun halfLabel(): Float {
        p.textSize = r * labelSize
        return minOf((labels.maxOfOrNull { p.measureText(it.second) } ?: 0f) / r, LABEL_W) / 2f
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
        facePattern(st.pattern, st.patternColor, c, r)
        if (led) ledBase() else needleBase()
        for ((v, label) in labels) {
            val deg = MeterMath.deg(v, min, max)
            val o = at(deg, if (led) 0.70f else 0.66f)
            val px = fitted(label, labelSize, LABEL_W)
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
            when {
                st.ticks == TickShape.DOT -> drawCircle(col, r * (if (major) 0.034f else 0.014f), at(deg, 0.875f))
                st.ticks == TickShape.TRIANGLE && major -> drawPath(Path().apply {
                    at(deg, 0.79f).let { moveTo(it.x, it.y) }
                    at(deg - 3.4f, 0.925f).let { lineTo(it.x, it.y) }
                    at(deg + 3.4f, 0.925f).let { lineTo(it.x, it.y) }
                    close()
                }, col)
                else -> drawLine(col, at(deg, if (major) 0.80f else 0.86f), at(deg, 0.92f), r * (if (major) 0.026f else 0.012f))
            }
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
        if (!st.hideValue) number(text, hot)
        if (range != null && figures) figures(range)
    }

    /** The number in the place the instrument has for it, as «Цифры в центре» says: plain, on an LCD, in a frame. */
    private fun DrawScope.number(text: String, hot: Boolean) {
        val col = if (hot) st.red else st.value
        val base = c.y + r * (if (led) MeterMath.LED_BASE else MeterMath.NEEDLE_BASE)
        if (ro == null) { put(text, c.x, base, sized(text), col); return }
        val w = numPx * boxW
        val h = numPx * boxH
        val at = Offset(c.x - w / 2f, if (led) c.y - h / 2f else base - h)
        drawRoundRect(ro.bg, at, Size(w, h), CornerRadius(h * 0.14f))
        drawRoundRect(ro.border, at, Size(w, h), CornerRadius(h * 0.14f), style = Stroke(r * 0.008f))
        if (!ro.segments) { put(text, c.x, at.y + h / 2f + numPx * MeterMath.DIGIT / 2f, sized(text), col); return }
        if (text != litOf) { litOf = text; lit = ReadingMath.lit(text); unlit = ReadingMath.unlit(text, widest, 1) }
        p.typeface = face
        val px = sized(lit)
        // a segment digit is as tall as its text size, and a «1» as wide as an «8»: lit and unlit ones line up from the right
        val right = c.x + numPx * wide / 2f
        val y = at.y + h / 2f + px / 2f
        put(unlit, right, y, px, ro.ghost, android.graphics.Paint.Align.RIGHT)
        put(lit, right, y, px, if (hot) st.red else ro.fg, android.graphics.Paint.Align.RIGHT)
        p.typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    /** A value past the scale's end may be longer than the widest number on it, then it takes a smaller size. */
    private fun sized(text: String): Float {
        p.textSize = numPx
        val w = p.measureText(text)
        val most = numPx * wide * 1.01f
        return if (w > most) numPx * most / w else numPx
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

    private companion object {
        /** A number of the scale is no wider than this. */
        const val LABEL_W = 0.30f
    }
}

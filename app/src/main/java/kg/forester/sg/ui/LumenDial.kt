package kg.forester.sg.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kg.forester.sg.data.tr
import kotlin.math.hypot

/**
 * The night instruments (the owner's mockups, 2026-12-22): a dark face, a track of light lit up to the value, the number big
 * in the middle. Each kind is a track of its own shape and what lies round it; [aspect] its width over its height.
 */
enum class Lumen(val aspect: Float = 1f) {
    ARC, FINE, CARBON, HORIZON(1.7f), TURBINE, CAPSULE(1.8f), SILVER, HUD, OCTAGON(1.35f), SUNSET;

    /** A short red needle at the value instead of a light alone. */
    val needle: Boolean get() = this == CARBON || this == SILVER
    val round: Boolean get() = this != HORIZON && this != CAPSULE && this != OCTAGON
}

@Composable
internal fun LumenDial(
    kind: Lumen, value: State<Float?>, max: Float, step: Float, labelDiv: Float, unit: String, scaleNote: String?, redFrom: Float?,
    modifier: Modifier, style: DialStyle, min: Float, format: String, range: () -> Pair<Float, Float>?, warn: WarnRule?,
    name: String?, gear: (() -> ShownGear?)?,
) {
    val reading = remember(value, min, max) { derivedStateOf { (value.value ?: min).coerceIn(min, max) } }
    val anim = rememberSmooth(reading, max - min) { value.value != null }
    val text by rememberDigits { value.value?.let { format.format(it) } ?: "—" }
    val shown = rememberUpdatedState(text)
    val peaks = rememberUpdatedState(range)
    val lever = rememberUpdatedState(gear)
    val flat = C.flat
    val dial = remember(kind, style, min, max, step, labelDiv, unit, scaleNote, redFrom, format, warn, reading, anim, value, name, flat) {
        Modifier.drawWithCache {
            val art = LumenArt(kind, style, min, max, step, labelDiv, unit, scaleNote, redFrom, format, size, size.minDimension / density, name, flat)
            val base = obtainGraphicsLayer().apply {
                compositingStrategy = CompositingStrategy.Offscreen
                record { with(art) { base() } }
            }
            onDrawBehind {
                anim.quantum = (max - min) * 0.5f / art.length.coerceAtLeast(1f)
                drawLayer(base)
                val v = value.value
                val hot = warn?.hits(v) == true || (redFrom != null && v != null && v >= redFrom)
                with(art) { live(anim.value.floatValue.takeIf { v != null }, shown.value, peaks.value(), hot, lever.value?.invoke()) }
            }
        }
    }
    Box(modifier.graphicsLayer().then(dial))
}

/** One size of a [Lumen] instrument: what stays ([base]) and what moves ([live]). Also drawn on the USB display. */
internal class LumenArt(
    private val kind: Lumen, private val st: DialStyle, private val min: Float, private val max: Float, private val step: Float,
    private val labelDiv: Float, unit: String, note: String?, private val redFrom: Float?, private val format: String,
    size: Size, sideDp: Float, private val name: String?, private val flat: Boolean,
) {
    private val bw = minOf(size.width, size.height * kind.aspect)
    private val bh = bw / kind.aspect
    private val mid = Offset(size.width / 2f, size.height / 2f)
    /** The unit of every length: half the height of the instrument. */
    private val q = bh / 2f * 0.97f
    /** The centre of the arc; the flat arc's lies near the foot. */
    private val c = if (kind == Lumen.HORIZON) Offset(mid.x, mid.y + q * 0.74f) else mid
    private val r = if (kind == Lumen.HORIZON) minOf(bw / 2f * 0.93f, q * 1.62f) else q * (if (kind == Lumen.TURBINE) 0.86f else 0.9f)
    private val unitText = listOfNotNull(tr(unit).ifEmpty { null }, note).joinToString(" ")
    private val all = sideDp >= 120f
    private val widest = listOf(format.format(min), format.format(max)).maxBy { it.length }
    private val deep = st.arc?.first() ?: st.needle
    private val light = st.arc?.last() ?: st.needle

    private val track = Path().apply {
        val a = bw / 2f * 0.95f
        val b = q * 0.93f
        fun x(k: Float) = mid.x + a * k
        fun y(k: Float) = mid.y + b * k
        when (kind) {
            Lumen.HORIZON -> addArc(Rect(c, r), 183f, 174f)
            Lumen.CAPSULE -> {
                moveTo(x(-0.62f), y(1f))
                cubicTo(x(-0.86f), y(0.95f), x(-1.06f), y(0.62f), x(-0.98f), y(0.22f))
                cubicTo(x(-0.92f), y(-0.3f), x(-0.80f), y(-1f), x(-0.55f), y(-1f))
                lineTo(x(0.55f), y(-1f))
                cubicTo(x(0.80f), y(-1f), x(0.92f), y(-0.3f), x(0.98f), y(0.22f))
                cubicTo(x(1.06f), y(0.62f), x(0.86f), y(0.95f), x(0.62f), y(1f))
            }
            Lumen.OCTAGON -> {
                moveTo(x(-0.62f), y(1f)); lineTo(x(-1f), y(0.45f)); lineTo(x(-1f), y(-0.3f)); lineTo(x(-0.55f), y(-1f))
                lineTo(x(0.55f), y(-1f)); lineTo(x(1f), y(-0.3f)); lineTo(x(1f), y(0.45f)); lineTo(x(0.62f), y(1f))
            }
            else -> addArc(Rect(c, r), 135f, 270f)
        }
    }
    private val measure = PathMeasure().apply { setPath(track, false) }
    val length: Float = measure.length
    private val piece = Path()
    private val red = redFrom?.takeIf { it < max }?.let { GaugeMath.share(it, min, max) }
    private val along = if (kind == Lumen.SUNSET) Brush.horizontalGradient(listOf(deep, deep, light, st.red, st.red), mid.x - bw / 2, mid.x + bw / 2)
        else Brush.horizontalGradient(listOf(deep, light, light), mid.x - bw / 2, mid.x + bw / 2)

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { fontFeatureSettings = "tnum" }
    private val numberFace = Typeface.create(Typeface.DEFAULT_BOLD, if (st.italic) Typeface.BOLD_ITALIC else Typeface.BOLD)

    /** The point [share] of the way along the track, [k]·q inside it (outside when negative). */
    private fun at(share: Float, k: Float): Offset {
        val d = length * share.coerceIn(0f, 1f)
        val o = measure.getPosition(d)
        val t = measure.getTangent(d)
        val n = hypot(t.x, t.y).coerceAtLeast(1e-4f)
        return Offset(o.x - t.y / n * q * k, o.y + t.x / n * q * k)
    }

    private fun part(from: Float, to: Float): Path {
        piece.reset()
        if (to > from) measure.getSegment(length * from.coerceIn(0f, 1f), length * to.coerceIn(0f, 1f), piece, true)
        return piece
    }

    private fun fitted(text: String, size: Float, width: Float, face: Typeface = Typeface.DEFAULT_BOLD): Float {
        p.typeface = face
        p.textSize = q * size
        val w = p.measureText(text)
        return if (w > q * width) p.textSize * q * width / w else p.textSize
    }

    private fun DrawScope.put(text: String, x: Float, y: Float, px: Float, col: Color, face: Typeface = Typeface.DEFAULT_BOLD) {
        p.typeface = face
        p.textSize = px
        p.textAlign = Paint.Align.CENTER
        p.color = col.toArgb()
        drawContext.canvas.nativeCanvas.drawText(text, x, y, p)
    }

    private val lineW = q * when (kind) {
        Lumen.FINE, Lumen.HORIZON -> 0.05f
        Lumen.CARBON, Lumen.SILVER, Lumen.SUNSET -> 0.07f
        Lumen.CAPSULE, Lumen.OCTAGON -> 0.10f
        else -> 0.12f
    }

    /** The number's base line; the unit, the gear and the name go from it. */
    private val numberY = when (kind) {
        Lumen.HORIZON -> c.y - q * 0.18f
        else -> mid.y + q * 0.14f
    }

    fun DrawScope.base() {
        face()
        val dim = st.track
        drawPath(part(0f, 1f), dim, style = Stroke(lineW, cap = StrokeCap.Butt, join = StrokeJoin.Round))
        red?.let {
            val soft = kind == Lumen.ARC || kind == Lumen.HORIZON || kind == Lumen.TURBINE
            drawPath(part(it, 1f), st.red.copy(alpha = if (kind.needle) 1f else 0.6f), style = Stroke(lineW * (if (soft) 0.5f else 1f)))
        }
        if (kind != Lumen.HUD) ticks()
        labels()
        val y = numberY + q * 0.24f
        if (unitText.isNotEmpty()) put(unitText, mid.x, y, fitted(unitText, 0.15f, 0.8f), st.unit)
        if (name != null) {
            val top = tr(name)
            put(top, mid.x, numberY - q * (if (kind == Lumen.HORIZON) 0.60f else 0.50f), fitted(top, 0.13f, if (kind.round) 0.72f else 0.9f, Typeface.DEFAULT), st.unit)
        }
    }

    private fun DrawScope.ticks() {
        val steps = Math.round((max - min) / step).coerceIn(1, 40)
        val minor = if (kind == Lumen.FINE) (if (all) 10 else 5) else 2
        val n = steps * minor
        for (i in 0..n) {
            val s = i / n.toFloat()
            val major = i % minor == 0
            val hot = red != null && s >= red - 1e-4f
            val col = if (hot) st.red else if (major) st.tickMajor else st.tickMinor
            val out = -lineW / q / 2f
            drawLine(col, at(s, out), at(s, if (major) 0.10f else 0.055f), q * (if (major) 0.022f else 0.011f))
        }
    }

    private fun DrawScope.labels() {
        // a ring of its own light holds no numbers: there is no room between it and the value
        if (kind == Lumen.HUD) return
        for ((v, label) in designLabels(st, min, max, step, labelDiv, all)) {
            val s = GaugeMath.share(v, min, max)
            // the ends of an open frame would write over its foot
            if (!kind.round && (s < 0.07f || s > 0.93f) && kind != Lumen.HORIZON) continue
            val o = at(s, if (kind == Lumen.HORIZON) 0.26f else 0.25f)
            val px = fitted(label, 0.135f * designNumeralScale(st), 0.30f)
            put(label, o.x, o.y + px * 0.36f, px, if (red != null && s >= red) st.red else st.numbers)
        }
    }

    private fun ring(k: Float) = Rect(c, r * k)

    private fun DrawScope.arc(k: Float, from: Float, sweep: Float, col: Color, w: Float) {
        val b = ring(k)
        drawArc(col, from, sweep, false, b.topLeft, b.size, style = Stroke(q * w))
    }

    private fun DrawScope.face() {
        val glow = st.glow ?: deep
        when (kind) {
            Lumen.HORIZON -> horizon(glow)
            Lumen.CAPSULE, Lumen.OCTAGON -> {
                val shape = Path().apply { addPath(track); close() }
                drawPath(shape, Brush.radialGradient(st.face, mid, bw * 0.55f))
                if (kind == Lumen.OCTAGON) drawPath(shape, st.rim, style = Stroke(q * 0.19f, join = StrokeJoin.Round))
                if (kind == Lumen.CAPSULE) for (k in -3..3) drawLine(
                    Brush.verticalGradient(listOf(Color.Transparent, glow.copy(alpha = 0.35f)), mid.y + q * 0.45f, mid.y + q * 0.9f),
                    Offset(mid.x + q * 0.05f * k, mid.y + q * 0.45f), Offset(mid.x + q * 0.24f * k, mid.y + q * 0.9f), q * 0.014f)
            }
            else -> {
                drawCircle(Brush.radialGradient(st.face, c, q), q, c)
                if (kind == Lumen.CARBON) weave()
                when (kind) {
                    Lumen.ARC -> { drawCircle(glow.copy(alpha = 0.25f), r * 0.60f, c, style = Stroke(q * 0.008f)); arc(1.09f, 120f, 300f, glow.copy(alpha = 0.35f), 0.01f) }
                    Lumen.FINE -> arc(1.09f, 160f, 220f, glow.copy(alpha = 0.3f), 0.012f)
                    Lumen.SILVER, Lumen.CARBON -> {
                        drawCircle(Brush.verticalGradient(listOf(st.rim, st.rim.copy(alpha = 0.15f)), c.y - q, c.y + q), q * 0.985f, c, style = Stroke(q * 0.03f))
                        if (kind == Lumen.SILVER) drawCircle(st.rim.copy(alpha = 0.25f), r * 0.60f, c, style = Stroke(q * 0.01f))
                    }
                    Lumen.TURBINE -> {
                        drawCircle(Brush.verticalGradient(listOf(st.rim, st.rim.copy(alpha = 0.2f), st.rim), c.y - q, c.y + q), q * 0.975f, c, style = Stroke(q * 0.05f))
                        for (i in 0 until BLADES) blade(i, glow.copy(alpha = 0.16f))
                    }
                    Lumen.HUD -> {
                        for ((k, a) in listOf(1.09f to 0.35f, 0.80f to 0.5f, 0.72f to 0.25f)) drawCircle(glow.copy(alpha = a), r * k, c, style = Stroke(q * 0.008f))
                        for (i in 0 until 4) arc(0.80f, i * 90f + 25f, 40f, glow.copy(alpha = 0.7f), 0.022f)
                        for (i in 0 until 72) {
                            val a = Math.toRadians(i * 5.0)
                            val d = Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat())
                            drawLine(glow.copy(alpha = 0.4f), c + d * (r * 1.09f), c + d * (r * (if (i % 6 == 0) 1.04f else 1.07f)), q * 0.008f)
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun DrawScope.blade(i: Int, col: Color) {
        val s = (i + 0.5f) / BLADES
        drawLine(Brush.linearGradient(listOf(col, Color.Transparent), at(s, 0.06f), at(s, 0.42f)), at(s, 0.06f), at(s, 0.42f), q * 0.05f)
    }

    private fun DrawScope.weave() {
        val cell = q / 11f
        val clip = Path().apply { addOval(Rect(c, q * 0.96f)) }
        val canvas = drawContext.canvas
        canvas.save()
        canvas.clipPath(clip)
        var row = 0
        var y = c.y - q
        while (y < c.y + q) {
            var x = c.x - q + (row % 2) * cell
            while (x < c.x + q) { drawRect(Color(0x10FFFFFF), Offset(x, y), Size(cell, cell)); x += cell * 2 }
            y += cell
            row++
        }
        canvas.restore()
    }

    /** The flat arc's picture: a glow behind two ridges, dark below them where the number stands. */
    private fun DrawScope.horizon(glow: Color) {
        val dome = Path().apply { addArc(ring(0.97f), 180f, 180f); close() }
        drawPath(dome, Brush.radialGradient(st.face, c, r))
        val ground = c.y - q * 0.12f
        val canvas = drawContext.canvas
        canvas.save()
        canvas.clipPath(dome)
        drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.55f), glow.copy(alpha = 0.12f), Color.Transparent), Offset(c.x, ground - q * 0.25f), q * 0.85f), q * 0.85f, Offset(c.x, ground - q * 0.25f))
        for ((k, col) in listOf(1f to Color(0xFF0B2350), 0.62f to Color(0xFF050F26))) {
            val hill = Path().apply {
                moveTo(c.x - q * 1.05f, ground)
                RIDGE.forEachIndexed { i, h -> lineTo(c.x + q * (-1.05f + 2.1f * (i + 1) / (RIDGE.size + 1)), ground - q * 0.52f * h * k) }
                lineTo(c.x + q * 1.05f, ground)
                close()
            }
            drawPath(hill, col)
        }
        drawRect(Brush.verticalGradient(listOf(Color(0xFF050F26), Color(0xFF02060F)), ground, c.y), Offset(c.x - r, ground), Size(r * 2, c.y - ground))
        canvas.restore()
    }

    fun DrawScope.live(v: Float?, text: String, range: Pair<Float, Float>?, hot: Boolean, gear: ShownGear?) {
        if (v != null) {
            val s = GaugeMath.share(v, min, max)
            val lit = part(0f, s)
            if (!flat) {
                val halo = if (hot) st.red else st.glow ?: light
                drawPath(lit, halo.copy(alpha = 0.10f), style = Stroke(lineW * 2.6f, cap = StrokeCap.Butt))
                drawPath(lit, halo.copy(alpha = 0.18f), style = Stroke(lineW * 1.7f, cap = StrokeCap.Butt))
            }
            drawPath(lit, along, style = Stroke(lineW, cap = StrokeCap.Butt, join = StrokeJoin.Round))
            if (red != null && s > red) drawPath(part(red, s), st.red, style = Stroke(lineW * 1.15f))
            if (kind == Lumen.TURBINE) for (i in 0 until BLADES) if ((i + 0.5f) / BLADES <= s) blade(i, (if (hot) st.red else light).copy(alpha = 0.75f))
            if (kind.needle) needle(s)
            else drawLine(Color.White, at(s, -lineW / q * 0.75f), at(s, lineW / q * 0.75f), q * 0.022f, StrokeCap.Round)
        }
        range?.let { (lo, hi) -> mark(GaugeMath.share(lo, min, max), st.lowMark); mark(GaugeMath.share(hi, min, max), st.highMark) }
        if (!st.hideValue) {
            val wide = if (kind.round) 1.0f else 1.25f
            // the turbine's blades reach further in than the other rings
            val px = fitted(widest, (if (kind == Lumen.TURBINE) 0.44f else 0.48f) * st.reading.coerceIn(1f, 1.05f), wide, numberFace) * st.reading.coerceAtMost(1f)
            p.typeface = numberFace
            p.textSize = px
            val w = p.measureText(text)
            put(text, mid.x, numberY, if (w > q * wide) px * q * wide / w else px, if (hot) st.red else st.value, numberFace)
        }
        if (gear != null) gearBox(gear)
    }

    /** A small triangle outside the track at the trip's lowest or highest. */
    private fun DrawScope.mark(s: Float, col: Color) {
        val tip = at(s, lineW / q * 0.5f)
        val foot = at(s, -0.09f)
        val nx = (foot.y - tip.y) * 0.45f
        val ny = -(foot.x - tip.x) * 0.45f
        val path = Path().apply { moveTo(tip.x, tip.y); lineTo(foot.x + nx, foot.y + ny); lineTo(foot.x - nx, foot.y - ny); close() }
        drawPath(path, col)
        drawPath(path, Color.Black.copy(alpha = 0.6f), style = Stroke(q * 0.01f))
    }

    /** From the scale halfway in, never over the number. */
    private fun DrawScope.needle(s: Float) {
        val tip = at(s, -0.02f)
        val foot = at(s, 0.42f)
        val nx = (foot.y - tip.y) / 0.44f * 0.026f
        val ny = -(foot.x - tip.x) / 0.44f * 0.026f
        val path = Path().apply {
            moveTo(tip.x + nx * 0.35f, tip.y + ny * 0.35f); lineTo(foot.x + nx, foot.y + ny)
            lineTo(foot.x - nx, foot.y - ny); lineTo(tip.x - nx * 0.35f, tip.y - ny * 0.35f); close()
        }
        if (!flat) drawPath(path, st.needle.copy(alpha = 0.25f), style = Stroke(q * 0.06f, join = StrokeJoin.Round))
        drawPath(path, st.needle)
    }

    private fun DrawScope.gearBox(gear: ShownGear) {
        val h = q * 0.20f
        val w = q * 0.32f
        val top = numberY + q * (if (kind == Lumen.HORIZON) 0.29f else 0.34f)
        // the flat arc ends right under its unit
        if (kind == Lumen.HORIZON && top + h > mid.y + bh / 2f) return
        drawRoundRect(deep.copy(alpha = 0.22f), Offset(mid.x - w / 2, top), Size(w, h), CornerRadius(h * 0.3f))
        drawRoundRect(deep.copy(alpha = 0.6f), Offset(mid.x - w / 2, top), Size(w, h), CornerRadius(h * 0.3f), style = Stroke(q * 0.01f))
        put(gear.text, mid.x, top + h * 0.80f, h * 0.86f, light.aged(gear.old))
    }

    private companion object {
        const val BLADES = 27
        val RIDGE = listOf(0.18f, 0.42f, 0.30f, 0.62f, 0.48f, 0.80f, 0.55f, 1f, 0.66f, 0.86f, 0.44f, 0.58f, 0.30f, 0.40f, 0.14f)
    }
}

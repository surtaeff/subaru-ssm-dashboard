package kg.forester.sg.ui

import android.graphics.Bitmap
import android.graphics.LightingColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kg.forester.sg.data.SceneMath

/*
 * «Ночная сцена» (design spec F1): the car from behind under a glowing horizon, a floor of dots running towards the
 * viewer, speed streaks from the vanishing point, the tail-lights lit. Our own drawing in the theme's colours (the idea
 * is the Teyes launcher's; none of its pictures are used). Everything that can be is made once per size and accent
 * (brushes, the point arrays, the paints): a frame draws 4 point batches, at most 138 lines, a few ovals and bitmaps.
 */

/** What moves the scene, read on each frame. */
internal class SceneFrame {
    /** Road phase: the streaks' run (0..1, as the classic road's dashes). */
    var road = 0f
    /** The floor's rows moved on (0..1 of a row). */
    var floor = 0f
    /** 0 standing … 1 driving: the road and the streaks fade in. */
    var moving = 0f
    var speed = 0
    var accel = 0f
    var nitro = 0f
    /** −1..1, the vanishing point swings with a turn. */
    var turn = 0f
    /** Engine speed as 0..1: the bloom breathes with it. */
    var glow = 0f
}

/** The theme's colours for the scene: the accent, its second hue, and a third one beside them for the streaks. */
internal class SceneColours(val accent: Color, val deep: Color, val second: Color) {
    val third: Color = run {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(second.toArgb(), hsv)
        hsv[0] = (hsv[0] + 40f) % 360f
        Color(android.graphics.Color.HSVToColor(hsv))
    }
    /** The accent lifted towards white: the dots, the horizon line's core. */
    val light: Color = lerp(accent, Color.White, 0.35f)

    override fun equals(other: Any?) = other is SceneColours && other.accent == accent && other.deep == deep && other.second == second
    override fun hashCode() = accent.hashCode() * 31 + second.hashCode()
}

/**
 * The backdrop of the night scene for one size and set of colours: made in drawWithCache, drawn by [draw] on every
 * frame. On a weak head unit ([static]) all of it is one picture made here once, with lines for a floor and no streaks.
 */
internal class NightBackdrop(private val size: Size, private val c: SceneColours, private val static: Boolean, density: Density) {
    private val w = size.width
    private val h = size.height
    private val hz = h * SceneMath.HORIZON

    private val sky = Brush.verticalGradient(
        0f to Color(0xFF06060E),
        SceneMath.HORIZON * 0.55f to lerp(c.deep, Color(0xFF0B0A1D), 0.55f),
        SceneMath.HORIZON to lerp(Color(0xFF0B0A1D), c.accent, 0.30f),
        SceneMath.HORIZON + 0.10f to Color(0xFF0A0917),
        1f to Color(0xFF050509),
    )
    /** The bloom over the horizon: a circle's gradient, drawn stretched into a wide ellipse. */
    private val bloomR = h * 0.42f
    private val bloom = Brush.radialGradient(
        0f to c.accent.copy(alpha = 0.70f), 0.45f to c.accent.copy(alpha = 0.30f), 1f to Color.Transparent,
        center = Offset(w / 2f, hz), radius = bloomR,
    )
    private val bloomStretch = (w * 0.62f) / bloomR
    /** The horizon line: a hot thin core and its soft glow. */
    private val lineCore = Brush.horizontalGradient(
        0f to Color.Transparent, 0.18f to c.light.copy(alpha = 0.55f), 0.5f to Color.White, 0.82f to c.light.copy(alpha = 0.55f), 1f to Color.Transparent,
    )
    private val lineGlowR = h * 0.05f
    private val lineGlow = Brush.radialGradient(
        0f to c.light.copy(alpha = 0.55f), 0.5f to c.accent.copy(alpha = 0.22f), 1f to Color.Transparent,
        center = Offset(w / 2f, hz), radius = lineGlowR,
    )
    private val lineGlowStretch = (w * 0.55f) / lineGlowR
    /** The floor fades out at the very bottom, into the card's edge. */
    private val floorFade = Brush.verticalGradient(0.75f to Color.Transparent, 1f to Color(0xCC050509), startY = hz, endY = h)
    /** Under the car: the accent pooled on the floor. */
    private val under = Brush.radialGradient(0f to c.accent.copy(alpha = 0.55f), 1f to Color.Transparent, center = Offset(w / 2f, h * 0.93f), radius = w * 0.20f)
    private val asphalt = Brush.verticalGradient(0f to Color(0x0006060C), 0.25f to Color(0xD006060C), 1f to Color(0xEB06060C), startY = hz, endY = h)
    private val lane = androidx.compose.ui.graphics.Path()

    private val dots = Array(SceneMath.BUCKETS) { FloatArray(SceneMath.CAPACITY) }
    private val counts = IntArray(SceneMath.BUCKETS)
    private val dotPaints = Array(SceneMath.BUCKETS) { b ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeWidth = SceneMath.dotRadius(h, b) * 2f
            color = lerp(c.accent, c.light, b / 3f).copy(alpha = SceneMath.dotAlpha(b)).toArgb()
        }
    }
    private val seg = FloatArray(4)
    private val streakHues = arrayOf(c.accent, c.second, c.third, Color.White)

    /** The whole backdrop drawn once, for [static]. */
    private val still: ImageBitmap? = if (!static || w < 1f || h < 1f) null else ImageBitmap(w.toInt(), h.toInt()).also { img ->
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), size) {
            drawSky(1f)
            // lines for a floor: a few rows in perspective, brighter near
            for (k in 1..12) {
                val t = k / 12f
                val y = SceneMath.floorY(h, t)
                drawLine(c.accent.copy(alpha = 0.10f + 0.35f * t), Offset(0f, y), Offset(w, y), 1f + t * 1.5f)
            }
            drawHorizon()
            drawRect(floorFade, Offset(0f, hz), Size(w, h - hz))
            drawUnder(0.6f)
        }
    }

    private fun DrawScope.drawSky(breath: Float) {
        drawRect(sky)
        withTransform({ scale(bloomStretch, 1f, Offset(w / 2f, hz)) }) {
            drawCircle(bloom, bloomR, Offset(w / 2f, hz), alpha = breath)
        }
    }

    private fun DrawScope.drawHorizon() {
        withTransform({ scale(lineGlowStretch, 1f, Offset(w / 2f, hz)) }) { drawCircle(lineGlow, lineGlowR, Offset(w / 2f, hz)) }
        drawRect(lineCore, Offset(0f, hz - 1f), Size(w, 2f))
    }

    private fun DrawScope.drawUnder(a: Float) {
        withTransform({ scale(1f, 0.22f, Offset(w / 2f, h * 0.93f)) }) { drawCircle(under, w * 0.20f, Offset(w / 2f, h * 0.93f), alpha = a) }
    }

    fun draw(scope: DrawScope, f: SceneFrame) = with(scope) {
        still?.let { drawImage(it); return@with }
        drawSky(0.75f + 0.25f * f.glow)
        // the floor: dots, three draw calls and one, nothing made on the way
        SceneMath.dots(w, h, f.floor, dots, counts)
        drawIntoCanvas { cv ->
            val nc = cv.nativeCanvas
            for (b in 0 until SceneMath.BUCKETS) if (counts[b] > 0) nc.drawPoints(dots[b], 0, counts[b], dotPaints[b])
        }
        // the lane the car drives in, dark while moving
        if (f.moving > 0.01f) {
            lane.rewind()
            val steps = 12
            for (i in 0..steps) {
                val t = i / steps.toFloat()
                val x = w / 2f - SceneMath.laneHalf(w, h, t) * 0.92f
                if (i == 0) lane.moveTo(x, SceneMath.floorY(h, t)) else lane.lineTo(x, SceneMath.floorY(h, t))
            }
            for (i in steps downTo 0) {
                val t = i / steps.toFloat()
                lane.lineTo(w / 2f + SceneMath.laneHalf(w, h, t) * 0.92f, SceneMath.floorY(h, t))
            }
            lane.close()
            drawPath(lane, asphalt, alpha = f.moving)
            // its centre dashes, coming on with the floor
            for (k in 0..6) {
                val t0 = ((k + f.floor) / 6f)
                val t1 = ((k + f.floor + 0.4f) / 6f).coerceAtMost(1f)
                if (t0 >= 1f || t1 <= t0) continue
                drawLine(Color.White.copy(alpha = (0.15f + 0.45f * t1) * f.moving), Offset(w / 2f, SceneMath.floorY(h, t0)),
                    Offset(w / 2f, SceneMath.floorY(h, t1)), 1f + t1 * 4f)
            }
        }
        drawRect(floorFade, Offset(0f, hz), Size(w, h - hz))
        drawHorizon()
        // the streaks: from the vanishing point, each in three pieces of rising brightness
        val amount = SceneMath.streakAmount(f.speed, f.accel, f.nitro) * f.moving
        val n = SceneMath.streakCount(amount)
        if (n > 0) {
            val vx = w / 2f + f.turn * w * 0.09f * f.moving
            val pull = 1f + (f.accel.coerceAtLeast(0f) / 12f).coerceAtMost(1f)
            val unit = h / 300f
            for (i in 0 until n) {
                SceneMath.streak(i, f.road, amount, pull, w, vx, hz, seg)
                val ph = SceneMath.streakPhase(f.road, i)
                val up = seg[3] < hz
                val base = streakHues[SceneMath.streakHue(i)]
                // born faint at the vanishing point, the sky's ones dimmer than the floor's
                val a = amount * (if (up) 0.35f else 1f) * (ph / 0.12f).coerceAtMost(1f)
                val dx = (seg[2] - seg[0]) / 3f
                val dy = (seg[3] - seg[1]) / 3f
                val width = unit * (0.9f + 3.4f * ph * ph)
                // light adds up: where streaks cross the horizon's glow they burn brighter, as light does
                drawLine(base.copy(alpha = (0.22f * a).coerceAtMost(1f)), Offset(seg[0], seg[1]), Offset(seg[0] + dx, seg[1] + dy), width, blendMode = BlendMode.Plus)
                drawLine(base.copy(alpha = (0.6f * a).coerceAtMost(1f)), Offset(seg[0] + dx, seg[1] + dy), Offset(seg[0] + 2 * dx, seg[1] + 2 * dy), width, blendMode = BlendMode.Plus)
                drawLine(base.copy(alpha = a.coerceAtMost(1f)), Offset(seg[0] + 2 * dx, seg[1] + 2 * dy), Offset(seg[2], seg[3]), width, blendMode = BlendMode.Plus)
                // the head's halo
                drawLine(base.copy(alpha = (0.28f * a).coerceAtMost(1f)), Offset(seg[0] + 2 * dx, seg[1] + 2 * dy), Offset(seg[2], seg[3]), width * 3.2f, blendMode = BlendMode.Plus)
            }
        }
        drawUnder(0.55f + 0.45f * f.glow)
    }
}

/**
 * The car's part of the night scene: its frame graded for the night, an accent rim light along its top, the tail-lights
 * glowing and their reflection on the floor. One per car on the screen; the paints and the gradients are made once,
 * moved and scaled by a matrix each frame.
 */
internal class NightCar {
    private val grade = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { colorFilter = LightingColorFilter(0x6A6A80, 0x000004) }
    private val plateGrade = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { colorFilter = LightingColorFilter(0xB8B8C8, 0x000000) }
    private val rim = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var rimColour = 0
    private val lampCore = RadialGradient(0f, 0f, 1f, intArrayOf(0xFFFFD9D9.toInt(), 0xFFFF3B4A.toInt(), 0x00FF3B4A), floatArrayOf(0f, 0.38f, 1f), Shader.TileMode.CLAMP)
    private val lampHalo = RadialGradient(0f, 0f, 1f, intArrayOf(0x99FF2A3C.toInt(), 0x33FF2A3C, 0x00FF2A3C), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val m = Matrix()
    private val r = RectF()
    private val rect = FloatArray(4)

    /** The frame [f] into [dst], graded, its rim light in [accent] under it (not on a weak unit: [rimOn]). */
    fun drawCar(nc: android.graphics.Canvas, f: Bitmap, dst: RectF, accent: Color, rimOn: Boolean) {
        if (rimOn) {
            val col = accent.copy(alpha = 0.55f).toArgb()
            if (col != rimColour) { rimColour = col; rim.colorFilter = PorterDuffColorFilter(col, PorterDuff.Mode.SRC_IN) }
            val k = (dst.width() / 600f).coerceIn(1f, 3f)
            r.set(dst.left - k, dst.top - 1.5f * k, dst.right - k, dst.bottom - 1.5f * k); nc.drawBitmap(f, null, r, rim)
            r.set(dst.left + k, dst.top - 1.5f * k, dst.right + k, dst.bottom - 1.5f * k); nc.drawBitmap(f, null, r, rim)
        }
        nc.drawBitmap(f, null, dst, grade)
    }

    /** The plate's paint: a little dimmed, so it doesn't shine brighter than the lamps. */
    val plate: Paint get() = plateGrade

    private fun glowAt(nc: android.graphics.Canvas, cx: Float, cy: Float, rx: Float, ry: Float, shader: Shader, alpha: Float) {
        if (alpha <= 0.01f || rx < 0.5f || ry < 0.5f) return
        m.setScale(rx, ry)
        m.postTranslate(cx, cy)
        shader.setLocalMatrix(m)
        glow.shader = shader
        glow.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
        nc.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, glow)
    }

    /**
     * The lamps from meta.json ([tails]: left and right, [bar]: a light bar, all parts of the frame) on the frame drawn at
     * [ox], [oy], [dw]×[dh], at [level] (0.6 standing … 1 braking); their glow on the floor under the bumper at [floorY].
     */
    fun drawLights(nc: android.graphics.Canvas, tails: List<FloatArray>, bar: FloatArray?, ox: Float, oy: Float, dw: Float, dh: Float, level: Float, floorY: Float) {
        for (t in tails) {
            SceneMath.tailRect(t, ox, oy, dw, dh, rect)
            val cx = (rect[0] + rect[2]) / 2f
            val cy = (rect[1] + rect[3]) / 2f
            val rw = maxOf(rect[2] - rect[0], dw * 0.03f)
            val rh = maxOf(rect[3] - rect[1], dw * 0.02f)
            glowAt(nc, cx, cy, rw * 2.6f, rh * 2.0f, lampHalo, 0.75f * level)
            glowAt(nc, cx, cy, rw * 0.75f, rh * 0.6f, lampCore, level)
            // on the floor: a faint red smear under the lamp
            glowAt(nc, cx, floorY, rw * 1.6f, dh * 0.035f, lampHalo, 0.22f * level)
        }
        if (bar != null) {
            SceneMath.tailRect(bar, ox, oy, dw, dh, rect)
            val cx = (rect[0] + rect[2]) / 2f
            val cy = (rect[1] + rect[3]) / 2f
            val half = (rect[2] - rect[0]) / 2f
            glowAt(nc, cx, cy, half * 1.15f, maxOf(rect[3] - rect[1], dh * 0.02f) * 2.2f, lampHalo, 0.8f * level)
            glowAt(nc, cx, cy, half, maxOf((rect[3] - rect[1]) * 0.5f, 1.5f), lampCore, level)
        }
    }
}

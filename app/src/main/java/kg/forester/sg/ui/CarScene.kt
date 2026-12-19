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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kg.forester.sg.data.Road
import kg.forester.sg.data.SceneMath

/*
 * «Ночная сцена» (design spec F1): the car from behind on its lane under a glowing horizon, a floor of dots beside the
 * road, dashed markings and light trails coming towards the viewer while driving, the tail-lights lit and mirrored on
 * the asphalt. Our own drawing in the theme's colours (the idea is the Teyes launcher's; none of its pictures are used).
 * Everything that can be is made once per size, car and accent (brushes, the point arrays, the paints, the lane's path):
 * a frame draws 4 point batches, a path, some 60 lines for the road and at most 128 for the trails, a few ovals.
 */

/** What moves the scene, read on each frame. */
internal class SceneFrame {
    /** Metres driven, within [SceneMath.LOOP_M]: the dots, the dashes and the trails move on with it. */
    var metres = 0f
    /** 0 standing … 1 driving: the trails fade in. */
    var moving = 0f
    var speed = 0
    var accel = 0f
    var nitro = 0f
    /** −1..1, the far end of the road swings with a turn. */
    var turn = 0f
    /** Engine speed as 0..1: the bloom breathes with it. */
    var glow = 0f
}

/** The theme's colours for the scene: the accent, its second hue, and a third one beside them for the trails. */
internal class SceneColours(val accent: Color, val deep: Color, val second: Color) {
    val third: Color = run {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(second.toArgb(), hsv)
        hsv[0] = (hsv[0] + 40f) % 360f
        Color(android.graphics.Color.HSVToColor(hsv))
    }
    /** The accent lifted towards white: the dots, the horizon line's core, the road's edges. */
    val light: Color = lerp(accent, Color.White, 0.35f)

    override fun equals(other: Any?) = other is SceneColours && other.accent == accent && other.deep == deep && other.second == second
    override fun hashCode() = accent.hashCode() * 31 + second.hashCode()
}

/**
 * The backdrop of the night scene for one size, car ([road]) and set of colours: made in drawWithCache, drawn by
 * [draw] on every frame. On a weak head unit ([static]) all of it is one picture made here once: the road standing still.
 */
internal class NightBackdrop(size: Size, private val c: SceneColours, static: Boolean, density: Density, private val road: Road) {
    private val w = size.width
    private val h = size.height
    private val hz = h * SceneMath.HORIZON
    private val unit = h / 300f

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
    private val floorFade = Brush.verticalGradient(0.84f to Color.Transparent, 1f to Color(0x99050509), startY = hz, endY = h)

    /** The asphalt: the horizon's glow on it far away, a dark blue-grey near, a shade bluer than the floor beside it. */
    private val asphalt = Brush.verticalGradient(
        0f to lerp(Color(0xFF101028), c.accent, 0.35f).copy(alpha = 0.95f),
        0.12f to Color(0xF5121433),
        0.45f to Color(0xF70C0E20),
        1f to Color(0xFA080A15),
        startY = hz, endY = h,
    )
    private val lane = Path()
    /** A soft sheen down the middle of the lane, the sky in the asphalt. */
    private val sheenR = (h - hz).coerceAtLeast(1f)
    private val sheen = Brush.radialGradient(0f to c.light.copy(alpha = 0.15f), 1f to Color.Transparent, center = Offset(w / 2f, h), radius = sheenR)
    private val sheenStretch = (road.half(1f, SceneMath.EDGE_M) * 0.5f / sheenR).coerceAtLeast(0.01f)
    /** Under the car: the accent pooled on the road round its shadow. */
    private val underR = (road.half(road.contactS, SceneMath.TRACK_M / 2f) * 1.5f).coerceAtLeast(1f)
    private val under = Brush.radialGradient(0f to c.accent.copy(alpha = 0.50f), 1f to Color.Transparent, center = Offset(w / 2f, road.contactY), radius = underR)
    /** The markings: white, a touch of the accent in them. */
    private val mark = lerp(Color.White, c.light, 0.15f)

    private val dots = Array(SceneMath.BUCKETS) { FloatArray(SceneMath.CAPACITY) }
    private val counts = IntArray(SceneMath.BUCKETS)
    private val dotPaints = Array(SceneMath.BUCKETS) { b ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeWidth = SceneMath.dotRadius(h, b) * 2f
            color = lerp(c.accent, c.light, b / 3f).copy(alpha = SceneMath.dotAlpha(b)).toArgb()
        }
    }
    private val seg = FloatArray(3)
    private val trailHues = arrayOf(c.accent, c.second, c.third, Color.White)

    /** The whole backdrop drawn once, for [static]: the car standing, the road with it. */
    private val still: ImageBitmap? = if (!static || w < 1f || h < 1f) null else ImageBitmap(w.toInt(), h.toInt()).also { img ->
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), size) {
            paint(this, SceneFrame().apply { glow = 0.2f })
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
        withTransform({ scale(1f, 0.2f, Offset(w / 2f, road.contactY)) }) { drawCircle(under, underR, Offset(w / 2f, road.contactY), alpha = a) }
    }

    /** The lane from the bottom edge to the horizon, its far end at [vx]: the asphalt, the sheen, the markings, the edges. */
    private fun DrawScope.drawRoad(f: SceneFrame, vx: Float) {
        val n = 14
        lane.rewind()
        for (i in 0..n) {
            val s = 1f - i / n.toFloat()
            val x = road.x(s, -SceneMath.EDGE_M, vx)
            if (i == 0) lane.moveTo(x, road.y(s)) else lane.lineTo(x, road.y(s))
        }
        for (i in n downTo 0) {
            val s = 1f - i / n.toFloat()
            lane.lineTo(road.x(s, SceneMath.EDGE_M, vx), road.y(s))
        }
        lane.close()
        drawPath(lane, asphalt)
        withTransform({ scale(sheenStretch, 1f, Offset(w / 2f, h)) }) { drawCircle(sheen, sheenR, Offset(w / 2f, h)) }
        // the dashes: 2 m on, 4 m off, short far away and long near, coming on as the car drives
        var k = 0
        while (k < SceneMath.DASHES && SceneMath.dash(k, f.metres, seg)) {
            k++
            val sn = seg[0].coerceAtMost(1f)
            val sf = seg[1]
            if (sn <= sf) continue
            val a = 0.75f * ((sf - SceneMath.FAR_S) / 0.2f).coerceIn(0f, 1f)
            val width = unit * (0.8f + 2.4f * (sn + sf) * 0.5f)
            for (j in 0..1) {
                val m = if (j == 0) -SceneMath.MARK_M else SceneMath.MARK_M
                drawLine(mark.copy(alpha = a), Offset(road.x(sn, m, vx), road.y(sn)), Offset(road.x(sf, m, vx), road.y(sf)), width)
            }
        }
        // the edges: a thin hot line in its glow, brighter near, fading towards the horizon
        for (j in 0..1) {
            val m = if (j == 0) -SceneMath.EDGE_M else SceneMath.EDGE_M
            for (i in 0 until n) {
                val s0 = i / n.toFloat()
                val s1 = (i + 1) / n.toFloat()
                val sm = (s0 + s1) * 0.5f
                val a = 0.2f + 0.8f * sm
                val p0 = Offset(road.x(s0, m, vx), road.y(s0))
                val p1 = Offset(road.x(s1, m, vx), road.y(s1))
                drawLine(c.accent.copy(alpha = 0.30f * a), p0, p1, unit * (2f + 7f * sm), blendMode = BlendMode.Plus)
                drawLine(c.light.copy(alpha = 0.95f * a), p0, p1, unit * (0.6f + 1.6f * sm), blendMode = BlendMode.Plus)
            }
        }
    }

    /** The light trails lying on the road, from far away to past the bottom edge, longer and more with speed. */
    private fun DrawScope.drawTrails(f: SceneFrame, vx: Float) {
        val amount = SceneMath.trailAmount(f.speed, f.accel, f.nitro) * f.moving
        val n = SceneMath.trailCount(amount)
        for (i in 0 until n) {
            SceneMath.trail(i, f.metres, amount, seg)
            val m = SceneMath.trailX[i]
            // one far out to the side leaves the widget high up: it ends there
            val sh = seg[0].coerceAtMost((w * 0.6f / (kotlin.math.abs(m) * road.mPx)).coerceAtMost(1.05f))
            val st = seg[1]
            if (sh <= st) continue
            val base = trailHues[SceneMath.trailHue(i)]
            // born faint far away
            val a = amount * seg[2]
            val d = (sh - st) / 3f
            for (p in 0..2) {
                val s0 = st + d * p
                val s1 = s0 + d
                val alpha = a * when (p) { 0 -> 0.18f; 1 -> 0.45f; else -> 0.8f }
                drawLine(base.copy(alpha = alpha.coerceAtMost(1f)), Offset(road.x(s0, m, vx), road.y(s0)), Offset(road.x(s1, m, vx), road.y(s1)),
                    unit * (0.6f + 3f * s1), blendMode = BlendMode.Plus)
            }
            // the head's halo
            val s0 = st + d * 2f
            drawLine(base.copy(alpha = (0.22f * a).coerceAtMost(1f)), Offset(road.x(s0, m, vx), road.y(s0)), Offset(road.x(sh, m, vx), road.y(sh)),
                unit * (0.6f + 3f * sh) * 3.2f, blendMode = BlendMode.Plus)
        }
    }

    private fun paint(scope: DrawScope, f: SceneFrame) = with(scope) {
        drawSky(0.75f + 0.25f * f.glow)
        // the road bends with a turn ahead: none under the car, its far end swung most (by the height: a wide band
        // swung by its width hid one side's trails behind the car)
        val vx = w / 2f + f.turn * h * 0.30f * f.moving
        // the floor: dots beside the road, four draw calls, nothing made on the way
        SceneMath.dots(w, h, SceneMath.rowPhase(f.metres), road, vx, dots, counts)
        drawIntoCanvas { cv ->
            val nc = cv.nativeCanvas
            for (b in 0 until SceneMath.BUCKETS) if (counts[b] > 0) nc.drawPoints(dots[b], 0, counts[b], dotPaints[b])
        }
        if (road.ok) drawRoad(f, vx)
        drawRect(floorFade, Offset(0f, hz), Size(w, h - hz))
        drawHorizon()
        if (road.ok && f.moving > 0.01f) drawTrails(f, vx)
        if (road.ok) drawUnder(0.55f + 0.45f * f.glow)
    }

    fun draw(scope: DrawScope, f: SceneFrame) {
        val img = still
        if (img != null) scope.drawImage(img) else paint(scope, f)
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
    private val shadowShader = RadialGradient(0f, 0f, 1f, intArrayOf(0xE6000000.toInt(), 0x8C000000.toInt(), 0x00000000), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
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

    private fun glowAt(nc: android.graphics.Canvas, cx: Float, cy: Float, rx: Float, ry: Float, shader: Shader, alpha: Float, paint: Paint = glow) {
        if (alpha <= 0.01f || rx < 0.5f || ry < 0.5f) return
        m.setScale(rx, ry)
        m.postTranslate(cx, cy)
        shader.setLocalMatrix(m)
        paint.shader = shader
        paint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
        nc.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, paint)
    }

    /**
     * The car's shadow on the road, drawn before the car: a soft dark ellipse under it from [left] to [right] (where it
     * meets the road, row [groundY]) and a darker one at each corner, under the tyres. [dh]: the frame's drawn height.
     */
    fun drawShadow(nc: android.graphics.Canvas, left: Float, right: Float, groundY: Float, dh: Float) {
        val wide = right - left
        if (wide < 1f) return
        glowAt(nc, (left + right) / 2f, groundY - dh * 0.012f, wide * 0.60f, dh * 0.05f, shadowShader, 1f, shade)
        glowAt(nc, left + wide * 0.10f, groundY - dh * 0.004f, wide * 0.14f, dh * 0.022f, shadowShader, 1f, shade)
        glowAt(nc, right - wide * 0.10f, groundY - dh * 0.004f, wide * 0.14f, dh * 0.022f, shadowShader, 1f, shade)
    }

    /**
     * The lamps from meta.json ([tails]: left and right, [bar]: a light bar, all parts of the frame) on the frame drawn at
     * [ox], [oy], [dw]×[dh], at [level] (0.6 standing … 1 braking); their light on the road in front of the car, from the
     * row it stands on ([groundY]) to the widget's [bottom], stretched towards the viewer as on wet asphalt.
     */
    fun drawLights(nc: android.graphics.Canvas, tails: List<FloatArray>, bar: FloatArray?, ox: Float, oy: Float, dw: Float, dh: Float, level: Float, groundY: Float, bottom: Float) {
        val run = bottom - groundY
        for (t in tails) {
            SceneMath.tailRect(t, ox, oy, dw, dh, rect)
            val cx = (rect[0] + rect[2]) / 2f
            val cy = (rect[1] + rect[3]) / 2f
            val rw = maxOf(rect[2] - rect[0], dw * 0.03f)
            val rh = maxOf(rect[3] - rect[1], dw * 0.02f)
            glowAt(nc, cx, cy, rw * 2.6f, rh * 2.0f, lampHalo, 0.75f * level)
            glowAt(nc, cx, cy, rw * 0.75f, rh * 0.6f, lampCore, level)
            if (run > 1f) {
                glowAt(nc, cx, groundY + run * 0.42f, rw * 0.9f, run * 0.62f, lampHalo, 0.7f * level)
                glowAt(nc, cx, groundY + run * 0.30f, rw * 0.35f, run * 0.45f, lampCore, 0.45f * level * level)
            }
        }
        if (bar != null) {
            SceneMath.tailRect(bar, ox, oy, dw, dh, rect)
            val cx = (rect[0] + rect[2]) / 2f
            val cy = (rect[1] + rect[3]) / 2f
            val half = (rect[2] - rect[0]) / 2f
            glowAt(nc, cx, cy, half * 1.15f, maxOf(rect[3] - rect[1], dh * 0.02f) * 2.2f, lampHalo, 0.8f * level)
            glowAt(nc, cx, cy, half, maxOf((rect[3] - rect[1]) * 0.5f, 1.5f), lampCore, level)
            if (run > 1f) glowAt(nc, cx, groundY + run * 0.42f, half * 0.9f, run * 0.5f, lampHalo, 0.35f * level)
        }
    }
}

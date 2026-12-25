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
 * [draw] on every frame. On a weak head unit ([plain]) what stands is one picture made here once, and over it only the
 * lane lines, the posts and the dots come on, in their plainest form (see [drawPlain]).
 */
internal class NightBackdrop(size: Size, private val c: SceneColours, plain: Boolean, density: Density, private val road: Road, motorway: Boolean = false) {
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
    /** The dots at speed: each drawn out towards the horizon. */
    private val dashes = Array(SceneMath.BUCKETS) { FloatArray(SceneMath.CAPACITY * 2) }
    private val seg = FloatArray(3)
    private val trailLights = (if (motorway) listOf(Color(0xFFFFF0D2), Color(0xFFFF2A32)) else listOf(c.accent, c.second, c.third, Color.White)).map { Light(it) }
    /** The posts' light: street lamps on the motorway, neon beside the lane. */
    private val post = Light(if (motorway) Color(0xFFFFC98A) else c.accent)
    private val reflector = Light(Color(0xFFCFE3FF))
    private val rail = Path()
    private val railFill = Brush.verticalGradient(0f to Color(0xFF5E93DC), 0.35f to Color(0xFF1C3C70), 1f to Color(0xFF0D1F40), startY = hz, endY = h)

    /**
     * «Ночная трасса»: the empty motorway without its lines, drawn once, wider than the widget by [pan] on each side: in a
     * turn it moves with the road's far end.
     */
    private val pan = h * TURN
    private val picture: ImageBitmap? = if (!motorway || w < 1f || h < 1f) null else ImageBitmap((w + 2 * pan).toInt(), h.toInt()).also { img ->
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(w + 2 * pan, h)) { nightRoad(SceneMath.HORIZON, lines = false) }
    }

    /** What stands still, drawn once for [plain]: all but the lane lines, the posts and the dots. */
    private val still: ImageBitmap? = if (!plain || w < 1f || h < 1f) null else ImageBitmap(w.toInt(), h.toInt()).also { img ->
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), size) {
            paint(this, SceneFrame().apply { glow = 0.2f }, standing = true)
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
    private fun DrawScope.drawRoad(f: SceneFrame, vx: Float, dashed: Boolean) {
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
        if (dashed) drawDashes(f.metres, vx)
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

    /**
     * The lights streaming past, longer and more with speed, each with its reflection on the floor. Beside the lane they
     * are the theme's, at different heights; on the motorway pairs of lamps: white ones coming on the left, red ones on
     * the right.
     */
    private fun DrawScope.drawTrails(f: SceneFrame, vx: Float) {
        val amount = SceneMath.trailAmount(f.speed, f.accel, f.nitro) * f.moving
        val n = SceneMath.trailCount(amount)
        val traffic = picture != null
        drawIntoCanvas { cv ->
            val nc = cv.nativeCanvas
            for (i in 0 until n) {
                // on the motorway none on the car's own lane, and half as many: each is two lamps
                if (traffic && (i < 4 || i / 2 % 2 == 1)) continue
                SceneMath.trail(i, f.metres, amount, seg)
                val m = SceneMath.trailX[i].let { if (traffic) it + (if (it > 0f) 1.6f else -1.6f) else it }
                // one far out to the side leaves the widget high up: it ends a little past its edge
                val sh = seg[0].coerceAtMost((w * 0.75f / (kotlin.math.abs(m) * road.mPx)).coerceAtMost(1.3f))
                val st = seg[1]
                if (sh <= st) continue
                val light = trailLights[if (traffic) (if (m > 0f) 1 else 0) else SceneMath.trailHue(i)]
                val up = if (traffic) 0.65f else HEIGHTS[i % HEIGHTS.size]
                val a = (0.35f + 0.65f * amount) * seg[2]
                for (lamp in 0 until if (traffic) 2 else 1) {
                    val x = if (!traffic) m else if (lamp == 0) m - 0.6f else m + 0.6f
                    light.streak(nc, road.x(st, x, vx), above(st, up), wideAt(st), road.x(sh, x, vx), above(sh, up), wideAt(sh), a)
                }
                if (up > 0f) light.streak(nc, road.x(st, m, vx), above(st, -up), wideAt(st) * 2f, road.x(sh, m, vx), above(sh, -up), wideAt(sh) * 2.4f, a * 0.22f)
            }
        }
    }

    /** The row of something [m] metres over the ground at depth [s]; under it (negative) its mirror image. */
    private fun above(s: Float, m: Float) = road.y(s) - m * road.mPx * s
    private fun wideAt(s: Float) = unit * 1.6f + 0.20f * road.mPx * s

    /** Neon posts along the lane, passing by: a bar of light, its pool on the floor and its mirror image. */
    private fun DrawScope.drawNeon(metres: Float, vx: Float, wet: Boolean = true) = drawIntoCanvas { cv ->
        val nc = cv.nativeCanvas
        for (k in POSTS downTo 0) {
            val s = SceneMath.standing(k, SceneMath.POST_M, metres)
            val a = ((s - 0.05f) / 0.10f).coerceIn(0f, 1f)
            if (a <= 0f) continue
            for (side in -1..1 step 2) {
                val x = road.x(s, side * NEON_M, vx)
                val y = road.y(s)
                val wide = wideAt(s)
                if (x < -w * 0.1f || x > w * 1.1f) continue
                if (wet) post.spot(nc, x, y, 1.5f * road.mPx * s, 0.30f * road.mPx * s, 0.7f * a)
                post.streak(nc, x, y, wide, x, above(s, 1.7f), wide, a)
                post.streak(nc, x, above(s, 1.7f), wide, x, y, wide, a)
                if (wet) post.streak(nc, x, above(s, -1.3f), wide * 1.6f, x, y, wide * 1.3f, 0.35f * a)
            }
        }
    }

    /** The crash barriers beside the motorway and their reflectors. */
    private fun DrawScope.drawRails(metres: Float, vx: Float, reflectors: Boolean) {
        val n = 8
        for (side in -1..1 step 2) {
            rail.rewind()
            for (i in 0..n) { val s = i / n.toFloat(); val x = road.x(s, side * RAIL_M, vx); if (i == 0) rail.moveTo(x, above(s, 0.8f)) else rail.lineTo(x, above(s, 0.8f)) }
            for (i in n downTo 0) { val s = i / n.toFloat(); rail.lineTo(road.x(s, side * RAIL_M, vx), above(s, 0.45f)) }
            rail.close()
            drawPath(rail, railFill)
        }
        if (reflectors) drawIntoCanvas { cv ->
            val nc = cv.nativeCanvas
            for (k in POSTS * 2 downTo 0) {
                val s = SceneMath.standing(k, SceneMath.REFLECTOR_M, metres)
                val a = ((s - 0.05f) / 0.10f).coerceIn(0f, 1f)
                for (side in -1..1 step 2) {
                    val x = road.x(s, side * RAIL_M, vx)
                    if (a <= 0f || x < -20f || x > w + 20f) continue
                    val r = unit * 2f + 0.28f * road.mPx * s
                    reflector.spot(nc, x, above(s, 0.62f), r, r * 0.8f, a)
                    reflector.spot(nc, x, above(s, -0.8f), r * 0.8f, r * 2.4f, 0.25f * a)
                }
            }
        }
    }

    /** Street lamps: the pole, its arm over the road, the light, and what of it lies on the wet asphalt. */
    private fun DrawScope.drawLampPosts(metres: Float, vx: Float, wet: Boolean = true) = drawIntoCanvas { cv ->
        val nc = cv.nativeCanvas
        for (k in POSTS downTo 0) {
            val s = SceneMath.standing(k, SceneMath.POST_M, metres)
            val a = ((s - 0.045f) / 0.06f).coerceIn(0f, 1f)
            if (a <= 0f) continue
            val m = road.mPx * s
            for (side in -1..1 step 2) {
                val x = road.x(s, side * POLE_M, vx)
                val lx = road.x(s, side * (POLE_M - 2f), vx)
                if (lx < -w * 0.15f || lx > w * 1.15f) continue
                val y = road.y(s)
                if (wet) {
                    post.spot(nc, lx, y, 3.4f * m, 0.75f * m, 0.55f * a)
                    post.spot(nc, lx, y + 0.5f * m, 0.5f * m, 1.5f * m, 0.35f * a)
                }
                val top = above(s, 5f)
                val thick = (0.13f * m).coerceAtLeast(1f)
                drawLine(POLE.copy(alpha = a), Offset(x, y), Offset(x, top), thick)
                if (top > -m) {
                    drawLine(POLE.copy(alpha = a), Offset(x, top), Offset(lx, top - 0.2f * m), thick * 0.8f)
                    post.spot(nc, lx, top - 0.1f * m, unit * 5f + 1.3f * m, unit * 5f + 1.1f * m, a)
                }
            }
        }
    }

    /** The lane's dashes: 2 m on, 4 m off, short far away and long near, coming on as the car drives. */
    private fun DrawScope.drawDashes(metres: Float, vx: Float) {
        var k = 0
        while (k < SceneMath.DASHES && SceneMath.dash(k, metres, seg)) {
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
    }

    /** The motorway's dashes on both sides of the car's lane. */
    private fun DrawScope.drawLanes(metres: Float, vx: Float) {
        var k = 0
        // twice the marking of the narrow lane: 4 m on, 8 m off
        while (k < SceneMath.DASHES && SceneMath.dash(k, metres / 2f, seg)) {
            k++
            val sn = seg[0].coerceAtMost(1f)
            val sf = seg[1]
            if (sn <= sf) continue
            val a = 0.9f * ((sf - SceneMath.FAR_S) / 0.15f).coerceIn(0f, 1f)
            for (j in 0..1) {
                val m = if (j == 0) -SceneMath.LANE_M else SceneMath.LANE_M
                drawLine(mark.copy(alpha = a), Offset(road.x(sn, m, vx), road.y(sn)), Offset(road.x(sf, m, vx), road.y(sf)), unit * (0.7f + 3.4f * (sn + sf) * 0.5f))
            }
        }
    }

    /** Its unbroken edges, two lanes further out. */
    private fun DrawScope.drawShoulders(vx: Float) {
        val n = 14
        for (j in 0..1) {
            val m = if (j == 0) -SceneMath.SHOULDER_M else SceneMath.SHOULDER_M
            for (i in 0 until n) {
                val s0 = i / n.toFloat()
                val s1 = (i + 1) / n.toFloat()
                val sm = (s0 + s1) * 0.5f
                drawLine(c.light.copy(alpha = 0.55f - 0.2f * sm), Offset(road.x(s0, m, vx), road.y(s0)), Offset(road.x(s1, m, vx), road.y(s1)), unit * (0.6f + 3.4f * sm))
            }
        }
    }

    /** [standing]: without what moves on as the car drives. */
    private fun paintMotorway(scope: DrawScope, img: ImageBitmap, f: SceneFrame, standing: Boolean) = with(scope) {
        val vx = w / 2f + f.turn * pan * f.moving
        drawImage(img, Offset(vx - w / 2f - pan, 0f))
        if (!road.ok) return@with
        val m = f.metres * SceneMath.ROAD_PACE
        if (!standing) drawLanes(m, vx)
        drawShoulders(vx)
        drawRails(m, vx, reflectors = !standing)
        if (!standing) drawLampPosts(m, vx)
        if (f.moving > 0.01f) drawTrails(f, vx)
        drawUnder(0.35f + 0.35f * f.glow)
    }

    /** [standing]: without what moves on as the car drives. */
    private fun paint(scope: DrawScope, f: SceneFrame, standing: Boolean = false) = if (picture != null) paintMotorway(scope, picture, f, standing) else with(scope) {
        drawSky(0.75f + 0.25f * f.glow)
        // the road bends with a turn ahead: none under the car, its far end swung most (by the height: a wide band
        // swung by its width hid one side's trails behind the car)
        val vx = w / 2f + f.turn * pan * f.moving
        // the floor: dots beside the road, four draw calls, nothing made on the way
        if (!standing) SceneMath.dots(w, h, SceneMath.rowPhase(f.metres), road, vx, dots, counts)
        if (!standing) drawIntoCanvas { cv ->
            val nc = cv.nativeCanvas
            val pull = SceneMath.trailAmount(f.speed, f.accel, f.nitro) * f.moving * 0.055f
            for (b in 0 until SceneMath.BUCKETS) if (counts[b] > 0) {
                if (pull < 0.004f) { nc.drawPoints(dots[b], 0, counts[b], dotPaints[b]); continue }
                val from = dots[b]
                val to = dashes[b]
                var i = 0
                while (i < counts[b]) {
                    val x = from[i]
                    val y = from[i + 1]
                    to[i * 2] = x; to[i * 2 + 1] = y
                    to[i * 2 + 2] = x + (vx - x) * pull; to[i * 2 + 3] = y + (hz - y) * pull
                    i += 2
                }
                nc.drawLines(to, 0, counts[b] * 2, dotPaints[b])
            }
        }
        if (road.ok) drawRoad(f, vx, dashed = !standing)
        if (!standing) drawRect(floorFade, Offset(0f, hz), Size(w, h - hz))
        drawHorizon()
        if (road.ok && !standing) drawNeon(f.metres, vx)
        if (road.ok && f.moving > 0.01f) drawTrails(f, vx)
        if (road.ok) drawUnder(0.55f + 0.45f * f.glow)
    }

    /**
     * A weak unit's frame: the picture and what comes on over it, few draw calls and no wide glows on the wet road. Only
     * the metres driven are read, so a parked car redraws nothing.
     */
    private fun drawPlain(scope: DrawScope, img: ImageBitmap, metres: Float) = with(scope) {
        drawImage(img)
        val vx = w / 2f
        if (picture != null) {
            if (!road.ok) return@with
            val m = metres * SceneMath.ROAD_PACE
            drawLanes(m, vx)
            drawLampPosts(m, vx, wet = false)
            return@with
        }
        SceneMath.dots(w, h, SceneMath.rowPhase(metres), road, vx, dots, counts)
        drawIntoCanvas { cv ->
            for (b in 0 until SceneMath.BUCKETS) if (counts[b] > 0) cv.nativeCanvas.drawPoints(dots[b], 0, counts[b], dotPaints[b])
        }
        if (road.ok) drawDashes(metres, vx)
        drawRect(floorFade, Offset(0f, hz), Size(w, h - hz))
        if (road.ok) drawNeon(metres, vx, wet = false)
    }

    fun draw(scope: DrawScope, f: SceneFrame) {
        val img = still
        if (img != null) drawPlain(scope, img, f.metres) else paint(scope, f)
    }

    companion object {
        /** The most posts seen on each side. */
        private const val POSTS = 10
        /** Metres to the side: the neon posts, the barrier, the lamp poles. */
        private const val NEON_M = 3.2f
        private const val RAIL_M = 6.3f
        private const val POLE_M = 7f
        private val POLE = Color(0xFF243B63)
        /** How high the lights beside the lane fly, in metres: on the floor, at the lamps' height, over the horizon. */
        private val HEIGHTS = floatArrayOf(0f, 0.5f, 0.15f, 0.9f, 2.0f)
        /** How far the road's far end swings in the hardest turn, in heights. */
        private const val TURN = 0.30f
        /** «Ночная трасса» has its own colours, those of its picture, whatever the theme. */
        val MOTORWAY = SceneColours(Color(0xFF6FA8F0), Color(0xFF12305F), Color(0xFF9CC7FF))
    }
}

/** A light in one colour, made once: a streak (faint tail to white-hot head, soft across) and a round glow. */
internal class Light(colour: Color) {
    private val streak: Bitmap
    private val spot: Bitmap
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val m = Matrix()
    private val src = floatArrayOf(0f, 0f, LEN.toFloat(), 0f, LEN.toFloat(), WIDE.toFloat(), 0f, WIDE.toFloat())
    private val dst = FloatArray(8)
    private val r = RectF()

    init {
        fun px(hot: Float, a: Float) = lerp(colour, Color.White, hot.coerceIn(0f, 1f)).copy(alpha = a.coerceIn(0f, 1f)).toArgb()
        val line = IntArray(LEN * WIDE) { i ->
            val t = (i % LEN + 0.5f) / LEN
            val d = kotlin.math.abs((i / LEN + 0.5f) / WIDE - 0.5f) * 2f
            val core = kotlin.math.exp(-d * d * 45f)
            val halo = (1f - d) * (1f - d) * 0.30f
            // brighter towards the head, which ends round and not cut off
            val along = Math.pow(t.toDouble(), 1.7).toFloat() * ((1f - t) / 0.05f).coerceAtMost(1f)
            px(core * t * (if (colour.green < 0.5f) 0.35f else 0.8f), (core + halo) * along)
        }
        streak = Bitmap.createBitmap(line, LEN, WIDE, Bitmap.Config.ARGB_8888)
        val dot = IntArray(SPOT * SPOT) { i ->
            val x = (i % SPOT + 0.5f) / SPOT * 2f - 1f
            val y = (i / SPOT + 0.5f) / SPOT * 2f - 1f
            val d = kotlin.math.sqrt(x * x + y * y).coerceAtMost(1f)
            val core = kotlin.math.exp(-d * d * 40f)
            px(core * 0.9f, core + (1f - d) * (1f - d) * 0.45f)
        }
        spot = Bitmap.createBitmap(dot, SPOT, SPOT, Bitmap.Config.ARGB_8888)
    }

    /** From the tail at [x0], [y0] ([w0] wide each side) to the head at [x1], [y1] ([w1]). */
    fun streak(nc: android.graphics.Canvas, x0: Float, y0: Float, w0: Float, x1: Float, y1: Float, w1: Float, alpha: Float) {
        val dx = x1 - x0
        val dy = y1 - y0
        val len = kotlin.math.sqrt(dx * dx + dy * dy)
        if (alpha < 0.01f || len < 2f) return
        val nx = -dy / len
        val ny = dx / len
        dst[0] = x0 + nx * w0; dst[1] = y0 + ny * w0; dst[2] = x1 + nx * w1; dst[3] = y1 + ny * w1
        dst[4] = x1 - nx * w1; dst[5] = y1 - ny * w1; dst[6] = x0 - nx * w0; dst[7] = y0 - ny * w0
        if (!m.setPolyToPoly(src, 0, dst, 0, 4)) return
        paint.alpha = (alpha.coerceAtMost(1f) * 255).toInt()
        nc.drawBitmap(streak, m, paint)
    }

    fun spot(nc: android.graphics.Canvas, cx: Float, cy: Float, rx: Float, ry: Float, alpha: Float) {
        if (alpha < 0.01f || rx < 0.5f || ry < 0.5f) return
        r.set(cx - rx, cy - ry, cx + rx, cy + ry)
        paint.alpha = (alpha.coerceAtMost(1f) * 255).toInt()
        nc.drawBitmap(spot, null, r, paint)
    }

    private companion object {
        const val LEN = 128
        const val WIDE = 32
        const val SPOT = 64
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

    /** The frame [f] into [dst], graded, its rim light in [accent] under it (not on a weak unit: [rimOn]),
     *  brighter as a post's light goes over it ([passing] 0..1). */
    fun drawCar(nc: android.graphics.Canvas, f: Bitmap, dst: RectF, accent: Color, rimOn: Boolean, passing: Float = 0f) {
        if (rimOn) {
            val col = accent.toArgb()
            rim.alpha = (255 * (0.5f + 0.5f * passing)).toInt()
            if (col != rimColour) { rimColour = col; rim.colorFilter = PorterDuffColorFilter(col, PorterDuff.Mode.SRC_IN) }
            val k = (dst.width() / 600f).coerceIn(1f, 3f)
            r.set(dst.left - k, dst.top - 1.5f * k, dst.right - k, dst.bottom - 1.5f * k); nc.drawBitmap(f, null, r, rim)
            r.set(dst.left + k, dst.top - 1.5f * k, dst.right + k, dst.bottom - 1.5f * k); nc.drawBitmap(f, null, r, rim)
        }
        nc.drawBitmap(f, null, dst, grade)
    }

    private val mist = RadialGradient(0f, 0f, 1f, intArrayOf(0x80C4D6F2.toInt(), 0x33A9C2EA, 0x00A9C2EA), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)

    /** The spray off a wet road behind both rear wheels, [level] 0..1; it moves on with [metres]. */
    fun drawSpray(nc: android.graphics.Canvas, left: Float, right: Float, groundY: Float, dh: Float, metres: Float, level: Float) {
        val wide = right - left
        if (level < 0.02f || wide < 1f) return
        for (side in 0..1) for (k in 0..2) {
            val p = (metres * 0.25f + k / 3f + side * 0.17f) % 1f
            val x = if (side == 0) left + wide * (0.10f - 0.10f * p) else right - wide * (0.10f - 0.10f * p)
            glowAt(nc, x, groundY - dh * 0.015f + dh * 0.07f * p, wide * (0.09f + 0.17f * p), dh * (0.03f + 0.06f * p), mist, 0.55f * level * (1f - p) * (p * 5f).coerceAtMost(1f), shade)
        }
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

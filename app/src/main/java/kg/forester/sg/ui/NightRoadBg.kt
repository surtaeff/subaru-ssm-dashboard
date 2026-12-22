package kg.forester.sg.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

/**
 * «Ночная трасса»: an empty wet motorway running to the last light over the mountains, a town on both sides. Drawn from
 * shapes and a fixed seed, after the owner's mockup, once per screen size (Wallpapers.render). Behind the 3D car
 * (NightBackdrop) it has its [horizon] where that scene has it, and no [lines] and rails: those run there with the speed.
 */
internal fun DrawScope.nightRoad(horizon: Float = 0.42f, lines: Boolean = true) {
    val w = size.width
    val h = size.height
    val u = h / 100f
    val hy = h * horizon
    val vx = w / 2f
    drawRect(Brush.verticalGradient(listOf(Color(0xFF01040C), Color(0xFF041029), Color(0xFF0B2A5E)), 0f, hy), size = Size(w, hy))
    // the light on the horizon: a wide flat glow and a small bright one
    fun glow(cx: Float, cy: Float, rx: Float, ry: Float, inner: Color, mid: Color, outer: Color? = null) = scale(1f, ry / rx, Offset(cx, cy)) {
        drawCircle(Brush.radialGradient(listOfNotNull(inner, mid, outer), Offset(cx, cy), rx), rx, Offset(cx, cy))
    }
    glow(vx, hy, w * 0.42f, h * 0.30f, Color(0x994A93F0), Color(0x332563C8), Color.Transparent)
    // clouds: long soft streaks
    val rnd = Random(11)
    repeat(26) {
        val x = rnd.nextFloat() * w
        val y = hy * (0.12f + rnd.nextFloat() * 0.62f)
        val rx = w * (0.08f + rnd.nextFloat() * 0.16f)
        val dark = rnd.nextFloat() < 0.6f
        glow(x, y, rx, u * (1.4f + rnd.nextFloat() * 2.6f), if (dark) Color(0x6601030A) else Color(0x223B72C4), Color.Transparent)
    }
    glow(vx, hy, w * 0.10f, h * 0.05f, Color(0xDDBFDDFF), Color(0x5568A8FF), Color.Transparent)
    ridge(hy, 0.17f, 0.10f, Color(0xFF0A1D42), 1.7f)
    ridge(hy, 0.24f, 0.20f, Color(0xFF040B1C), 0.4f)
    town(hy, u, rnd)
    // the ground beside the road, the road, its wet shine
    drawRect(Color(0xFF02050D), Offset(0f, hy), Size(w, h - hy))
    fun road(x0: Float, x1: Float, col: Brush) = drawPath(Path().apply { moveTo(vx, hy); lineTo(x1, h); lineTo(x0, h); close() }, col)
    val asphalt = Brush.verticalGradient(0f to Color(0xFF2A5CA8), 0.10f to Color(0xFF12305F), 0.35f to Color(0xFF081730), 1f to Color(0xFF02060F), startY = hy, endY = h)
    road(-w * 0.95f, w * 1.95f, asphalt)
    glow(vx, hy + h * 0.06f, w * 0.07f, h * 0.38f, Color(0x669CC8FF), Color(0x223F7FD8), Color.Transparent)
    if (lines) for (side in listOf(-1f, 1f)) {
        // the rail: a band from the horizon to the screen's edge, its reflectors and their light on the wet road
        val far = w * 0.5f
        fun railY(t: Float) = hy + h * 0.035f * t + h * 0.035f * t * t
        val rail = Path().apply {
            moveTo(vx, hy); lineTo(vx + side * far, railY(1f)); lineTo(vx + side * far, railY(1f) + u * 5.5f); close()
        }
        drawPath(rail, Brush.horizontalGradient(listOf(Color(0xFF6FA8F0), Color(0xFF16325F), Color(0xFF0A1A36)), vx, vx + side * far + 0.01f))
        for (k in 1..7) {
            val t = k * k / 49f * 0.92f
            val x = vx + side * far * t
            val y = railY(t) + u * (0.4f + 3.6f * t)
            val s = u * (0.35f + 1.5f * t)
            glow(x, y, s * 5f, s * 3f, Color(0x88A9D2FF), Color.Transparent)
            drawRect(Color(0xFFEAF4FF), Offset(x - s * 1.2f, y - s * 0.35f), Size(s * 2.4f, s * 0.7f))
            glow(x, y + h * (0.05f + 0.20f * t), s * 2.2f, h * (0.05f + 0.20f * t), Color(0x55A9D2FF), Color(0x1A5A94E8), Color.Transparent)
        }
        // the edge line, unbroken, and the lane's dashes, by the perspective of equal lengths
        val edge = Path().apply { moveTo(vx, hy); lineTo(vx + side * w * 1.02f, h); lineTo(vx + side * w * 1.05f, h); close() }
        drawPath(edge, Brush.verticalGradient(listOf(Color(0xAACFE3FF), Color(0x556F9BDC)), hy, h))
        for (k in 0 until 16) {
            val z0 = 1f + k * 1.15f
            val y0 = hy + (h - hy) / z0
            val y1 = hy + (h - hy) / (z0 + 0.5f)
            fun x(y: Float, off: Float) = vx + side * (w * 0.33f + off) * ((y - hy) / (h - hy))
            val dash = Path().apply { moveTo(x(y0, 0f), y0); lineTo(x(y0, w * 0.028f), y0); lineTo(x(y1, w * 0.028f), y1); lineTo(x(y1, 0f), y1); close() }
            drawPath(dash, lerp(Color(0xCC8DB6F5), Color(0xFFDCEBFF), (k / 8f).coerceAtMost(1f)))
        }
    }
    drawRect(Brush.radialGradient(0f to Color.Transparent, 0.55f to Color.Transparent, 1f to Color(0xB3000000), center = Offset(vx, h * 0.5f), radius = maxOf(w, h) * 0.7f))
}

/** A line of mountains, lowest at the road: [high] and [low] of the height at the edges and in the middle's shoulders. */
private fun DrawScope.ridge(hy: Float, high: Float, low: Float, col: Color, phase: Float) {
    val w = size.width
    val path = Path().apply {
        moveTo(0f, hy)
        val n = 120
        for (i in 0..n) {
            val t = i / n.toFloat()
            val away = kotlin.math.abs(t - 0.5f) * 2f
            val bumps = 0.62f + 0.24f * sin(t * 2f * PI.toFloat() * 2.3f + phase) + 0.10f * sin(t * 2f * PI.toFloat() * 7.1f + phase * 3f) + 0.035f * sin(t * 2f * PI.toFloat() * 23f)
            val k = (away * 1.15f).coerceAtMost(1f)
            lineTo(w * t, hy - size.height * (low * k + (high - low) * k * k) * bumps * 0.9f)
        }
        lineTo(w, hy)
        close()
    }
    drawPath(path, col)
}

/** The town's lights along the foot of the mountains: warm dots low, a few towers with lit windows. */
private fun DrawScope.town(hy: Float, u: Float, rnd: Random) {
    val w = size.width
    repeat(230) {
        val left = rnd.nextBoolean()
        val t = rnd.nextFloat()
        val x = if (left) w * 0.44f * t else w - w * 0.44f * t
        val warm = rnd.nextFloat() < 0.6f
        val s = u * (0.18f + rnd.nextFloat() * 0.32f) * (1.2f - t * 0.7f)
        val at = Offset(x, hy - u * (0.3f + rnd.nextFloat() * 2.2f) * (1.25f - t))
        val col = if (warm) Color(0xFFFFB066) else Color(0xFF9CC7FF)
        drawCircle(col.copy(alpha = 0.16f), s * 3.2f, at)
        drawCircle(col.copy(alpha = 0.85f), s, at)
    }
    for (x in listOf(0.03f, 0.10f, 0.135f, 0.20f, 0.245f, 0.30f, 0.69f, 0.745f, 0.79f, 0.87f, 0.895f, 0.96f)) {
        val away = kotlin.math.abs(x - 0.5f) * 2f
        val bh = u * (3f + 8f * rnd.nextFloat()) * (0.4f + away * 0.7f)
        val bw = u * (1.1f + rnd.nextFloat() * 1.2f) * (0.5f + away * 0.6f)
        val o = Offset(w * x, hy - bh)
        drawRect(Color(0xFF0A1834), o, Size(bw, bh))
        val cell = (u * 0.42f).coerceAtLeast(1f)
        var y = o.y + cell * 0.6f
        while (y < hy - cell) {
            var cx = o.x + cell * 0.4f
            while (cx < o.x + bw - cell * 0.6f) {
                if (rnd.nextFloat() < 0.62f) drawRect(Color(0xFFA8D0FF).copy(alpha = 0.35f + rnd.nextFloat() * 0.6f), Offset(cx, y), Size(cell * 0.6f, cell * 0.55f))
                cx += cell
            }
            y += cell
        }
    }
}

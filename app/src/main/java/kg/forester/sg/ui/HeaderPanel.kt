package kg.forester.sg.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow

/*
 * The top bar after the owner's mockup (2026-12-22), with straight corners: one dark strip across the whole screen, the
 * logo's blue light at its left end, a snowy peak behind the car's name, a lit line along its foot, thin lines between
 * the buttons, the clock in a frame. The light themes keep their plain ground and get the lines alone.
 */

/**
 * The strip [height] tall at the top of the screen, from edge to edge, under everything of the header and the menu's logo:
 * its light is where the logo is, on the right with the menu there.
 */
internal fun Modifier.headerPanel(height: Dp, shown: Boolean, logoRight: Boolean = false): Modifier {
    if (!shown) return this
    val dark = C.palette.hair == Color.White
    val bg = C.palette.bg
    val hair = C.palette.hair
    val accent = C.Violet
    return drawWithCache {
        val w = size.width
        val h = height.toPx()
        val line = 1.5.dp.toPx()
        val blue = if (dark) PanelBlue else accent
        val foot = Brush.horizontalGradient(0f to blue, 0.22f to blue.copy(alpha = 0.45f), 0.45f to accent.copy(alpha = 0.55f), 0.7f to hair.copy(alpha = 0.20f), 1f to hair.copy(alpha = 0.12f), endX = w)
        fun DrawScope.atLogo(draw: DrawScope.() -> Unit) = if (logoRight) scale(-1f, 1f, Offset(w / 2, 0f), draw) else draw()
        if (!dark) return@drawWithCache onDrawBehind { atLogo { drawRect(foot, Offset(0f, h - line), Size(w, line)) } }
        val fill = Brush.verticalGradient(listOf(Color(0xFF03060C), Color(0xFF070B14), Color(0xFF020308)), 0f, h)
        // the light at the logo, and its spill under the strip
        val r = h * 2.6f
        val glow = Brush.radialGradient(listOf(blue.copy(alpha = 0.42f), blue.copy(alpha = 0.12f), Color.Transparent), Offset(0f, h * 0.6f), r)
        val spillH = h * 0.45f
        val spill = Brush.radialGradient(listOf(blue.copy(alpha = 0.40f), Color.Transparent), Offset(0f, h), w * 0.30f)
        val peakW = h * 4.2f
        val peakX = w * 0.285f
        val sky = Brush.radialGradient(listOf(blue.copy(alpha = 0.50f), blue.copy(alpha = 0.12f), Color.Transparent), Offset(peakX, h * 0.30f), h * 1.1f)
        val peak = if (C.flat) null else Peak.image
        onDrawBehind {
            drawRect(fill, size = Size(w, h))
            atLogo { drawRect(glow, size = Size(r, h)) }
            if (peak != null) {
                withTransform({ clipRect(0f, 0f, w, h); scale(1.5f, 1f, Offset(peakX, h * 0.30f)) }) { drawCircle(sky, h * 1.1f, Offset(peakX, h * 0.30f)) }
                drawImage(peak, IntOffset.Zero, IntSize(peak.width, peak.height), IntOffset((peakX - peakW / 2).toInt(), (h * 0.12f).toInt()), IntSize(peakW.toInt(), (h * 0.88f).toInt()), alpha = 0.75f)
            }
            atLogo {
                withTransform({ clipRect(0f, h, w * 0.3f, h + spillH); scale(1f, spillH / (w * 0.30f), Offset(0f, h)) }) { drawCircle(spill, w * 0.30f, Offset(0f, h)) }
                drawRect(foot, Offset(0f, h - line), Size(w, line))
            }
        }
    }
}

private val PanelBlue = Color(0xFF2F86FF)

/** The peak: ridges running down from a snowy top, lit from the left, gone in the dark at the foot and the sides. Made once. */
private object Peak {
    private const val W = 420
    private const val H = 100

    val image: ImageBitmap by lazy {
        val px = IntArray(W * H) { i -> at((i % W + 0.5f) / W * 2f - 1f, (i / W + 0.5f) / H) }
        Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    private fun hash(x: Int, y: Int): Float {
        var n = x * 374761393 + y * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xFFFF) / 65535f
    }

    private fun noise(x: Float, y: Float): Float {
        val x0 = floor(x).toInt(); val y0 = floor(y).toInt()
        val fx = (x - x0).let { it * it * (3 - 2 * it) }; val fy = (y - y0).let { it * it * (3 - 2 * it) }
        val a = hash(x0, y0) + (hash(x0 + 1, y0) - hash(x0, y0)) * fx
        val b = hash(x0, y0 + 1) + (hash(x0 + 1, y0 + 1) - hash(x0, y0 + 1)) * fx
        return a + (b - a) * fy
    }

    private fun fbm(x: Float, y: Float) = 0.55f * noise(x, y) + 0.29f * noise(x * 2.1f + 7f, y * 2.1f) + 0.16f * noise(x * 4.3f, y * 4.3f + 3f)

    /** [x] −1..1 across, [y] 0 top … 1 foot. */
    private fun at(x: Float, y: Float): Int {
        // the slopes, hollow as a volcano's, a flat broken top
        val away = (abs(x) - 0.035f).coerceAtLeast(0f)
        val top = 0.05f + 0.95f * (1f - (1f - away.coerceAtMost(1f)).pow(2.3f)) + (fbm(x * 14f + 20f, 1f) - 0.5f) * (0.05f + 0.14f * away)
        val edge = ((y - top) * H * 0.7f).coerceIn(0f, 1f)
        if (edge <= 0f) return 0
        // ridges fan out from the top
        val fan = x / (y + 0.10f)
        val ridge = fbm(fan * 7f + 40f, y * 2.2f)
        val next = fbm(fan * 7f + 40.35f, y * 2.2f)
        val light = (0.52f + (next - ridge) * 3.4f - fan * 0.16f).coerceIn(0f, 1f)
        val snowLine = 0.34f + 0.55f * fbm(fan * 9f + 3f, y * 3f)
        val snow = ((snowLine - y) * 7f).coerceIn(0f, 1f)
        val rock = 0.10f + 0.24f * light
        val white = 0.30f + 0.70f * light
        val v = rock + (white - rock) * snow
        val a = edge * (1f - (abs(x) / 0.98f).pow(2.2f)).coerceIn(0f, 1f) * exp(-(y * 1.05f).pow(5f))
        return Color((v * 0.78f).coerceIn(0f, 1f), (v * 0.90f).coerceIn(0f, 1f), (v * 1.12f + 0.03f).coerceIn(0f, 1f), a.coerceIn(0f, 1f)).toArgb()
    }
}

/** A gap of [width] in the header with a thin line in it. */
@Composable
internal fun HeaderLine(width: Dp) = Box(Modifier.width(width), contentAlignment = Alignment.Center) {
    val c = C.palette.hair
    Box(Modifier.width(1.dp).height(30.dp).background(Brush.verticalGradient(listOf(c.copy(alpha = 0.05f), c.copy(alpha = 0.32f), c.copy(alpha = 0.05f)))))
}

/** The clock in its frame. */
@Composable
internal fun HeaderClock(now: String) = Box(
    Modifier.background(C.palette.hair.copy(alpha = 0.04f)).border(1.dp, C.palette.hair.copy(alpha = 0.20f)).padding(horizontal = CLOCK_PAD, vertical = 5.dp),
    contentAlignment = Alignment.Center,
) { T(now, LocalCar.current.label, weight = FontWeight.SemiBold, maxLines = 1) }

internal val CLOCK_PAD = 9.dp

/** A turbocharger: the snail of its housing, the outlet, the wheel. */
val TurboOutline: ImageVector by lazy {
    ImageVector.Builder("turbo", 24.dp, 24.dp, 24f, 24f).path(
        stroke = SolidColor(Color.White), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ) {
        // the outlet at the top, the scroll round from it
        moveTo(12f, 5f); lineTo(21f, 5f); lineTo(21f, 10f); lineTo(18.6f, 10f)
        moveTo(21f, 3.5f); lineTo(21f, 11.5f)
        moveTo(12f, 5f)
        curveTo(7f, 5f, 3f, 8.8f, 3f, 13.2f); curveTo(3f, 17.8f, 6.6f, 21f, 11f, 21f); curveTo(15.4f, 21f, 19f, 17.6f, 19f, 13.4f)
        curveTo(19f, 12.1f, 18.9f, 11f, 18.6f, 10f)
        // the wheel
        moveTo(14.6f, 13f); curveTo(14.6f, 15f, 13f, 16.6f, 11f, 16.6f); curveTo(9f, 16.6f, 7.4f, 15f, 7.4f, 13f)
        curveTo(7.4f, 11f, 9f, 9.4f, 11f, 9.4f); curveTo(13f, 9.4f, 14.6f, 11f, 14.6f, 13f); close()
        moveTo(11f, 13f); lineTo(11f, 9.4f)
        moveTo(11f, 13f); lineTo(14.1f, 14.8f)
        moveTo(11f, 13f); lineTo(7.9f, 14.8f)
    }.build()
}

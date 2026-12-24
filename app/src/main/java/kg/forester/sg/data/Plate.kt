package kg.forester.sg.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The plate in smaller and smaller copies, for the car on the screen. There it is only 80 to 140 px wide, and the canvas
 * takes one smoothed sample of the 1040 px picture per pixel: on a car turned a little the black frame (8 px of the
 * picture) fell between the samples and came out in dashes, the letters lost pieces (a tester's photo of the SH; any
 * body did the same). Each copy is 1/√2 of the one before it, so the nearest one is within 1.2 times the size it is drawn.
 */
class PlateLevels private constructor(private val bitmaps: List<Bitmap>) {
    private val widths = IntArray(bitmaps.size) { bitmaps[it].width }

    /** The copy to draw on [quad] (TL TR BR BL, screen pixels). */
    fun of(quad: FloatArray): Bitmap = bitmaps[pick(widths, bitmaps[0].height, quad)]

    companion object {
        /** The plate is never drawn wider than this: a photo of a plate is brought down to it first. */
        const val MAX_W = 1040
        const val MIN_W = 40
        const val MIN_H = 6

        /** The sizes of the copies of a [w] x [h] picture, the picture itself first. */
        fun sizes(w: Int, h: Int): List<Pair<Int, Int>> {
            val out = mutableListOf(w to h)
            while (true) {
                val k = 2.0.pow(-out.size / 2.0)
                val nw = (w * k).roundToInt()
                val nh = (h * k).roundToInt()
                if (nw < MIN_W || nh < MIN_H) return out
                out += nw to nh
            }
        }

        /** Which of the copies [widths] wide ([h0]: the first one's height) is nearest to the size of [quad]. */
        fun pick(widths: IntArray, h0: Int, quad: FloatArray): Int {
            val pw = (hypot(quad[2] - quad[0], quad[3] - quad[1]) + hypot(quad[4] - quad[6], quad[5] - quad[7])) / 2f
            val ph = (hypot(quad[6] - quad[0], quad[7] - quad[1]) + hypot(quad[4] - quad[2], quad[5] - quad[3])) / 2f
            // a turned plate is narrowed more than it is lowered: the middle of the two scales
            val want = sqrt((pw / widths[0]) * (ph / h0)) * widths[0]
            if (!(want > 0f)) return widths.size - 1
            var best = 0
            var off = Float.MAX_VALUE
            for (i in widths.indices) {
                val d = abs(ln(widths[i] / want))
                if (d < off) { off = d; best = i }
            }
            return best
        }

        fun of(src: Bitmap): PlateLevels {
            var top = src
            while (top.width > MAX_W) top = Bitmap.createScaledBitmap(top, top.width / 2, (top.height / 2).coerceAtLeast(1), true)
            val out = mutableListOf(top)
            // each from the one two steps up, exactly twice as big: every pixel of it counts
            sizes(top.width, top.height).drop(1).forEachIndexed { i, (w, h) ->
                out += Bitmap.createScaledBitmap(out[maxOf(i - 1, 0)], w, h, true)
            }
            return PlateLevels(out)
        }
    }
}

/**
 * Licence plate shown on the 3D car. Either generated from text (default "SG5") or a user image.
 * The rendered car frames have blank plates; CarViewer warps this bitmap onto them.
 */
object Plate {
    val bitmap = MutableStateFlow<Bitmap?>(null)
    /** [bitmap] in the sizes the car on the screen needs. */
    val levels = MutableStateFlow<PlateLevels?>(null)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("plate", Context.MODE_PRIVATE)
    private fun imageFile(ctx: Context) = File(ctx.filesDir, "plate.png")

    fun text(ctx: Context) = prefs(ctx).getString("text", "SG5")!!
    fun usesImage(ctx: Context) = prefs(ctx).getBoolean("image", false) && imageFile(ctx).exists()

    fun load(ctx: Context) {
        val b = if (usesImage(ctx)) BitmapFactory.decodeFile(imageFile(ctx).absolutePath) ?: render(text(ctx))
        else render(text(ctx))
        levels.value = PlateLevels.of(b)
        bitmap.value = b
    }

    fun setText(ctx: Context, text: String) {
        prefs(ctx).edit().putString("text", text.trim().ifBlank { "SG5" }).putBoolean("image", false).apply()
        load(ctx)
    }

    fun setImage(ctx: Context, uri: Uri): Boolean {
        val ok = runCatching {
            ctx.contentResolver.openInputStream(uri)!!.use { inp -> imageFile(ctx).outputStream().use { inp.copyTo(it) } }
            BitmapFactory.decodeFile(imageFile(ctx).absolutePath) != null
        }.getOrDefault(false)
        if (ok) {
            prefs(ctx).edit().putBoolean("image", true).apply()
            load(ctx)
        }
        return ok
    }

    /** White plate with a black frame and condensed bold text (a country flag etc. can be a custom picture). */
    fun render(text: String): Bitmap {
        val w = 1040
        val h = 226
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 22f, 22f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 8f
        p.color = Color.BLACK
        c.drawRoundRect(RectF(5f, 5f, w - 5f, h - 5f), 18f, 18f, p)
        p.style = Paint.Style.FILL
        val left = 0f
        p.color = Color.BLACK
        p.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        p.textAlign = Paint.Align.CENTER
        p.textSize = 170f
        val avail = w - left - 40f
        val tw = p.measureText(text)
        if (tw > avail) p.textSize *= avail / tw
        val fm = p.fontMetrics
        c.drawText(text, left + (w - left) / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, p)
        return bmp
    }
}

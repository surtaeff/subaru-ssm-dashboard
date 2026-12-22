package kg.forester.sg.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.BoardLooks
import kg.forester.sg.data.BuiltInBg
import kg.forester.sg.data.LOOK_BOARDS
import kg.forester.sg.data.PresetFile
import kg.forester.sg.data.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The screens' own backgrounds ([BoardLook.bg]): the ones the app draws, and pictures from the gallery. A picture is
 * kept once, made no bigger than a screen (WebP, under files/backgrounds); what is shown is made for the screen's size
 * off the main thread, softened there if asked, and kept for the next screen that shows the same. A weak unit gets it at
 * half the size in 16 bits and never softened: the GPU only copies it.
 */
object Wallpapers {
    /** A kept picture has at most this many pixels: a 1920×1080 screen's, whatever its shape. */
    private const val MAX_PIXELS = 1920 * 1080
    private const val MAX_SIDE = 2560
    private const val QUALITY = 86

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shown = LruCache<String, ImageBitmap>(3)

    /** Memory short (MemoryTrim): the pictures made for the screens go; the one on screen stays with the screen that holds it. */
    fun trim() = shown.evictAll()

    /** The screen whose picture is being read now («Своя картинка» shows it); the one whose picture wouldn't open. */
    val busy = MutableStateFlow<String?>(null)
    val failed = MutableStateFlow<String?>(null)

    fun dir(ctx: Context): File = File(ctx.filesDir, "backgrounds").apply { mkdirs() }

    @Suppress("DEPRECATION")
    private val webp: Bitmap.CompressFormat
        get() = if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP

    /** A gallery picture for [board]'s background (GaugeImages hands it here): read and kept off the main thread. */
    fun onPicked(ctx: Context, board: String, uri: Uri) {
        if (board !in LOOK_BOARDS) return
        val app = ctx.applicationContext
        busy.value = board
        failed.value = null
        scope.launch {
            val name = runCatching { importUri(app, uri) }.getOrNull()
            withContext(Dispatchers.Main) {
                busy.value = null
                if (name == null) failed.value = board
                else BoardLooks.set(board, BoardLooks.get(board).copy(bg = BoardLook.FILE + name))
            }
            prune(app)
        }
    }

    /** The picture behind [uri], no bigger than it needs to be; its file name, or null if it isn't one. */
    private fun importUri(ctx: Context, uri: Uri): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // a bounds-only decode gives null by design: only the sizes it leaves in [bounds] tell a picture
        val stream = ctx.contentResolver.openInputStream(uri) ?: return null
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleFor(bounds.outWidth, bounds.outHeight) }
        val src = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        return keep(ctx, src)
    }

    /** A picture that came in a preset's file: checked by decoding it, and kept as one of ours. */
    fun importBytes(ctx: Context, bytes: ByteArray): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 16384 || bounds.outHeight > 16384) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleFor(bounds.outWidth, bounds.outHeight) }
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        keep(ctx, src)
    }.getOrNull()

    /** The power of two that brings a picture near [MAX_PIXELS] without going under it. */
    private fun sampleFor(w: Int, h: Int): Int {
        var s = 1
        while ((w / (s * 2)).toLong() * (h / (s * 2)) >= MAX_PIXELS || maxOf(w, h) / s > MAX_SIDE * 2) s *= 2
        return s
    }

    private fun keep(ctx: Context, src: Bitmap): String {
        val k = minOf(1f, sqrt(MAX_PIXELS.toFloat() / (src.width.toFloat() * src.height)), MAX_SIDE.toFloat() / maxOf(src.width, src.height))
        val out = if (k < 0.999f) Bitmap.createScaledBitmap(src, (src.width * k).toInt().coerceAtLeast(1), (src.height * k).toInt().coerceAtLeast(1), true) else src
        val name = "w${System.currentTimeMillis()}.webp"
        File(dir(ctx), name).outputStream().use { out.compress(webp, QUALITY, it) }
        if (out !== src) src.recycle()
        out.recycle()
        return name
    }

    /**
     * [name]'s bytes for a preset's file, at most [PresetFile.MAX_IMAGE]: sent as it is when small enough, else made
     * again at a lower quality, then smaller, until it fits.
     */
    fun exportBytes(ctx: Context, name: String): ByteArray? {
        try {
            val f = File(dir(ctx), name)
            if (!f.isFile) return null
            if (f.length() <= PresetFile.MAX_IMAGE) return f.readBytes()
            var bmp = BitmapFactory.decodeFile(f.absolutePath) ?: return null
            var quality = 80
            while (bmp.width >= 320) {
                val bytes = java.io.ByteArrayOutputStream().use { bmp.compress(webp, quality, it); it.toByteArray() }
                if (bytes.size <= PresetFile.MAX_IMAGE) return bytes
                if (quality > 55) quality -= 10
                else bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * 0.8f).toInt(), (bmp.height * 0.8f).toInt(), true)
            }
            return null
        } catch (e: Exception) {
            return null
        } catch (e: OutOfMemoryError) {
            return null
        }
    }

    /** Removes the pictures nothing refers to any more: no screen, no own preset or theme and no «вернуть как было» of one. */
    fun prune(ctx: Context) {
        // the theme editor open: its «✕» and undo put back pictures no board names now; cleaned at a pick after it
        if (ThemeEditor.session != null) return
        val s = Repo.settings
        val refs = buildString {
            append(s.text("userPresets"))
            for (b in LOOK_BOARDS) { append(s.text(BoardLook.key(b))); append(s.text("presetPrev.$b")) }
            // the driver's own themes keep their screens' pictures for when they are put on again
            append(s.text(kg.forester.sg.data.ThemeStore.KEY))
            // and the theme being edited, kept for a start after the app was closed under it
            append(s.text(kg.forester.sg.data.ThemeDrafts.KEY))
        }
        val inUse = BoardLooks.filesInUse()
        dir(ctx).listFiles()?.forEach { f -> if (f.name !in inUse && !refs.contains(f.name)) f.delete() }
    }

    /** What is drawn for [look] at [w]×[h] on this unit: the key of the made picture. */
    fun key(look: BoardLook, w: Int, h: Int, flat: Boolean) = "${look.bg}|${if (flat) 0 else look.blur}|${w}x$h|$flat"

    fun cached(key: String): ImageBitmap? = shown.get(key)

    /**
     * [look]'s background made for [w]×[h] pixels: slow, off the main thread only. Null for none or a picture that's gone.
     * [keep] false (a preset's picture): not kept among the three, which are the screens'.
     */
    fun render(ctx: Context, look: BoardLook, w: Int, h: Int, flat: Boolean, density: Float, key: String, keep: Boolean = true): ImageBitmap? {
        if (w <= 0 || h <= 0) return null
        val scale = if (flat) 0.5f else 1f
        val tw = (w * scale).toInt().coerceAtLeast(1)
        val th = (h * scale).toInt().coerceAtLeast(1)
        val built = look.builtIn
        val file = look.file
        val base: Bitmap = when {
            built != null -> {
                val img = ImageBitmap(tw, th, if (flat) androidx.compose.ui.graphics.ImageBitmapConfig.Rgb565 else androidx.compose.ui.graphics.ImageBitmapConfig.Argb8888)
                CanvasDrawScope().draw(Density(density * scale), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(tw.toFloat(), th.toFloat())) {
                    drawBuiltInBg(built)
                }
                img.asAndroidBitmap()
            }
            file != null -> decodeFor(File(dir(ctx), file), tw, th, flat) ?: return null
            else -> return null
        }
        val out = if (!flat && look.blur > 0) soften(base, look.blur) else base
        return out.asImageBitmap().also { if (keep) shown.put(key, it) }
    }

    /**
     * A kept picture read at the size it is shown at: decoded at most twice it in each direction (a power of two), then
     * made just big enough to cover [w]×[h]. Up to three of these stay in [shown], and before Android 8 in the Java heap:
     * a 1920×1080 picture on a 1280×720 screen is 3.7 MB so, not 8.3.
     */
    private fun decodeFor(f: File, w: Int, h: Int, flat: Boolean): Bitmap? {
        if (!f.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, bounds)
        if (bounds.outWidth <= 0) return null
        var s = 1
        while (bounds.outWidth / (s * 2) >= w && bounds.outHeight / (s * 2) >= h) s *= 2
        val b = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply {
            inSampleSize = s
            if (flat) inPreferredConfig = Bitmap.Config.RGB_565
        }) ?: return null
        val k = coverScale(b.width, b.height, w, h)
        if (k >= 0.8f) return b
        val out = Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
        if (out !== b) b.recycle()
        return out
    }

    /** How much a [iw]×[ih] picture is scaled to cover [w]×[h] (the larger of the two ratios), at most 1. */
    internal fun coverScale(iw: Int, ih: Int, w: Int, h: Int): Float =
        if (iw <= 0 || ih <= 0) 1f else minOf(1f, maxOf(w.toFloat() / iw, h.toFloat() / ih))

    /**
     * Softened once, on the processor: made small, a box blur over its pixels, drawn stretched with filtering. No
     * RenderEffect, so it costs nothing per frame and works on every Android the app runs on.
     */
    private fun soften(src: Bitmap, amount: Int): Bitmap {
        val f = 2f + amount.coerceIn(0, 100) / 100f * 10f
        val sw = (src.width / f).toInt().coerceAtLeast(8)
        val sh = (src.height / f).toInt().coerceAtLeast(8)
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        val px = IntArray(sw * sh)
        small.getPixels(px, 0, sw, 0, 0, sw, sh)
        kg.forester.sg.data.BoxBlur.blur(px, sw, sh, 2)
        kg.forester.sg.data.BoxBlur.blur(px, sw, sh, 2)
        return Bitmap.createBitmap(px, sw, sh, Bitmap.Config.ARGB_8888)
    }
}

/**
 * The background of the screen being shown, over the theme's own (which a picture shown whole leaves round it): drawn
 * from one made picture, dimmed towards the theme's background colour (darker in the dark themes, lighter in the
 * light ones, so the theme's text over it stays readable) and with a shade at the top and the foot where the bars are.
 */
@Composable
fun ScreenWallpaper(board: String?, modifier: Modifier) {
    val looks by BoardLooks.flow().collectAsState()
    val look = (previewLook(board) ?: board?.let { looks[it] })?.takeIf { it.hasBg } ?: return
    val ctx = LocalContext.current
    val flat = C.flat
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    // a preset's picture at its own size: the screens' backgrounds stay in the cache
    val preview = LocalFrozen.current != null
    var box by remember { mutableStateOf(IntSize.Zero) }
    val key = Wallpapers.key(look, box.width, box.height, flat)
    val image by produceState(Wallpapers.cached(key), key) {
        if (box.width <= 0 || box.height <= 0) return@produceState
        value = Wallpapers.cached(key) ?: withContext(Dispatchers.Default) {
            runCatching { Wallpapers.render(ctx, look, box.width, box.height, flat, density, key, keep = !preview) }.getOrNull()
        }
    }
    val p = C.palette
    Box(
        modifier.onSizeChanged { box = it }.drawWithCache {
            val img = image
            val light = p.bg.luminance() > 0.5f
            // a light theme's dark text needs the picture well washed out
            val t = (if (light) maxOf(look.dim, 55) else look.dim) / 100f
            val to = p.bg
            val filter = if (t <= 0f) null else ColorFilter.lighting(
                Color(1f - t, 1f - t, 1f - t), Color(to.red * t, to.green * t, to.blue * t),
            )
            var src = IntOffset.Zero
            var srcSize = IntSize(1, 1)
            var dst = IntOffset.Zero
            var dstSize = IntSize(size.width.toInt(), size.height.toInt())
            if (img != null) {
                val iw = img.width.toFloat()
                val ih = img.height.toFloat()
                if (look.fill) {
                    // cut to the screen's shape round the middle
                    val k = maxOf(size.width / iw, size.height / ih)
                    val cw = (size.width / k).coerceAtMost(iw)
                    val ch = (size.height / k).coerceAtMost(ih)
                    src = IntOffset(((iw - cw) / 2f).toInt(), ((ih - ch) / 2f).toInt())
                    srcSize = IntSize(cw.toInt().coerceAtLeast(1), ch.toInt().coerceAtLeast(1))
                } else {
                    // whole, in the middle
                    val k = minOf(size.width / iw, size.height / ih)
                    srcSize = IntSize(img.width, img.height)
                    dstSize = IntSize((iw * k).toInt(), (ih * k).toInt())
                    dst = IntOffset(((size.width - dstSize.width) / 2f).toInt(), ((size.height - dstSize.height) / 2f).toInt())
                }
            }
            val shadeH = size.height * 0.16f
            val top = Brush.verticalGradient(listOf(to.copy(alpha = 0.55f), Color.Transparent), 0f, shadeH)
            val foot = Brush.verticalGradient(listOf(Color.Transparent, to.copy(alpha = 0.55f)), size.height - shadeH, size.height)
            onDrawBehind {
                if (img != null) drawImage(img, src, srcSize, dst, dstSize, filterQuality = FilterQuality.Low, colorFilter = filter)
                drawRect(top, Offset.Zero, Size(size.width, shadeH))
                drawRect(foot, Offset(0f, size.height - shadeH), Size(size.width, shadeH))
            }
        },
    )
}

/**
 * The app's own backgrounds, drawn from nothing but shapes and a fixed seed (the same picture every time): abstract,
 * no one's art, no marks. Sized by the picture's height, so a thumbnail is the same picture small.
 */
fun DrawScope.drawBuiltInBg(bg: BuiltInBg) {
    val w = size.width
    val h = size.height
    val u = h / 100f
    when (bg) {
        BuiltInBg.RED_LINES -> {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF14030A), Color(0xFF0A0205), Color(0xFF050102))))
            drawRect(Brush.radialGradient(listOf(Color(0x66A0101E), Color(0x22500812), Color.Transparent), Offset(w * 0.12f, h * 0.95f), maxOf(w, h) * 0.75f))
            drawRect(Brush.radialGradient(listOf(Color(0x33FF3D1F), Color.Transparent), Offset(w * 0.9f, h * 0.1f), maxOf(w, h) * 0.45f))
            val cols = listOf(Color(0xFFFF1E3C), Color(0xFFFF4D1F), Color(0xFFFF2D6F))
            for (i in 0 until 8) {
                val y0 = h * (1.02f - i * 0.075f)
                val y1 = h * (0.18f + i * 0.06f)
                val path = Path().apply {
                    moveTo(-w * 0.05f, y0)
                    cubicTo(w * (0.25f + i * 0.02f), y0 - h * 0.05f, w * (0.45f - i * 0.015f), y1 + h * (0.42f - i * 0.02f), w * 1.05f, y1)
                }
                glowLine(path, cols[i % cols.size], u * (if (i % 3 == 0) 0.55f else 0.32f), i % 3 == 0)
            }
            val rnd = java.util.Random(7)
            val sparks = List(160) { Offset(rnd.nextFloat() * w, h * (0.25f + rnd.nextFloat() * 0.75f)) }
            drawPoints(sparks, androidx.compose.ui.graphics.PointMode.Points, Color(0x88FF6A3D), strokeWidth = u * 0.35f, cap = StrokeCap.Round)
            vignette(0.7f)
        }
        BuiltInBg.WAVE -> {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF0B0418), Color(0xFF1A0627), Color(0xFF07020D))))
            drawRect(Brush.radialGradient(listOf(Color(0x66FF2DA0), Color(0x22B0248A), Color.Transparent), Offset(w * 0.5f, h * 0.62f), maxOf(w, h) * 0.5f))
            for (i in 0 until 10) {
                val path = Path()
                val base = h * (0.5f + i * 0.05f)
                val amp = h * 0.035f * (1f + i * 0.12f)
                val phase = i * 0.55f
                var x = -u
                path.moveTo(x, base + sin(phase) * amp)
                while (x <= w + u) {
                    x += u * 1.5f
                    path.lineTo(x, base + sin(x / w * 2f * PI.toFloat() * 1.4f + phase) * amp)
                }
                glowLine(path, lerp(Color(0xFFFF2DA0), Color(0xFF22D3EE), i / 9f), u * 0.3f, i % 3 == 1)
            }
            // faint stars above
            val rnd = java.util.Random(23)
            drawPoints(List(140) { Offset(rnd.nextFloat() * w, rnd.nextFloat() * h * 0.45f) }, androidx.compose.ui.graphics.PointMode.Points,
                Color(0x66FFD1F0), strokeWidth = u * 0.3f, cap = StrokeCap.Round)
            vignette(0.6f)
        }
        BuiltInBg.HUD -> {
            drawRect(Brush.radialGradient(listOf(Color(0xFF0B223B), Color(0xFF061426), Color(0xFF02070F)), Offset(w * 0.5f, h * 0.45f), maxOf(w, h) * 0.75f))
            val cell = u * 6f
            var x = (w / 2f) % cell
            var k = 0
            while (x < w) {
                drawLine(Color(0xFF22D3EE).copy(alpha = if (k % 4 == 0) 0.12f else 0.05f), Offset(x, 0f), Offset(x, h), u * 0.12f)
                x += cell; k++
            }
            var y = (h / 2f) % cell
            k = 0
            while (y < h) {
                drawLine(Color(0xFF22D3EE).copy(alpha = if (k % 4 == 0) 0.12f else 0.05f), Offset(0f, y), Offset(w, y), u * 0.12f)
                y += cell; k++
            }
            // rings of a radar off to one side, in pieces
            val c = Offset(w * 0.78f, h * 0.5f)
            for ((i, r) in listOf(18f, 28f, 38f, 47f).withIndex()) {
                val rr = r * u
                val a = 0.22f - i * 0.04f
                for (s in 0 until 6) {
                    drawArc(Color(0xFF38BDF8).copy(alpha = a), s * 60f + i * 17f, 38f, false, Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2), style = Stroke(u * (0.5f - i * 0.08f)))
                }
            }
            for (t in 0 until 72) {
                val ang = t * 5f / 180f * PI.toFloat()
                val r0 = 47f * u
                val len = if (t % 6 == 0) 2.4f * u else 1.1f * u
                drawLine(Color(0x5538BDF8), Offset(c.x + cos(ang) * r0, c.y + sin(ang) * r0), Offset(c.x + cos(ang) * (r0 + len), c.y + sin(ang) * (r0 + len)), u * 0.18f)
            }
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0x1422D3EE), Color.Transparent), h * 0.3f, h * 0.42f), Offset(0f, h * 0.3f), Size(w, h * 0.12f))
            // corner brackets
            val m = u * 4f
            val l = u * 9f
            val bc = Color(0x6638BDF8)
            for (right in listOf(false, true)) for (foot in listOf(false, true)) {
                val px = if (right) w - m else m
                val py = if (foot) h - m else m
                drawLine(bc, Offset(px, py), Offset(px + if (right) -l else l, py), u * 0.35f)
                drawLine(bc, Offset(px, py), Offset(px, py + if (foot) -l else l), u * 0.35f)
            }
            vignette(0.5f)
        }
        BuiltInBg.CARBON -> {
            val cell = (u * 1.6f).coerceAtLeast(3f)
            val tile = carbonTile(cell.toInt().coerceAtLeast(3))
            drawRect(ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated)))
            drawRect(Brush.linearGradient(listOf(Color.Transparent, Color(0x14FFFFFF), Color.Transparent), Offset(w * 0.2f, 0f), Offset(w * 0.75f, h)))
            // a thin red line low down: the only colour on it
            drawLine(Color(0x99D0102A), Offset(0f, h * 0.9f), Offset(w, h * 0.9f), u * 0.3f)
            vignette(0.75f)
        }
        BuiltInBg.NIGHT_ROAD -> nightRoad()
        BuiltInBg.PETALS -> {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF0E0716), Color(0xFF1D0A22), Color(0xFF0A0510))))
            val moon = Offset(w * 0.8f, h * 0.27f)
            drawCircle(Brush.radialGradient(listOf(Color(0x55FF8EC7), Color(0x1AFF8EC7), Color.Transparent), moon, h * 0.42f), h * 0.42f, moon)
            drawCircle(Color(0x1FFFD1E8), h * 0.17f, moon)
            // a bare branch from the right edge
            val branch = Path().apply {
                moveTo(w * 1.02f, h * 0.08f)
                cubicTo(w * 0.86f, h * 0.12f, w * 0.78f, h * 0.2f, w * 0.62f, h * 0.18f)
                moveTo(w * 0.8f, h * 0.15f)
                cubicTo(w * 0.76f, h * 0.28f, w * 0.7f, h * 0.33f, w * 0.64f, h * 0.36f)
            }
            drawPath(branch, Color(0xFF3A1430), style = Stroke(u * 0.9f, cap = StrokeCap.Round))
            val rnd = java.util.Random(31)
            val cols = listOf(Color(0xFFFF6FAE), Color(0xFFFF9CCB), Color(0xFFFFC1DE))
            repeat(70) { i ->
                // more of them near the branch, drifting down to the left
                val near = i < 30
                val px = if (near) w * (0.55f + rnd.nextFloat() * 0.45f) else rnd.nextFloat() * w
                val py = if (near) h * (0.05f + rnd.nextFloat() * 0.45f) else rnd.nextFloat() * h
                val s = u * (1.2f + rnd.nextFloat() * (if (rnd.nextFloat() < 0.15f) 5f else 2.2f))
                val a = if (s > u * 4f) 0.22f else 0.45f + rnd.nextFloat() * 0.45f
                petal(Offset(px, py), s, rnd.nextFloat() * 360f, cols[rnd.nextInt(cols.size)].copy(alpha = a))
            }
            vignette(0.6f)
        }
    }
}

/** A line with a soft light round it: three faint wide strokes under the bright one, drawn once. */
private fun DrawScope.glowLine(path: Path, color: Color, width: Float, strong: Boolean) {
    val k = if (strong) 1.4f else 1f
    drawPath(path, color.copy(alpha = 0.05f * k), style = Stroke(width * 14f, cap = StrokeCap.Round))
    drawPath(path, color.copy(alpha = 0.1f * k), style = Stroke(width * 7f, cap = StrokeCap.Round))
    drawPath(path, color.copy(alpha = 0.28f * k), style = Stroke(width * 3f, cap = StrokeCap.Round))
    drawPath(path, lerp(color, Color.White, 0.25f), style = Stroke(width, cap = StrokeCap.Round))
}

/** One sakura-like petal: rounded, with the notch at its tip, turned by [deg]. */
private fun DrawScope.petal(at: Offset, s: Float, deg: Float, color: Color) {
    val p = Path().apply {
        moveTo(0f, 0f)
        cubicTo(-s * 0.7f, -s * 0.35f, -s * 0.55f, -s * 1.15f, -s * 0.12f, -s * 1.2f)
        lineTo(0f, -s * 1.05f)
        lineTo(s * 0.12f, -s * 1.2f)
        cubicTo(s * 0.55f, -s * 1.15f, s * 0.7f, -s * 0.35f, 0f, 0f)
        close()
    }
    translate(at.x, at.y) { rotate(deg, Offset.Zero) { drawPath(p, color) } }
}

/** Darker towards the edges, so the middle holds the eye and the corners the bars. */
private fun DrawScope.vignette(strength: Float) {
    drawRect(Brush.radialGradient(
        0f to Color.Transparent, 0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = strength),
        center = Offset(size.width / 2f, size.height / 2f), radius = maxOf(size.width, size.height) * 0.72f,
    ))
}

/** One repeat of a twill weave, [cell] pixels a square: two threads across, two along, shaded like a carbon sheet. */
private fun carbonTile(cell: Int): ImageBitmap {
    val img = ImageBitmap(cell * 2, cell * 2)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(cell * 2f, cell * 2f)) {
        val c = cell.toFloat()
        val along = Brush.verticalGradient(listOf(Color(0xFF2B2E34), Color(0xFF15171B)))
        val across = Brush.horizontalGradient(listOf(Color(0xFF1F2227), Color(0xFF0D0E11)))
        for (i in 0..1) for (j in 0..1) {
            translate(i * c, j * c) {
                if ((i + j) % 2 == 0) drawRect(along, Offset.Zero, Size(c, c)) else drawRect(across, Offset.Zero, Size(c, c))
            }
        }
        drawRect(Color(0x33000000), Offset.Zero, Size(c * 2, c * 2), style = Stroke(1f))
    }
    return img
}

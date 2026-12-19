package kg.forester.sg.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import kg.forester.sg.data.ThumbTint
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.ThemeStore
import java.io.File

/**
 * The theme sheet's real pictures (review follow-up to design-v2 B4): what the app looks like in a theme, without putting
 * it on. The built-in themes' were taken on the emulator at 1280×720 (tools/theme-thumbs.sh) and ship as assets; an own
 * theme's is the editor's preview, read when it is saved, kept in files/[DIR] beside the backgrounds (and in backups with
 * them), gone with the theme. Where there is none the sketch is drawn ([ThemeThumbnail]).
 */
object ThemeThumbs {
    /** files/ folder of the own themes' pictures; Backup copies it. */
    const val DIR = "theme-thumbs"
    /** assets/ folder of the built-in themes' pictures, <id>.webp. */
    const val ASSETS = "theme-thumbs"
    /** A picture's width: the sheet's cards are about 150 dp, twice that for a sharp one on a 2K unit. */
    const val WIDTH = 320
    /** The own themes' pictures at this quality: 10–25 KB. */
    const val QUALITY = 80
    /** The pictures kept in memory, decoded: the sheet's whole list at 320×180. */
    const val CACHE_BYTES = 8 shl 20

    /** Bumped on each picture written or removed: the cards read theirs again. */
    var version by mutableIntStateOf(0)
        private set

    @Volatile private var root: File? = null
    // by their size: the 14 built-ins and 20 own ones are 34 × 225 KB; a hue changed leaves the old ones to go first
    private val cache = object : LruCache<String, ImageBitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }
    private val missing = java.util.Collections.synchronizedSet(HashSet<String>())

    /** The folder, known from the first start; the pictures of themes no longer there go. */
    fun init(ctx: Context) {
        if (root != null) return
        val dir = File(ctx.filesDir, DIR)
        root = dir
        val own = ThemeStore.own().map { it.id }.toSet()
        dir.listFiles()?.forEach { f -> if (f.nameWithoutExtension !in own) f.delete() }
    }

    fun file(id: String): File? = root?.let { File(it, "$id.webp") }

    /** The asset of a built-in theme [id]. */
    fun asset(id: String) = "$ASSETS/$id.webp"

    /**
     * The picture of [id] when it was read already: drawn at once, no blink of the sketch. On the main thread: touches no
     * file ([key]); [v] the [version] the card read.
     */
    fun cached(id: String, tint: Pair<Int, Int>? = null, v: Int = version): ImageBitmap? = cache.get(key(id, tint, v))

    /**
     * A built-in theme's picture was taken in the stock violet: where [p] follows the driver's hue and it isn't that one,
     * the violet and the hue it shows now (ARGB), for [ThumbTint]; else null. An own theme's was taken as it was saved.
     */
    fun tint(p: Palette, chosen: UiTheme): Pair<Int, Int>? {
        if (ThemeSpec.isOwnId(p.id)) return null
        val from = p.accentFor(AccentTheme.VIOLET.theme).main.toArgb()
        val to = p.accentFor(chosen).main.toArgb()
        return if (from == to) null else from to to
    }

    /** The picture of [id]: an own theme's file, a built-in's asset ([tint]ed); null when there is none. Off the main thread. */
    fun load(ctx: Context, id: String, tint: Pair<Int, Int>? = null, v: Int = version): ImageBitmap? {
        val k = key(id, tint, v)
        cache.get(k)?.let { return it }
        if (k in missing) return null
        val bmp = runCatching {
            val raw = if (ThemeSpec.isOwnId(id)) file(id)?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
                else ctx.assets.open(asset(id)).use { BitmapFactory.decodeStream(it) }
            if (raw == null || tint == null) raw else {
                val px = IntArray(raw.width * raw.height)
                raw.getPixels(px, 0, raw.width, 0, 0, raw.width, raw.height)
                ThumbTint.remap(px, tint.first, tint.second)
                Bitmap.createBitmap(px, raw.width, raw.height, Bitmap.Config.ARGB_8888)
            }
        }.getOrNull()
        if (bmp == null) { missing.add(k); return null }
        return bmp.asImageBitmap().also { cache.put(k, it) }
    }

    /** Memory short (MemoryTrim): the pictures read so far go; the cards shown keep theirs, the next ones read them again. */
    fun trim() = cache.evictAll()

    /** [shot] of the editor's preview as [id]'s picture: scaled to [WIDTH], webp. Off the main thread. */
    fun store(id: String, shot: Bitmap) {
        val f = file(id) ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val h = (WIDTH.toFloat() * shot.height / shot.width).toInt().coerceAtLeast(1)
            val small = Bitmap.createScaledBitmap(shot.copy(Bitmap.Config.ARGB_8888, false), WIDTH, h, true)
            val tmp = File(f.path + ".tmp")
            tmp.outputStream().use { small.compress(webp(), QUALITY, it) }
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
        changed()
    }

    /** A copy of a theme ([ThemeStore.duplicate]) looks the same: [from]'s picture as [to]'s. */
    fun copy(from: String, to: String) {
        val a = file(from)?.takeIf { it.isFile } ?: return
        val b = file(to) ?: return
        runCatching { a.copyTo(b, overwrite = true) }
        changed()
    }

    /** [id]'s picture goes with the theme. */
    fun forget(id: String) {
        file(id)?.delete()
        changed()
    }

    private fun changed() {
        cache.evictAll()
        missing.clear()
        version++
    }

    /**
     * The cache's key, read on the main thread by the cards: no file is looked at. An own theme's picture changes only by
     * [store], [copy] and [forget], each of which empties the cache and bumps [version] — the version the card read is in
     * the key, so a picture read just before a new one was written is never taken for it.
     */
    internal fun key(id: String, tint: Pair<Int, Int>?, v: Int): String =
        if (ThemeSpec.isOwnId(id)) "$id#$v" else if (tint == null) id else "$id~${tint.second}"

    @Suppress("DEPRECATION")
    private fun webp(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
}

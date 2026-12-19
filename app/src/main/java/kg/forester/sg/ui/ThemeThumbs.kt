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

    /** Bumped on each picture written or removed: the cards read theirs again. */
    var version by mutableIntStateOf(0)
        private set

    @Volatile private var root: File? = null
    private val cache = LruCache<String, ImageBitmap>(48)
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

    /** The picture of [id] when it was read already: drawn at once, no blink of the sketch. */
    fun cached(id: String): ImageBitmap? = cache.get(key(id))

    /** The picture of [id]: an own theme's file, a built-in's asset; null when there is none. Off the main thread. */
    fun load(ctx: Context, id: String): ImageBitmap? {
        val k = key(id)
        cache.get(k)?.let { return it }
        if (k in missing) return null
        val bmp = runCatching {
            if (ThemeSpec.isOwnId(id)) file(id)?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
            else ctx.assets.open(asset(id)).use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
        if (bmp == null) { missing.add(k); return null }
        return bmp.asImageBitmap().also { cache.put(k, it) }
    }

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

    // an own theme's picture changes when it is saved again: its file's time in the key
    private fun key(id: String): String = if (ThemeSpec.isOwnId(id)) "$id@${file(id)?.lastModified() ?: 0}" else id

    @Suppress("DEPRECATION")
    private fun webp(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
}

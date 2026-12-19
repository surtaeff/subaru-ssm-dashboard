package kg.forester.sg.packs

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.InputStream

/**
 * Where a pack's files are read from: the downloaded copy in the app's files first, then the same place in the APK's
 * assets (a build with -PbundlePacks=true; the SG5 and the stand-in body are always built in), else nowhere. A place is
 * a string, an absolute path for the files and an assets path otherwise, so a reader only swaps its open() and list().
 */
object PackFs {
    /** Bumped by every install and removal: what was read from packs is read again. */
    val version = MutableStateFlow(0)

    /** The installed copy wins over the assets one; null when neither is there. Pure, for the test. */
    fun resolve(installed: File?, assetThere: Boolean, assetPath: String): String? = when {
        installed != null -> installed.absolutePath
        assetThere -> assetPath
        else -> null
    }

    /** Pack [id] is in the APK itself (the probe file of a zip pack, the file of a file pack). */
    fun bundled(ctx: Context, p: PackInfo): Boolean = p.asset.isNotEmpty() &&
        existsInAssets(ctx, if (p.isZip) "${p.asset}/${p.probe}" else p.asset)

    /**
     * Pack [id]'s folder (a zip pack) or file: the installed one, else [fallback] in the assets when that is there. An
     * id the catalog doesn't know (a body built in) is looked up in the assets as [fallback] alone.
     */
    fun locate(ctx: Context, id: String, fallback: String = id): String? {
        val p = PackManager.catalog(ctx)[id]
        val f = p?.let { File(ctx.filesDir, it.dir) }?.takeIf { PackInstaller.present(p, it) }
        if (f != null) return f.absolutePath
        val there = if (p != null) bundled(ctx, p) else runCatching { ctx.assets.list(fallback)?.isNotEmpty() == true }.getOrDefault(false)
        return resolve(null, there, if (p != null && p.asset.isNotEmpty()) p.asset else fallback)
    }

    fun isFile(path: String) = path.startsWith("/")

    /** The names in [dir], as AssetManager.list gives them. */
    fun list(ctx: Context, dir: String): Array<String>? =
        if (isFile(dir)) File(dir).list()?.filterNot { it.startsWith(".") }?.sorted()?.toTypedArray() else ctx.assets.list(dir)

    fun open(ctx: Context, path: String): InputStream = if (isFile(path)) File(path).inputStream() else ctx.assets.open(path)

    fun exists(ctx: Context, path: String): Boolean = if (isFile(path)) File(path).exists() else existsInAssets(ctx, path)

    private fun existsInAssets(ctx: Context, path: String) = runCatching { ctx.assets.open(path).close(); true }.getOrDefault(false)
}

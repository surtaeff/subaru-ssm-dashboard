package kg.forester.sg.ui

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.ArrowUp
import com.composables.icons.lucide.ExternalLink
import com.composables.icons.lucide.FileText
import com.composables.icons.lucide.Folder
import com.composables.icons.lucide.FolderOpen
import com.composables.icons.lucide.Image
import com.composables.icons.lucide.Lucide
import kg.forester.sg.data.FilePick
import kg.forester.sg.data.I18n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/** The app's own file list, asked for by a [FilePicker]: for a picture first, for a file with no system picker. Shown by [InAppPickHost]. */
object InAppPicks {
    enum class Kind { IMAGE, DOCUMENT }

    /** [other]: opens a system picker over the list, calling its argument when none came up; null when there is none to try. */
    class Request(val kind: Kind, val exts: Set<String>, val other: ((() -> Unit) -> Unit)? = null, val onResult: (Uri?) -> Unit)

    val request = MutableStateFlow<Request?>(null)

    /** [r] on the screen; one still open is closed with nothing chosen. */
    fun open(r: Request) {
        val old = request.value
        request.value = r
        old?.onResult?.invoke(null)
    }

    /** [r] answered with [uri] (null: closed), once. */
    fun finish(r: Request, uri: Uri?) {
        if (request.compareAndSet(r, null)) r.onResult(uri)
    }
}

/** Once at the root of the screen: the app's own picker when one is asked for. */
@Composable
fun InAppPickHost() {
    val r = InAppPicks.request.collectAsState().value ?: return
    key(r) { InAppPickerDialog(r) }
}

/** The permission the list needs to see the files: pictures on Android 13+, the memory before; null when none helps. */
private fun readPermission(kind: InAppPicks.Kind): String? = when {
    Build.VERSION.SDK_INT >= 33 -> if (kind == InAppPicks.Kind.IMAGE) android.Manifest.permission.READ_MEDIA_IMAGES else null
    else -> android.Manifest.permission.READ_EXTERNAL_STORAGE
}

/**
 * Whether the list may read with [perm]: granted, or on Android 14 the pictures the driver chose in the system's dialog
 * («Выбрать фото»: READ_MEDIA_VISUAL_USER_SELECTED alone, MediaStore then lists only those).
 */
internal fun mayRead(sdk: Int, perm: String?, has: (String) -> Boolean): Boolean =
    perm == null || has(perm) ||
        (sdk >= 34 && perm == android.Manifest.permission.READ_MEDIA_IMAGES && has("android.permission.READ_MEDIA_VISUAL_USER_SELECTED"))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InAppPickerDialog(r: InAppPicks.Request) {
    val ctx = LocalContext.current
    val perm = remember(r) { readPermission(r.kind) }
    fun check() = mayRead(Build.VERSION.SDK_INT, perm) { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    var granted by remember { mutableStateOf(check()) }
    // the lists read again on the permission's answer and on coming back to the app (the system's dialog or its
    // settings, where the grant may change with no answer to us): a list read before the grant stayed empty
    var reload by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it || check(); reload++ }
    fun askNow() { if (perm != null) runCatching { ask.launch(perm) }.onFailure { kg.forester.sg.ssm.SsmTrace.log("pick: permission: $it") } }
    LaunchedEffect(Unit) { if (!granted) askNow() }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        var first = true
        val watch = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                // the first resume is the one the dialog opened in
                if (first) first = false else { granted = check(); reload++ }
            }
        }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
    val image = r.kind == InAppPicks.Kind.IMAGE
    var folders by remember { mutableStateOf(!image) }
    var noOther by remember { mutableStateOf(false) }
    CarAlertDialog(
        onDismissRequest = { InAppPicks.finish(r, null) },
        textScrolls = false,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (image) Lucide.Image else Lucide.FolderOpen, null, tint = C.Violet, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                T(if (image) "Выбор картинки" else "Выбор файла", 20.sp, weight = FontWeight.SemiBold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!image) SettingHint("Нет приложения для выбора файлов: выберите здесь")
                else if (noOther) SettingHint("Другое приложение не открылось: выберите здесь")
                if (!granted) Row(verticalAlignment = Alignment.CenterVertically) {
                    T("Нужен доступ к памяти, чтобы показать файлы", 13.sp, C.Orange, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Chip("Разрешить", false, { askNow() })
                }
                if (image) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Галерея", !folders, { folders = false }, Lucide.Image)
                    Chip("Папки", folders, { folders = true }, Lucide.Folder)
                    val other = r.other
                    if (other != null && !noOther) Chip("Другое приложение…", false, { other { noOther = true } }, Lucide.ExternalLink)
                }
                if (folders) FolderList(r, granted, reload) else Gallery(r, granted, reload)
            }
        },
        confirmButton = { androidx.compose.material3.TextButton({ InAppPicks.finish(r, null) }) { Text("Отмена", color = C.Sub) } },
        containerColor = C.Card,
    )
}

private val LIST_MAX = 460.dp

/** Reads of the gallery before it counts as empty: a failed query (see [pictures]) is tried again a second later. */
private const val PICTURE_TRIES = 3

/** [read] up to [tries] times while it fails (null), a second apart; empty after the last failure. */
internal suspend fun <T> readPictures(tries: Int, gapMs: Long = 1000L, read: suspend () -> List<T>?): List<T> {
    repeat(tries) { i ->
        read()?.let { return it }
        if (i < tries - 1) kotlinx.coroutines.delay(gapMs)
    }
    return emptyList()
}

// ---- the gallery: MediaStore's pictures, newest first ----

private class Picture(val id: Long, val uri: Uri, val name: String)

/**
 * At most [max] of the pictures MediaStore knows, newest first; empty without the permission, null when the query
 * failed (a MediaProvider just started throws «Volume external_primary not found» until it has the volume). Slow: off
 * the main thread.
 */
private fun pictures(ctx: Context, max: Int = 600): List<Picture>? = runCatching {
    val base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val cols = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME)
    ctx.contentResolver.query(base, cols, null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { c ->
        val out = ArrayList<Picture>()
        while (out.size < max && c.moveToNext()) {
            val id = c.getLong(0)
            out += Picture(id, android.content.ContentUris.withAppendedId(base, id), c.getString(1).orEmpty())
        }
        out
    }.orEmpty()
}.onFailure { kg.forester.sg.ssm.SsmTrace.log("pick: gallery: $it") }.getOrNull()

/** A small copy of [p] for the grid. Slow: off the main thread. */
@Suppress("DEPRECATION")
private fun thumb(ctx: Context, p: Picture): ImageBitmap? = runCatching {
    val cr = ctx.contentResolver
    val bmp = if (Build.VERSION.SDK_INT >= 29) cr.loadThumbnail(p.uri, android.util.Size(240, 240), null)
    else MediaStore.Images.Thumbnails.getThumbnail(cr, p.id, MediaStore.Images.Thumbnails.MINI_KIND, null) ?: decodeSmall(ctx, p.uri)
    bmp?.asImageBitmap()
}.getOrNull()

/** [uri] read at about 240 px: a picture with no thumbnail of its own (old Android). */
private fun decodeSmall(ctx: Context, uri: Uri): android.graphics.Bitmap? {
    val cr = ctx.contentResolver
    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    cr.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
    var sample = 1
    while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= 240) sample *= 2
    return cr.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) }
}

@Composable
private fun Gallery(r: InAppPicks.Request, granted: Boolean, reload: Int) {
    val ctx = LocalContext.current
    // MediaStore's changes while the list is open (a picture saved or scanned after it was read): read again
    var changes by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val cr = ctx.applicationContext.contentResolver
        val obs = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { changes++ }
        }
        runCatching { cr.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, obs) }
        onDispose { runCatching { cr.unregisterContentObserver(obs) } }
    }
    val list by produceState<List<Picture>?>(null, granted, reload, changes) {
        // a scan's burst of changes: one read after it settles (a new key cancels this one)
        if (changes > 0) kotlinx.coroutines.delay(400)
        value = readPictures(PICTURE_TRIES) { withContext(Dispatchers.IO) { pictures(ctx.applicationContext) } }
    }
    val cache = remember { android.util.LruCache<Long, ImageBitmap>(90) }
    val l = list
    when {
        l == null -> T("Читаю…", 13.sp, C.Sub)
        l.isEmpty() -> T("Картинок не найдено. Посмотрите в «Папки»", 13.sp, C.Sub)
        else -> LazyVerticalGrid(GridCells.Adaptive(116.dp), Modifier.fillMaxWidth().heightIn(max = LIST_MAX),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(l, key = { it.id }) { p ->
                val bmp by produceState<ImageBitmap?>(cache.get(p.id), p.id) {
                    if (value == null) value = withContext(Dispatchers.IO) { thumb(ctx.applicationContext, p) }?.also { cache.put(p.id, it) }
                }
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(C.CardHi)
                    .clickable { InAppPicks.finish(r, p.uri) }, contentAlignment = Alignment.Center) {
                    val b = bmp
                    if (b != null) Image(b, p.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Icon(Lucide.Image, null, tint = C.Sub, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

// ---- the folders: the memory's usual ones, USB sticks and cards ----

/** The volumes a head unit may have besides its own memory. Slow: off the main thread. */
@Suppress("DEPRECATION")
private fun deviceRoots(ctx: Context): List<FilePick.Root> {
    val main = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
    val vols = ArrayList<File>()
    runCatching { ctx.getExternalFilesDirs(null).filterNotNull().mapNotNull { FilePick.volumeRoot(it.absolutePath) }.forEach { vols += File(it) } }
    if (Build.VERSION.SDK_INT >= 24) runCatching {
        val sm = ctx.getSystemService(android.os.storage.StorageManager::class.java)
        for (v in sm.storageVolumes) {
            val dir = if (Build.VERSION.SDK_INT >= 30) v.directory
            else runCatching { v.javaClass.getMethod("getPath").invoke(v) as? String }.getOrNull()?.let(::File)
            if (dir != null) vols += dir
        }
    }
    // head units mount USB sticks in their own places
    for (p in listOf("/storage", "/mnt/usb_storage", "/mnt/media_rw", "/mnt/usbhost", "/mnt/udisk")) {
        runCatching { File(p).listFiles() }.getOrNull()?.filter { it.name != "emulated" && it.name != "self" }?.forEach { vols += it }
    }
    for (p in listOf("/mnt/usb", "/mnt/sdcard2", "/mnt/external_sd", "/mnt/extsd")) vols += File(p)
    return FilePick.roots(main, vols)
}

private val DATE = java.text.SimpleDateFormat("dd.MM.yy HH:mm", java.util.Locale.US)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderList(r: InAppPicks.Request, granted: Boolean, reload: Int) {
    val ctx = LocalContext.current
    val roots by produceState<List<FilePick.Root>?>(null, granted, reload) { value = withContext(Dispatchers.IO) { deviceRoots(ctx.applicationContext) } }
    var root by remember { mutableStateOf<FilePick.Root?>(null) }
    var dir by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(roots) { if (root == null) roots?.firstOrNull()?.let { root = it; dir = it.dir } }
    val rs = roots
    if (rs == null) { T("Читаю…", 13.sp, C.Sub); return }
    if (rs.isEmpty()) { T("Нет доступных папок", 13.sp, C.Sub); return }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rs.forEach { x -> Chip(x.title, root == x, { root = x; dir = x.dir }) }
    }
    // a file saved as «name.xml.txt» or with no extension: all of them on a tap
    var all by remember { mutableStateOf(false) }
    if (r.kind == InAppPicks.Kind.DOCUMENT && r.exts.isNotEmpty()) Chip("Все файлы", all, { all = !all })
    val exts = if (all) emptySet() else r.exts
    val d = dir ?: return
    val entries by produceState<List<FilePick.Entry>?>(null, d, granted, exts, reload) { value = withContext(Dispatchers.IO) { FilePick.list(d, exts) } }
    val top = root?.dir
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (top != null && d.absolutePath != top.absolutePath) {
            Icon(Lucide.ArrowUp, "Вверх", tint = C.Violet, modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp))
                .clickable { dir = d.parentFile ?: top }.padding(6.dp))
            Spacer(Modifier.width(6.dp))
        }
        T(I18n.raw(d.absolutePath), 12.sp, C.Sub, maxLines = 2)
    }
    val es = entries
    when {
        es == null -> T("Читаю…", 13.sp, C.Sub)
        es.isEmpty() -> T(if (exts.isEmpty()) "Папка пуста" else "Нет подходящих файлов (${exts.sorted().joinToString(", ") { ".$it" }})", 13.sp, C.Sub)
        else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = LIST_MAX)) {
            items(es, key = { it.file.absolutePath }) { e ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                    if (e.dir) dir = e.file else InAppPicks.finish(r, fileUri(ctx, e.file))
                }.padding(horizontal = 6.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val icon = when {
                        e.dir -> Lucide.Folder
                        FilePick.ext(e.name) in FilePick.IMAGE_EXTS -> Lucide.Image
                        else -> Lucide.FileText
                    }
                    Icon(icon, null, tint = if (e.dir) C.Violet else C.Sub, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    T(I18n.raw(e.name), 15.sp, maxLines = 1, modifier = Modifier.weight(1f))
                    if (!e.dir) T(fileSize(e.size) + " · " + DATE.format(java.util.Date(e.modified)), 12.sp, C.Sub)
                }
            }
        }
    }
}

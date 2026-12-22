package kg.forester.sg.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kg.forester.sg.data.FilePick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Every file the app opens or saves through another app goes through here: a head unit with no gallery or «Файлы» app
 * gets the next system picker, then the app's own list ([InAppPickHost]); a save with no picker lands in
 * Download/CarPulse. A picker that started but never showed counts as none (FilePick.Chain). Whatever is chosen comes to
 * the one callback as a Uri contentResolver can open, null when nothing.
 */
class FilePicker internal constructor(
    private val app: Context,
    private val scope: CoroutineScope,
    // the latest callback: the screen that asked may have been composed again meanwhile
    private val result: State<(Uri?) -> Unit>,
) {
    /** One pick through the system's pickers: [answer] gets what was chosen, [none] runs when no picker came up. */
    private class Run(val chain: FilePick.Chain<FilePick.Step>, val answer: (Uri?) -> Unit, val none: () -> Unit)

    /** Used in turn, so a late answer of a picker given up is not taken for the next one's. */
    internal var launchers: List<ActivityResultLauncher<Intent>> = emptyList()
    private var turn = 0
    private var run: Run? = null
    /** Its step came back at once: the next is launched when the app is resumed, as only then a new pause can be told. */
    private var waiting: Run? = null

    /**
     * A picture: the app's own list, which works on every unit, with the system's pickers behind «Другое приложение…».
     * The list stays open under them, so coming back with nothing (or a stub that shows nothing) loses nothing.
     */
    fun pickImage() {
        val steps = FilePick.imageSteps(Build.VERSION.SDK_INT)
        lateinit var r: InAppPicks.Request
        val other: ((() -> Unit) -> Unit)? = if (!FilePick.anyAlive(steps, FilePick.dead, FilePick::key)) null
        else { none -> start(steps, { uri -> if (uri != null) InAppPicks.finish(r, uri) }, none) }
        r = InAppPicks.Request(InAppPicks.Kind.IMAGE, FilePick.IMAGE_EXTS, other) { uri ->
            run?.chain?.finish()
            result.value(uri)
        }
        InAppPicks.open(r)
    }

    /** A file of [mimes]; the app's own list shows files of [exts] (lower case, no dot; empty: any). */
    fun open(mimes: Array<String>, exts: Set<String> = emptySet()) =
        start(FilePick.documentSteps(mimes.toList()), { result.value(it) }) {
            log("no system picker, own list")
            InAppPicks.open(InAppPicks.Request(InAppPicks.Kind.DOCUMENT, exts) { result.value(it) })
        }

    /** A new file [name] of [mime]: where the system picker says, or Download/CarPulse when there is none. */
    fun save(mime: String, name: String) = start(FilePick.saveSteps(mime, name), { result.value(it) }) {
        scope.launch {
            val saved = withContext(Dispatchers.IO) { saveFallback(app, mime, name) }
            toast(app, if (saved != null) "Нет приложения для выбора папки. Файл: ${saved.second}" else "Не удалось сохранить: нет доступа к памяти")
            result.value(saved?.first)
        }
    }

    private fun start(steps: List<FilePick.Step>, answer: (Uri?) -> Unit, none: () -> Unit) {
        if (run?.chain?.trying == true) return  // a second tap while the first picker is still coming up
        val r = Run(FilePick.Chain(steps, FilePick.dead, FilePick::key), answer, none)
        run = r
        next(r)
    }

    private fun next(r: Run) {
        val step = r.chain.next(now(),
            launch = { s -> (turn++ % launchers.size).also { launchers[it].launch(intentOf(s)) } },
            skipped = { s, e -> log("$s not started: ${e.javaClass.simpleName}") },
            known = { log("$it did not show before, passed") },
        )
        if (step == null) { r.none(); return }
        log("started $step")
        val id = r.chain.launchId
        scope.launch {
            delay(FilePick.SHOW_MS)
            if (run === r && r.chain.timeout(id)) {
                log("$step did not show in ${FilePick.SHOW_MS} ms, next")
                next(r)
            }
        }
    }

    /** The answer of launcher [id]: a file or nothing. */
    internal fun onAnswer(id: Int, uri: Uri?) {
        // the app was restarted under the picker: the pick is not known any more, its answer is still the caller's
        val r = run ?: return result.value(uri)
        val step = r.chain.current
        val ms = r.chain.upFor(now())
        when (r.chain.result(id, now(), uri != null)) {
            FilePick.Verdict.ANSWER -> { log("$step: ${if (uri != null) "a file" else "nothing chosen"} ($ms ms)"); r.answer(uri) }
            FilePick.Verdict.NEXT -> { log("$step came back at once ($ms ms), next"); waiting = r }
            FilePick.Verdict.IGNORE -> log("a late answer dropped")
        }
    }

    /** The activity's own life: whether a picker came over it. */
    internal fun onLife(e: Lifecycle.Event) {
        when (e) {
            Lifecycle.Event.ON_PAUSE -> run?.chain?.paused()
            Lifecycle.Event.ON_STOP -> run?.chain?.stopped()
            Lifecycle.Event.ON_RESUME -> { val r = waiting; waiting = null; if (r != null && r === run) next(r) }
            else -> {}
        }
    }

    private fun now() = android.os.SystemClock.elapsedRealtime()

    private fun log(s: String) = kg.forester.sg.ssm.SsmTrace.log("pick: $s")
}

/** More than the steps of one pick ([FilePick.imageSteps]). */
private const val LAUNCHERS = 6

/** A [FilePicker] whose choice goes to [onResult] (null: nothing chosen). */
@Composable
fun rememberFilePicker(onResult: (Uri?) -> Unit): FilePicker {
    val ctx = LocalContext.current
    val cb = rememberUpdatedState(onResult)
    val scope = rememberCoroutineScope()
    val picker = remember { FilePicker(ctx.applicationContext, scope, cb) }
    val launchers = List(LAUNCHERS) { i ->
        key(i) {
            rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
                val d = r.data
                picker.onAnswer(i, if (r.resultCode == Activity.RESULT_OK) d?.data ?: d?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri else null)
            }
        }
    }
    SideEffect { picker.launchers = launchers }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val watch = LifecycleEventObserver { _, e -> picker.onLife(e) }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
    return picker
}

private fun intentOf(step: FilePick.Step): Intent = when (step) {
    is FilePick.Step.GetContent -> Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).apply {
        if (step.mimes.size == 1) type = step.mimes[0]
        else { type = FilePick.ANY; putExtra(Intent.EXTRA_MIME_TYPES, step.mimes.toTypedArray()) }
    }
    // as androidx's OpenDocument: any type, the wanted ones as extras
    is FilePick.Step.OpenDocument -> Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        .setType(FilePick.ANY).putExtra(Intent.EXTRA_MIME_TYPES, step.mimes.toTypedArray())
    FilePick.Step.PickImage -> Intent(Intent.ACTION_PICK).setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
    FilePick.Step.PhotoPicker ->
        if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES) else throw android.content.ActivityNotFoundException("photo picker: Android 13+")
    is FilePick.Step.CreateDocument -> Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        .setType(step.mime).putExtra(Intent.EXTRA_TITLE, step.name)
}

private fun toast(ctx: Context, text: String) =
    android.widget.Toast.makeText(ctx, kg.forester.sg.data.tr(text), android.widget.Toast.LENGTH_LONG).show()

/** Our own file as a Uri contentResolver opens (FileProvider: the name and the size come with it). */
internal fun fileUri(ctx: Context, f: File): Uri =
    runCatching { androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f) }.getOrElse { Uri.fromFile(f) }

/**
 * A new empty file [name] for a save with no picker, and where it is in words. Android 10+: Download/CarPulse through
 * MediaStore (no permission). Older: the same folder with the storage permission, else the app's own folder on the
 * memory, which a file manager and a USB cable see too. Slow: off the main thread.
 */
@Suppress("DEPRECATION")
private fun saveFallback(ctx: Context, mime: String, name: String): Pair<Uri, String>? {
    val safe = FilePick.safeName(name)
    if (Build.VERSION.SDK_INT >= 29) runCatching { return saveToDownloads(ctx, mime, safe) }
        .onFailure { kg.forester.sg.ssm.SsmTrace.log("pick: save to Downloads: $it") }
    val canWrite = Build.VERSION.SDK_INT >= 29 ||
        ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    val dirs = listOfNotNull(
        if (canWrite && Build.VERSION.SDK_INT < 29) File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CarPulse") else null,
        ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
    )
    for (dir in dirs) runCatching {
        dir.mkdirs()
        val f = FilePick.freeName(dir, safe)
        check(f.createNewFile())
        return fileUri(ctx, f) to f.absolutePath
    }.onFailure { kg.forester.sg.ssm.SsmTrace.log("pick: save to $dir: $it") }
    return null
}

@androidx.annotation.RequiresApi(29)
private fun saveToDownloads(ctx: Context, mime: String, name: String): Pair<Uri, String> {
    val cr = ctx.contentResolver
    val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name)
        put(MediaStore.Downloads.MIME_TYPE, mime)
        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/CarPulse")
    }) ?: error("insert")
    // MediaStore renames a taken name («name (1).zip»): the one it chose
    val real = cr.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: name
    return uri to "Download/CarPulse/$real"
}

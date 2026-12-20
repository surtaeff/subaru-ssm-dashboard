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
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import kg.forester.sg.data.FilePick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Every file the app opens or saves through another app goes through here: a head unit with no gallery or «Файлы» app
 * gets the next system picker, then the app's own list ([InAppPickHost]); a save with no picker lands in
 * Download/CarPulse. Whatever is chosen comes to the one callback as a Uri contentResolver can open, null when nothing.
 */
class FilePicker internal constructor(
    private val ctx: Context,
    private val launcher: ActivityResultLauncher<Intent>,
    private val scope: CoroutineScope,
    private val result: State<(Uri?) -> Unit>,
) {
    /** A picture from the gallery (or any app that gives one). */
    fun pickImage() = open(FilePick.imageSteps(Build.VERSION.SDK_INT), InAppPicks.Kind.IMAGE, FilePick.IMAGE_EXTS)

    /** A file of [mimes]; the app's own list shows files of [exts] (lower case, no dot; empty: any). */
    fun open(mimes: Array<String>, exts: Set<String> = emptySet()) =
        open(FilePick.documentSteps(mimes.toList()), InAppPicks.Kind.DOCUMENT, exts)

    /** A new file [name] of [mime]: where the system picker says, or Download/CarPulse when there is none. */
    fun save(mime: String, name: String) {
        if (FilePick.launchFirst(FilePick.saveSteps(mime, name), { launcher.launch(intentOf(it)) }, ::skipped) != null) return
        val app = ctx.applicationContext
        scope.launch {
            val saved = withContext(Dispatchers.IO) { saveFallback(app, mime, name) }
            toast(app, if (saved != null) "Нет приложения для выбора папки. Файл: ${saved.second}" else "Не удалось сохранить: нет доступа к памяти")
            result.value(saved?.first)
        }
    }

    private fun open(steps: List<FilePick.Step>, kind: InAppPicks.Kind, exts: Set<String>) {
        if (FilePick.launchFirst(steps, { launcher.launch(intentOf(it)) }, ::skipped) != null) return
        kg.forester.sg.ssm.SsmTrace.log("pick: no system picker, own list ($kind)")
        // the latest callback: the screen that asked may have been composed again meanwhile
        InAppPicks.open(InAppPicks.Request(kind, exts) { result.value(it) })
    }

    private fun skipped(step: FilePick.Step, e: Throwable) {
        kg.forester.sg.ssm.SsmTrace.log("pick: $step not started: ${e.javaClass.simpleName}")
    }
}

/** A [FilePicker] whose choice goes to [onResult] (null: nothing chosen). */
@Composable
fun rememberFilePicker(onResult: (Uri?) -> Unit): FilePicker {
    val ctx = LocalContext.current
    val cb = rememberUpdatedState(onResult)
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        cb.value(if (r.resultCode == Activity.RESULT_OK) d?.data ?: d?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri else null)
    }
    return remember(ctx, launcher, scope) { FilePicker(ctx, launcher, scope, cb) }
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

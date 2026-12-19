package kg.forester.sg.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.composables.icons.lucide.ClipboardPaste
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.FileText
import com.composables.icons.lucide.FolderOpen
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Send
import kg.forester.sg.data.PresetFile
import kg.forester.sg.data.SharedImport
import kg.forester.sg.data.ThemeCode
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A theme as a QR, as text for a messenger, as a .cptheme file with its picture. */
@Composable
fun ThemeShareDialog(t: ThemeSpec, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val code = remember(t) { ThemeCode.encode(t) }
    val text = remember(t) { tr("Тема CarPulse «${t.name}»:") + "\n" + code }
    val qrDp = if (LocalCar.current.small) 240.dp else 280.dp
    val px = with(LocalDensity.current) { qrDp.roundToPx() }
    val qr = remember(code, px) { qrBitmap(code, px)?.asImageBitmap() }
    var copied by remember { mutableStateOf(false) }
    var packing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val shape = RoundedCornerShape(Ui.rL)
    CarDialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Row(
            Modifier.clip(shape).background(C.Sheet).border(1.dp, Ui.hair(onSheet = true), shape).padding(Ui.sheetPad),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // the quiet zone a camera needs round the code
                Box(Modifier.clip(RoundedCornerShape(Ui.rS)).background(Color.White).padding(14.dp)) {
                    if (qr != null) Image(qr, "QR", Modifier.size(qrDp), filterQuality = FilterQuality.None)
                    else Box(Modifier.size(qrDp))
                }
            }
            Column(Modifier.widthIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                T("Поделиться темой", 22.sp, weight = FontWeight.SemiBold)
                T("«${t.name}»", 18.sp, maxLines = 1)
                T("Отсканируйте телефоном или отправьте код в Telegram или WhatsApp. На другой магнитоле: «Тема и цвет» → «Импорт».", 16.sp, C.Sub)
                PageButton("Отправить код", Lucide.Send, ButtonKind.FILLED, Modifier.fillMaxWidth()) { sendText(ctx, text) }
                PageButton(if (packing) "Собираю файл…" else "Файлом .cptheme", Lucide.FileText, ButtonKind.TONAL, Modifier.fillMaxWidth()) {
                    if (!packing) {
                        packing = true
                        scope.launch {
                            withContext(Dispatchers.IO) { sendFile(ctx.applicationContext, t) }
                            packing = false
                        }
                    }
                }
                if (t.files.isNotEmpty()) T("Своя картинка фона едет только файлом: в коде и QR её нет", 15.sp, C.Warn)
                PageButton(if (copied) "Скопировано" else "Скопировать код", Lucide.Copy, ButtonKind.TONAL, Modifier.fillMaxWidth()) {
                    clip.setText(AnnotatedString(text)); copied = true
                }
                PageButton("Закрыть", null, ButtonKind.GHOST, Modifier.fillMaxWidth(), onClick = onClose)
            }
        }
    }
}

private fun sendText(ctx: Context, text: String) {
    runCatching {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), tr("Отправить тему"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** The theme as a .cptheme: its code, and the picture of its first screen with one. Slow: off the main thread. */
private fun sendFile(ctx: Context, t: ThemeSpec) {
    runCatching {
        val picture = t.files.firstOrNull()?.let { Wallpapers.exportBytes(ctx, it) }
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val safe = t.name.map { if (it.isLetterOrDigit() || it == ' ' || it == '-') it else '_' }.joinToString("").trim().ifEmpty { "theme" }
        val f = File(dir, "$safe.${ThemeCode.FILE_EXT}").also { it.writeText(ThemeCode.file(t, picture)) }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/octet-stream")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), tr("Отправить тему"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * A theme from a code or a .cptheme: pasted, from the clipboard or a file; shown by name before anything changes, then
 * opened in the editor as a new theme (nothing is kept until «Сохранить» there). [initial]: what the presets window's
 * «Импорт» was given and found to be a theme (SharedImport), a code or a whole file.
 */
@Composable
fun ThemeImportDialog(initial: String? = null, onPreset: ((String) -> Unit)? = null, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val fromClip = remember { runCatching { clip.getText()?.text }.getOrNull()?.takeIf { ThemeCode.isTheme(it) } }
    // a file with its picture is read as a file, a code as a code
    val given = remember { initial?.let { if (PresetFile.IMAGE_PREFIX in it) ThemeCode.readFile(it) else null } }
    // the cursor after the text: a code begun in the presets window goes on at its end
    val start = remember { initial?.let { PresetFile.read(it).text } ?: fromClip ?: "" }
    var field by remember { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    val text = field.text
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // handed over mid-typing (a code begun there, not whole yet): the typing goes on here; a whole code or a file
        // doesn't bring the keyboard up
        if (initial != null && given == null && ThemeCode.decode(start) !is ThemeCode.Decoded.Ok) {
            delay(60)
            runCatching { focus.requestFocus() }
        }
    }
    var fromFile by remember { mutableStateOf(given) }
    var note by remember { mutableStateOf(if (given?.pictureDamaged == true) "Картинка фона в файле повреждена: тема встанет без неё" else "") }
    // a preset's code or file brought here: it has its own «Импорт», in «Пресеты», which it is handed to
    var presetFile by remember { mutableStateOf(false) }
    var presetRaw by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val open = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val read = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)?.use { s ->
                        val buf = ByteArray(PresetFile.MAX_FILE)
                        var n = 0
                        while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                        String(buf, 0, n, Charsets.UTF_8).let { raw -> raw to ThemeCode.readFile(raw) }
                    }
                }.getOrNull()
            }?.let { (raw, theme) ->
                presetFile = theme == null && SharedImport.kind(raw) == SharedImport.Kind.PRESET
                presetRaw = raw.takeIf { presetFile }
                theme
            }
            fromFile = read
            note = when {
                read == null && presetFile -> "Это файл пресета экрана: откройте его в «Пресеты» → «Импорт» на нужном экране"
                read == null -> "В файле нет темы CarPulse"
                read.pictureDamaged -> "Картинка фона в файле повреждена: тема встанет без неё"
                else -> ""
            }
        }
    }
    val decoded = remember(text) { if (text.isBlank()) null else ThemeCode.decode(text) }
    // a whole preset code typed or pasted, or a preset file opened: on to the presets window's «Импорт» with it
    val presetCode = remember(text) { text.takeIf { presetCodeWhole(it) } }
    LaunchedEffect(presetCode, presetRaw) {
        val given = presetRaw ?: presetCode ?: return@LaunchedEffect
        // [onPreset]: opened from the presets window, back there; else that window opens with it
        if (onPreset != null) onPreset(given) else { onClose(); openPresetImport(given) }
    }
    val theme = fromFile?.theme ?: (decoded as? ThemeCode.Decoded.Ok)?.theme
    val shape = RoundedCornerShape(Ui.rL)
    CarDialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.widthIn(max = 720.dp).clip(shape).background(C.Sheet).border(1.dp, Ui.hair(onSheet = true), shape).padding(Ui.sheetPad).cueScroll(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            T("Импорт темы", 22.sp, weight = FontWeight.SemiBold)
            androidx.compose.material3.OutlinedTextField(
                value = field, onValueChange = { field = it; fromFile = null }, maxLines = 3, label = { FieldLabel("Код темы (CPT1:…)") },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedTextColor = C.Text, unfocusedTextColor = C.Text, focusedBorderColor = C.Purple, unfocusedBorderColor = C.Border,
                ),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PageButton("Вставить из буфера", Lucide.ClipboardPaste, ButtonKind.TONAL) {
                    runCatching { clip.getText()?.text }.getOrNull()?.let { field = TextFieldValue(it, TextRange(it.length)); fromFile = null }
                }
                PageButton("Открыть файл", Lucide.FolderOpen, ButtonKind.TONAL) { runCatching { open.launch(arrayOf("*/*")) } }
            }
            if (note.isNotEmpty()) T(note, 15.sp, C.Warn)
            when {
                theme != null -> {
                    T("Тема «${theme.name}»", 18.sp, weight = FontWeight.SemiBold)
                    T("Откроется в конструкторе: посмотрите и сохраните, если нравится", 15.sp, C.Sub)
                }
                fromFile != null -> {}
                decoded == null -> T("Вставьте код, который вам прислали, или откройте файл .cptheme", 15.sp, C.Sub)
                decoded == ThemeCode.Decoded.NoCode && SharedImport.kind(text) == SharedImport.Kind.PRESET ->
                    T("Это код пресета экрана: откройте «Пресеты» → «Импорт» на нужном экране", 15.sp, C.Warn)
                decoded == ThemeCode.Decoded.NoCode -> T("Здесь нет кода темы: он начинается с CPT1:", 15.sp, C.Warn)
                else -> T("Код повреждён или обрезан", 15.sp, C.Warn)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                PageButton("Отмена", null, ButtonKind.GHOST, onClick = onClose)
                PageButton("Открыть в конструкторе", null, ButtonKind.FILLED, enabled = theme != null) {
                    val t = theme ?: return@PageButton
                    val f = fromFile
                    val bytes = f?.picture
                    if (bytes == null) { ThemeEditor.open(if (f != null) ThemeCode.withPicture(t, null) else t, isNew = true); onClose(); return@PageButton }
                    scope.launch {
                        val name = withContext(Dispatchers.IO) { Wallpapers.importBytes(ctx.applicationContext, bytes) }
                        ThemeEditor.open(ThemeCode.withPicture(t, name), isNew = true)
                        onClose()
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}

/** A whole preset code in [text]: the theme's import hands it on (a damaged one stays here and says what it is). */
internal fun presetCodeWhole(text: String): Boolean =
    SharedImport.kind(text) == SharedImport.Kind.PRESET && kg.forester.sg.data.PresetCodec.decode(PresetFile.read(text).text) is kg.forester.sg.data.PresetCodec.Decoded.Ok

/** A preset's code or file for the presets window's «Импорт», picked up when it opens ([presetsAsked]). */
internal val presetImportAsked = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

/** The presets window over the screen the preset in [text] is for (the home screen when it doesn't say), its «Импорт» open with it. */
fun openPresetImport(text: String) {
    val board = (kg.forester.sg.data.PresetCodec.decode(PresetFile.read(text).text) as? kg.forester.sg.data.PresetCodec.Decoded.Ok)?.raw?.board
        ?.takeIf { it in presetBoards() } ?: "homeTiles"
    presetImportAsked.value = text
    kg.forester.sg.data.Repo.openScreen.value = System.nanoTime() to boardScreen(board)
    presetsAsked.value = board
}

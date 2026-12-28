@file:OptIn(ExperimentalLayoutApi::class)

package kg.forester.sg.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import kg.forester.sg.data.Repo
import kg.forester.sg.rom.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * «Прошивки» (add-on, experimental, off by default): opens a ROM file with the driver's ECUFlash definitions, edits its
 * tables and saves a new file. It never writes to the ECU: the app has no such command at all.
 */

private const val WARNING = "Это экспериментальный редактор файлов прошивки. Приложение не пишет в блок двигателя: готовый файл заливают " +
    "отдельной программой, например ECUFlash, под вашу ответственность."

private fun nameOf(ctx: android.content.Context, uri: android.net.Uri): String = runCatching {
    ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
}.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "rom.bin"

/** [job] on the picked file; what the system will not open is said, not thrown. */
private fun <R> stream(ctx: android.content.Context, uri: android.net.Uri, job: (java.io.InputStream) -> Pair<R?, String?>): Pair<R?, String?> =
    runCatching { ctx.contentResolver.openInputStream(uri) }.getOrNull()?.let(job) ?: (null to "файл не читается")

/** Writes [f] where the driver chose and reads it back: a half-written ROM on a stick must not pass for a good one. */
private fun export(ctx: android.content.Context, f: File, to: android.net.Uri): String = runCatching {
    val b = f.readBytes()
    ctx.contentResolver.openOutputStream(to, "wt")!!.use { it.write(b) }
    if (ctx.contentResolver.openInputStream(to)!!.use { it.readBytes() }.contentEquals(b)) "Файл ${f.name} выгружен и сверен" else "Файл записался с ошибкой, выгрузите его ещё раз"
}.getOrElse { kg.forester.sg.ssm.SsmTrace.log("rom export: $it"); "Не удалось записать файл" }

@Composable
fun RomScreen() {
    var agreed by remember { mutableStateOf(Repo.settings.romAgreed) }
    val open by RomWork.open.collectAsState()
    val o = open
    when {
        !agreed -> RomWarning { Repo.settings.romAgreed = true; agreed = true }
        o == null -> RomHome()
        else -> key(o) { RomEditor(o) }
    }
}

@Composable
private fun RomWarning(onAgree: () -> Unit) {
    Panel(Modifier.fillMaxSize()) {
        PanelTitle(Lucide.TriangleAlert, "Редактор прошивок: эксперимент")
        Spacer(Modifier.height(10.dp))
        Column(Modifier.weight(1f).cueScroll(null), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            T(WARNING, 16.sp)
            T("Ошибка в таблице наддува, топлива или зажигания может разрушить двигатель, а повреждённый образ оставит машину без запуска.", 16.sp, C.Orange)
            T("Проверено только на искусственных образах. На настоящей прошивке и на машине редактор ещё не пробовали.", 16.sp, C.Orange)
            T("Сохраните заводскую прошивку отдельно. Перед заливкой откройте новый файл в ECUFlash и сверьте таблицы и контрольную сумму.", 16.sp)
            T("Исходный файл не меняется: правки всегда сохраняются в новый.", 16.sp)
        }
        Spacer(Modifier.height(10.dp))
        ActionButton("Понимаю риск, открыть редактор", true, onClick = onAgree)
    }
}

// ---- the list of ROMs and definitions

@Composable
private fun RomHome() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var again by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    var roms by remember { mutableStateOf<List<File>>(emptyList()) }
    var defs by remember { mutableIntStateOf(0) }
    var toDelete by remember { mutableStateOf<File?>(null) }
    var toExport by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(again) { withContext(Dispatchers.IO) { RomStore.of(ctx).let { it.list() to it.defCount() } }.let { (r, d) -> roms = r; defs = d } }
    fun work(job: suspend () -> String?) {
        if (busy) return
        busy = true; said = null
        scope.launch { try { said = withContext(Dispatchers.IO) { job() } } finally { busy = false; again++ } }
    }
    val pickRom = rememberFilePicker { uri -> if (uri != null) work { nameOf(ctx, uri).let { n -> stream(ctx, uri) { RomStore.of(ctx).importRom(it, n) }.let { (f, why) -> if (f != null) "Добавлена прошивка ${f.name}" else "Не добавлено: $why" } } } }
    val pickDefs = rememberFilePicker { uri -> if (uri != null) work { stream(ctx, uri) { RomStore.of(ctx).importDefs(it, nameOf(ctx, uri)) }.let { (n, why) -> if (n != null && n > 0) "Загружено описаний: $n" else "Не загружено: $why" } } }
    val pickPlace = rememberFilePicker { uri -> val f = toExport; if (uri != null && f != null) work { export(ctx, f, uri) } }

    Panel(Modifier.fillMaxSize()) {
        PanelTitle(Lucide.FileCog, "Прошивки")
        T(WARNING, 13.sp, C.Orange, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Добавить прошивку", false, { pickRom.open(arrayOf("application/octet-stream", "*/*"), setOf("bin", "hex", "rom")) }, Lucide.FilePlus)
            Chip("Добавить описания", false, { pickDefs.open(arrayOf("text/xml", "application/xml", "application/zip", "*/*"), setOf("xml", "zip")) }, Lucide.FileText)
        }
        T(if (defs == 0) "Описаний таблиц нет. Нужны файлы ECUFlash (.xml) для вашей прошивки вместе с базовым или архив .zip с ними." else "Описаний таблиц: $defs",
            13.sp, C.Sub, modifier = Modifier.padding(vertical = 8.dp))
        if (busy) T("Читаю файлы…", 14.sp, C.Sub) else said?.let { T(it, 14.sp, C.Text) }
        Spacer(Modifier.height(6.dp))
        if (roms.isEmpty()) T("Прошивок пока нет: добавьте образ .bin, считанный ECUFlash или другой программой.", 14.sp, C.Sub)
        val st = rememberLazyListState()
        LazyColumn(Modifier.weight(1f).scrollCue(st, null), state = st, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(roms, key = { it.name }) { f ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(10.dp)).background(C.idleFill(C.CardHi))
                        .tapClickable { work { RomStore.of(ctx).open(f).let { (o, why) -> if (o != null) { RomWork.open.value = o; null } else "${f.name}: $why" } } }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Lucide.FileCog, null, tint = C.Violet, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    T(f.name, 15.sp, modifier = Modifier.weight(1f), maxLines = 2)
                    T("${f.length() / 1024} КБ", 13.sp, C.Sub)
                    Box(Modifier.size(56.dp).tapClickable { toExport = f; pickPlace.save("application/octet-stream", f.name) }, contentAlignment = Alignment.Center) { Icon(Lucide.Download, "Выгрузить", tint = C.Violet, modifier = Modifier.size(20.dp)) }
                    Box(Modifier.size(56.dp).tapClickable { toDelete = f }, contentAlignment = Alignment.Center) { Icon(Lucide.Trash2, "Удалить", tint = C.Sub, modifier = Modifier.size(20.dp)) }
                }
            }
        }
    }
    toDelete?.let { f ->
        ConfirmDialog("Удалить прошивку?", "${f.name} будет удалён из папки приложения без возможности вернуть.", "Удалить", { work { RomStore.of(ctx).delete(f); null } }, { toDelete = null })
    }
}

// ---- the editor

private enum class Ask { NONE, SAVE, CLOSE, COMPARE }

@Composable
private fun RomEditor(o: RomOpen) {
    val ctx = LocalContext.current
    val s = o.session
    val version by RomWork.version.collectAsState()
    val scope = rememberCoroutineScope()
    var table by remember { mutableStateOf<RomTable?>(null) }
    var query by remember { mutableStateOf("") }
    var onlyChanged by remember { mutableStateOf(false) }
    // three hundred tables in one run are not to be scrolled on the road's edge: the sections open one by one
    var unfolded by remember { mutableStateOf(emptySet<String>()) }
    var ask by remember { mutableStateOf(Ask.NONE) }
    var said by remember { mutableStateOf<String?>(null) }
    var fresh by remember { mutableStateOf<File?>(null) }
    val pickPlace = rememberFilePicker { uri -> val f = fresh; if (uri != null && f != null) scope.launch { said = withContext(Dispatchers.IO) { export(ctx, f, uri) } } }
    var other by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    val sum = s.checksum
    val changed = remember(version) { s.changedTables() }
    val diff by produceState<RomSession.Diff?>(null, version, other) { value = other?.let { withContext(Dispatchers.Default) { s.compare(it.second) } } }
    val ecu by Repo.ecuInit.collectAsState()
    val foreign = ecu?.romId?.uppercase()?.takeIf { s.def.ecuId.isNotEmpty() && it.isNotEmpty() && it != s.def.ecuId }
    val touch: () -> Unit = { RomWork.version.value++ }

    fun close() { if (o.unsaved) ask = Ask.CLOSE else RomWork.open.value = null }
    val size = remember { TableSize() }
    BackHandler { table.let { t -> if (t != null) table = size.home(s, t) else close() } }

    val shown = remember(query, onlyChanged, version, diff) {
        val q = query.trim()
        val base = if (diff != null) diff!!.tables.map { it.first } else if (onlyChanged) changed else s.tables
        base.filter { q.isEmpty() || it.name.contains(q, true) || it.category.contains(q, true) }.sortedWith(compareBy({ it.category.lowercase() }, { it.name.lowercase() }))
    }

    val head: @Composable () -> Unit = {
        val canSave = o.unsaved && sum != RomChecksum.State.UNKNOWN
        PanelTitle(Lucide.FileCog, s.def.internalId) { SmallAction("Закрыть", Lucide.X) { close() } }
        Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallAction("Сравнить", Lucide.GitCompare) { ask = Ask.COMPARE }
            SmallAction("Сохранить", Lucide.Save, if (canSave) C.Violet else C.Sub) { if (canSave) ask = Ask.SAVE }
        }
        T(listOf(s.name, s.def.car).filter(String::isNotEmpty).joinToString(" · "), 13.sp, C.Sub, maxLines = 2)
        T("Эксперимент: файл не проверен на машине", 13.sp, C.Orange)
        when (sum) {
            RomChecksum.State.UNKNOWN -> T("Контрольная сумма этой прошивки неизвестна: только просмотр, сохранить нельзя.", 13.sp, C.Red)
            RomChecksum.State.BAD -> T("У открытого файла контрольная сумма не сходится: возможно, он повреждён или уже изменён. При сохранении она будет исправлена.", 13.sp, C.Orange)
            RomChecksum.State.OFF -> T("Проверка контрольной суммы в этой прошивке отключена.", 13.sp, C.Sub)
            RomChecksum.State.OK -> {}
        }
        if (o.missing.isNotEmpty()) T("Не хватает файла описаний ${o.missing.joinToString(", ")}: часть таблиц не видна.", 13.sp, C.Orange)
        if (foreign != null) T("Это прошивка другого блока: у подключённого ECU $foreign, у файла ${s.def.ecuId}.", 13.sp, C.Orange)
        said?.let { T(it, 13.sp, C.Text) }
        fresh?.let { f -> SmallAction("Выгрузить ${f.name}", Lucide.Download) { pickPlace.save("application/octet-stream", f.name) } }
        other?.let { (n, _) -> Row(verticalAlignment = Alignment.CenterVertically) {
            T(diff?.let { "Отличия от $n: таблиц ${it.tables.size}, байт вне таблиц ${it.elsewhere}" } ?: "Сравниваю…", 13.sp, C.Text, modifier = Modifier.weight(1f))
            SmallAction("Убрать", Lucide.X) { other = null }
        } }
    }

    val finder: @Composable () -> Unit = {
        FormField("Поиск таблицы", query, Modifier.fillMaxWidth()) { query = it }
        if (changed.isNotEmpty() && other == null) Chip("Изменённые: ${changed.size}", onlyChanged, { onlyChanged = !onlyChanged }, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(6.dp))
        if (shown.isEmpty()) T("Ничего не найдено", 14.sp, C.Sub)
    }
    val every = query.isNotBlank() || onlyChanged || diff != null
    val st = rememberLazyListState()
    // [low]: on a short screen what stands above the tables scrolls away with them
    val list: @Composable (Modifier, Boolean) -> Unit = { m, low ->
        Column(m) {
            if (!low) { head(); Spacer(Modifier.height(6.dp)); finder() }
            LazyColumn(Modifier.weight(1f).scrollCue(st, null), state = st) {
                if (low) item(key = "head") { Column { head(); Spacer(Modifier.height(6.dp)); finder() } }
                shown.groupBy { it.category }.forEach { (cat, l) ->
                    val open = every || cat in unfolded
                    item(key = "c:$cat") {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).tapClickable { if (!every) unfolded = if (open) unfolded - cat else unfolded + cat }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(if (open) Lucide.ChevronDown else Lucide.ChevronRight, null, tint = C.Violet, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            T(cat.ifEmpty { "Без раздела" }, 14.sp, C.Violet, FontWeight.SemiBold, Modifier.weight(1f), maxLines = 2)
                            if (!open && l.any { it in changed }) Box(Modifier.padding(end = 8.dp).size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(C.Orange))
                            T("${l.size}", 13.sp, C.Sub)
                        }
                    }
                    if (open) items(l, key = { "t:" + it.name }) { t ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                                .background(if (t === table) C.activeFill(C.Purple.copy(alpha = 0.28f)) else Color.Transparent)
                                .tapClickable { table = t }.padding(start = 24.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            T(t.name, 14.sp, modifier = Modifier.weight(1f), maxLines = 2)
                            if (t in changed) Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(C.Orange))
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        val low = maxHeight < 600.dp
        val t = table
        if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (t == null || !size.alone) Panel(Modifier.width(320.dp).fillMaxHeight(), padding = 12.dp) { list(Modifier.weight(1f), low) }
            Panel(Modifier.weight(1f).fillMaxHeight(), padding = 12.dp) {
                if (t == null) T("Выберите таблицу слева", 16.sp, C.Sub) else key(t) { RomTableView(o, t, version, other?.second, low, size, touch, { table = it }, null) }
            }
        } else Panel(Modifier.fillMaxSize(), padding = 12.dp) {
            if (t == null) list(Modifier.weight(1f), low) else key(t) { RomTableView(o, t, version, other?.second, low, size, touch, { table = it }) { table = null } }
        }
    }

    when (ask) {
        Ask.NONE -> {}
        Ask.CLOSE -> ConfirmDialog("Закрыть без сохранения?", "Несохранённые правки пропадут: таблиц ${changed.size}.", "Закрыть", { RomWork.open.value = null }, { ask = Ask.NONE })
        Ask.SAVE -> {
            val odd = remember(version) { changed.filter { s.odd(it).isNotEmpty() } }
            val mixed = remember(version) { s.disordered() }
            ConfirmDialog("Сохранить в новый файл?",
                "Изменено таблиц: ${changed.size}. " + changed.take(6).joinToString(", ") { it.name } + (if (changed.size > 6) "…" else "") +
                    (if (odd.isEmpty()) "" else "\n\nЗначения за пределами описания: ${odd.joinToString(", ") { it.name }}. Проверьте их ещё раз.") +
                    (if (mixed.isEmpty()) "" else "\n\nЗначения оси идут не по порядку: ${mixed.joinToString(", ") { it.name }}. Блок возьмёт не ту ячейку.") +
                    "\n\nИсходный файл останется прежним, контрольная сумма будет пересчитана. Перед заливкой сверьте файл в ECUFlash.",
                "Сохранить", {
                    scope.launch {
                        val (f, why) = withContext(Dispatchers.IO) { RomStore.of(ctx).save(o) }
                        said = if (f != null) "Сохранено в папку приложения: ${f.name}" else "Не сохранено: $why"
                        if (f != null) fresh = f
                        touch()
                    }
                }, { ask = Ask.NONE }, danger = odd.isNotEmpty() || mixed.isNotEmpty())
        }
        Ask.COMPARE -> {
            val files by produceState<List<File>>(emptyList()) { value = withContext(Dispatchers.IO) { RomStore.of(ctx).list() } }
            CarSheet({ ask = Ask.NONE }, 460.dp, scroll = true) {
                T("С чем сравнить", 18.sp, weight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                files.forEach { f ->
                    T(f.name, 15.sp, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).tapClickable {
                        ask = Ask.NONE
                        scope.launch {
                            val b = withContext(Dispatchers.IO) { runCatching { f.readBytes() }.getOrNull() }
                            val why = if (b == null) "файл не читается" else s.compareProblem(b)
                            if (why != null) said = "Не сравнить с ${f.name}: $why" else { other = f.name to b!!; said = null }
                        }
                    }.padding(vertical = 14.dp))
                }
            }
        }
    }
}

// ---- one table

/** How the table is shown, the same from one table to the next: pinched to [zoom], [whole] on the screen, without the list. */
private class TableSize {
    var zoom by mutableStateOf(1f)
    var whole by mutableStateOf(false)
    var alone by mutableStateOf(false)

    /** What the table has of the screen, in pixels. */
    var room by mutableStateOf(IntSize.Zero)

    /** The table whose axis was opened, to go back to. */
    var from: RomTable? = null
    fun home(s: RomSession, axis: RomTable): RomTable? = s.owners(axis).let { l -> from?.takeIf { it in l } ?: l.firstOrNull() }
}

@Composable
private fun ColumnScope.RomTableView(o: RomOpen, t: RomTable, version: Int, other: ByteArray?, low: Boolean, size: TableSize, touch: () -> Unit, show: (RomTable) -> Unit, onBack: (() -> Unit)?) {
    val s = o.session
    val sc = t.scaling
    val can = remember { s.editable(t) }
    val changed = remember(version) { s.changed(t) }
    val differs = remember(version, other) { if (other == null) emptySet() else s.changed(t, other, s.bytes) }
    var typing by remember { mutableStateOf<Typing?>(null) }
    fun edit(f: () -> Unit) { f(); touch() }

    // an axis opened as a table: whose it is
    val owners = remember { s.owners(t) }
    PanelTitle(Lucide.Table2, t.name) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (s.canUndo) SmallAction("Отменить", Lucide.Undo2) { edit { s.undo()?.let(show) } }
            if (owners.isNotEmpty()) SmallAction("К таблице", Lucide.ArrowLeft) { size.home(s, t)?.let(show) }
            else if (onBack != null) SmallAction("К таблицам", Lucide.ArrowLeft) { onBack() }
            else SmallAction(if (size.alone) "Список" else "Без списка", if (size.alone) Lucide.PanelLeftOpen else Lucide.PanelLeftClose) { size.alone = !size.alone }
        }
    }
    if (t.description.isNotEmpty() && (t.switch || !size.whole)) T(t.description, 13.sp, C.Sub, maxLines = if (low) 1 else 3)

    if (t.switch) {
        val now = remember(version) { s.state(t) }
        Spacer(Modifier.height(10.dp))
        if (now == null) T("Байты не совпали ни с одним состоянием из описания: переключать нельзя.", 14.sp, C.Orange)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            sc.states.map { it.first }.distinct().forEach { n -> Chip(n, n == now, { if (now != null) edit { s.setState(t, n) } }) }
        }
        if (changed.isNotEmpty()) T("Было: ${s.state(t, s.original) ?: "?"}", 13.sp, C.Sub, modifier = Modifier.padding(top = 8.dp))
        return
    }

    val g = remember(version) { s.grid(t) }
    var sel by remember { mutableStateOf<RomSelection?>(null) }
    var area by remember { mutableStateOf(false) }
    val piece by RomWork.piece.collectAsState()
    // the cells of the piece just pasted that the table had no room for: told until something else is picked
    var cut by remember { mutableStateOf<Pair<RomSelection?, Int>>(null to 0) }
    val cells = sel?.cells(t.cols).orEmpty()
    val picked = remember(sel) { cells.toHashSet() }
    val lo = remember(version) { g.v.filter { it.isFinite() }.minOrNull() ?: 0.0 }
    val hi = remember(version) { g.v.filter { it.isFinite() }.maxOrNull() ?: 0.0 }
    fun label(a: RomAxis?, v: Double, i: Int): String = if (v.isFinite()) RomSession.text(v, a?.scaling?.decimals ?: 0) else a?.labels?.getOrNull(i) ?: if (a == null) "" else "${i + 1}"

    // with the whole table shown the screen is the table's: one line of text is left, under it
    val axes = listOfNotNull(sc.units.takeIf(String::isNotEmpty), t.x?.takeIf { owners.isEmpty() }?.let { "→ ${it.name}" + unit(it) }, t.y?.takeIf { owners.isEmpty() }?.let { "↓ ${it.name}" + unit(it) }).joinToString("   ")
    if (!size.whole) T(axes, 13.sp, C.Sub, maxLines = 2)
    if (owners.size > 1) T("Ось общая, изменятся все её таблицы: ${owners.joinToString(", ") { it.name }}", 13.sp, C.Orange, maxLines = 2)
    if (owners.isNotEmpty() && remember(version) { t in s.disordered() }) T("Значения оси идут не по порядку: блок возьмёт не ту ячейку.", 13.sp, C.Red)
    if (!can) T("Только просмотр: формула в описании не переводит значение обратно.", 13.sp, C.Orange)
    Spacer(Modifier.height(6.dp))

    val across = rememberScrollState()
    val down = rememberLazyListState()
    val density = LocalDensity.current
    val buzz = LocalHapticFeedback.current
    // the longest figure of the table and its axes; names in place of figures may be cut
    val chars = remember(version) { (g.v.map { RomSession.text(it, sc.decimals) } + g.x.filter { it.isFinite() }.map { label(t.x, it, 0) } + g.y.filter { it.isFinite() }.map { label(t.y, it, 0) }).maxOf { it.length } }
    // not BoxWithConstraints: it composes while measuring, and the lines already shown follow the heading to a new width only afterwards
    Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { size.room = it }) {
        val room = size.room
        val c = if (size.whole && room != IntSize.Zero) density.density.let { d -> RomCells.whole(room.width / d, room.height / d, t.cols, t.rows, chars, d) } else RomCells.zoomed(size.zoom, chars)
        val headPx = with(density) { c.head.dp.roundToPx() }.toFloat()
        val cellPx = with(density) { c.w.dp.roundToPx() }.toFloat()
        val linePx = with(density) { c.h.dp.roundToPx() }.toFloat()
        val font = with(density) { c.font.dp.toSp() }
        val headFont = with(density) { (c.font * 13 / 14).dp.toSp() }
        // the same columns stay in view when the cells change size (the lines do by themselves)
        var before by remember { mutableStateOf(cellPx) }
        LaunchedEffect(cellPx) { if (before != cellPx) { across.scrollTo((across.value / before * cellPx).toInt()); before = cellPx } }

        // a finger held on a cell and drawn picks a rectangle; at an edge of the view the table goes on under it
        var finger by remember { mutableStateOf<Offset?>(null) }
        var seen by remember { mutableStateOf(IntSize.Zero) }
        fun under(at: Offset): Int = RomSelection.under(
            at.x - headPx + across.value, at.y + down.firstVisibleItemIndex * linePx + down.firstVisibleItemScrollOffset, cellPx, linePx, t.cols, t.rows,
        )
        LaunchedEffect(finger != null) {
            while (finger != null) {
                withFrameNanos { }
                val at = finger ?: break
                fun edge(v: Float, lo: Float, hi: Float): Float = if (v < lo) -linePx / 4 else if (v > hi) linePx / 4 else 0f
                val dx = edge(at.x, headPx + cellPx / 3, seen.width - cellPx / 3)
                val dy = edge(at.y, linePx / 3, seen.height - linePx / 3)
                if (dx != 0f) across.scrollBy(dx)
                if (dy != 0f) down.scrollBy(dy)
                if (dx != 0f || dy != 0f) sel = sel?.copy(to = under(at))
            }
        }
        // the driver sets the size of these figures, down to a whole map on a phone: the smallest text of a parked screen isn't for them
        CompositionLocalProvider(LocalTextFloor provides null) { Column(Modifier.fillMaxSize().pinch { z -> size.zoom = ((if (size.whole) c.w / RomCells.zoomed(1f).w else size.zoom) * z).coerceIn(RomCells.MIN, RomCells.MAX); size.whole = false }) {
            Row {
                HeadCell("", c.head.dp, c.h.dp, headFont) { sel = RomSelection(0, t.count - 1) }
                Row(Modifier.horizontalScroll(across)) { for (x in 0 until t.cols) HeadCell(label(t.x, g.x[x], x), c.w.dp, c.h.dp, headFont) { sel = RomSelection(t.cell(x, 0), t.cell(x, t.rows - 1)) } }
            }
            LazyColumn(
                Modifier.scrollCue(down, null).onSizeChanged { seen = it }.holdAndDraw(
                    start = { at -> (at.x >= headPx).also { if (it) { sel = under(at).let { i -> RomSelection(i, i) }; area = false; finger = at; buzz.performHapticFeedback(HapticFeedbackType.LongPress) } } },
                    move = { at -> finger = at; sel = sel?.copy(to = under(at)) },
                    end = { finger = null },
                ),
                state = down,
            ) {
                items(t.rows) { r ->
                    Row {
                        HeadCell(label(t.y, g.y[r], r), c.head.dp, c.h.dp, headFont) { sel = RomSelection(t.cell(0, r), t.cell(t.cols - 1, r)) }
                        Row(Modifier.horizontalScroll(across)) {
                            for (x in 0 until t.cols) {
                                val i = t.cell(x, r)
                                val v = g[x, r]
                                val heat = if (hi > lo && v.isFinite()) ((v - lo) / (hi - lo)).toFloat() else 0f
                                Box(
                                    Modifier.width(c.w.dp).height(c.h.dp).padding(if (c.h < 24) .5.dp else 1.dp).background(if (hi > lo) HeatColours.cell(heat, true) else HeatColours.cell(0f, true))
                                        .then(if (i in picked) Modifier.border(if (c.h < 24) 1.5.dp else 3.dp, Color(0xFF1D4ED8)) else Modifier)
                                        .tapClickable { sel = RomSelection.tap(sel, i, area) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    T(RomSession.text(v, sc.decimals), font, HeatColours.BRIGHT_TEXT, if (i in changed) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                                    if (i in changed || i in differs) (c.h / 7).coerceIn(3f, 7f).dp.let { d -> Box(Modifier.align(Alignment.TopEnd).padding(d / 2).size(d).background(if (i in changed) Color(0xFF111827) else Color(0xFF1D4ED8))) }
                                }
                            }
                        }
                    }
                }
            }
        } }
    }
    Spacer(Modifier.height(6.dp))
    // what is picked: one cell with what was there, or how many
    val one = cells.singleOrNull()
    T(when {
        one != null -> "Сейчас ${RomSession.text(s.value(t, one), sc.decimals)}, в открытом файле ${RomSession.text(s.value(t, one, s.original), sc.decimals)}" +
            (other?.let { ", в другом ${RomSession.text(s.value(t, one, it), sc.decimals)}" } ?: "")
        cells.isNotEmpty() -> "Выбрано ячеек: ${cells.size}"
        size.whole -> axes
        else -> "Нажмите ячейку. Чтобы выделить область, удерживайте ячейку и ведите. Заголовок выделяет строку или столбец."
    }, 13.sp, C.Sub, maxLines = if (size.whole) 1 else 3)
    if (s.odd(t).isNotEmpty()) T("Есть значения за пределами описания (${sc.min?.let { RomSession.text(it, sc.decimals) } ?: "…"} … ${sc.max?.let { RomSession.text(it, sc.decimals) } ?: "…"})", 13.sp, C.Orange)
    if (cut.second > 0 && cut.first == sel) T("Не поместилось ячеек: ${cut.second}", 13.sp, C.Orange)
    if (can && cells.isNotEmpty() && piece?.let { it.units != sc.units && it.units.isNotEmpty() && sc.units.isNotEmpty() } == true) T("Скопировано в других единицах: ${piece!!.units}", 13.sp, C.Orange)
    Spacer(Modifier.height(6.dp))
    Row(Modifier.cueRow(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val on = can && cells.isNotEmpty()
        Chip("Область", area, { area = !area })
        Chip("Вся таблица", size.whole, { size.whole = !size.whole; if (!size.whole) size.zoom = 1f })
        if (cells.isNotEmpty()) Chip("Копировать", false, { RomWork.piece.value = s.copy(t, cells) })
        if (on) {
            piece?.let { p ->
                Chip("Вставить ${p.cols} × ${p.rows}", false, {
                    val c = cells.minOf { it % t.cols }; val r = cells.minOf { it / t.cols }
                    var left = 0
                    edit { left = s.paste(t, t.cell(c, r), p) }
                    sel = RomSelection(t.cell(c, r), t.cell(minOf(c + p.cols, t.cols) - 1, minOf(r + p.rows, t.rows) - 1)); cut = sel to left
                })
            }
            val step = RomSession.text(s.inc(t), 4).trimEnd('0').trimEnd('.')
            Chip("− $step", false, { edit { s.step(t, cells, -1) } })
            Chip("+ $step", false, { edit { s.step(t, cells, 1) } })
            Chip("Задать", false, { typing = Typing.SET })
            sel?.ways(t.cols).orEmpty().forEach { w ->
                Chip(when (w) { RomWay.BOTH -> "Интерполяция"; RomWay.ACROSS -> "Интерполяция ↔"; RomWay.DOWN -> "Интерполяция ↕" }, false, { edit { s.interpolate(t, cells, w) } })
            }
            Chip("Прибавить", false, { typing = Typing.ADD })
            Chip("На %", false, { typing = Typing.PERCENT })
            if (cells.any { it in changed }) Chip("Вернуть", false, { edit { s.revert(t, cells) } })
        }
        for (across in listOf(true, false)) s.axis(t, across)?.let { a -> Chip(if (across) "Ось ↔" else "Ось ↕", false, { size.from = t; show(a) }) }
    }

    typing?.let { what ->
        var text by remember(what) { mutableStateOf(if (what == Typing.SET && one != null) RomSession.text(s.value(t, one), sc.decimals) else "") }
        val v = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
        CarSheet({ typing = null }, 420.dp) {
            T(what.title, 18.sp, weight = FontWeight.SemiBold)
            T("Ячеек: ${cells.size}" + (if (sc.units.isEmpty() || what == Typing.PERCENT) "" else ", ${sc.units}"), 13.sp, C.Sub)
            Spacer(Modifier.height(10.dp))
            // a keyboard with a minus: the decimal one of many head units has none
            FormField(what.field, text, Modifier.fillMaxWidth(), KeyboardType.Text) { text = it }
            val out = v != null && what == Typing.SET && (sc.min?.let { v < it } == true || sc.max?.let { v > it } == true)
            if (out) T("Это за пределами описания.", 13.sp, C.Orange, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(12.dp))
            ActionButton("Применить", v != null) {
                if (v != null) edit { when (what) { Typing.SET -> s.set(t, cells, v); Typing.ADD -> s.add(t, cells, v); Typing.PERCENT -> s.scale(t, cells, v) } }
                typing = null
            }
        }
    }
}

private enum class Typing(val title: String, val field: String) {
    SET("Задать значение", "Значение"), ADD("Прибавить к значению", "На сколько, можно с минусом"), PERCENT("Изменить на процент", "Процент, можно с минусом")
}

private fun unit(a: RomAxis): String = a.scaling?.units?.takeIf(String::isNotEmpty)?.let { ", $it" }.orEmpty()

/** Two fingers apart or together: [by] gets the change; with one finger down nothing is taken from what is under it. */
private fun Modifier.pinch(by: (Float) -> Unit): Modifier = composed {
    val latest by rememberUpdatedState(by)
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.changes.count { it.pressed } >= 2) {
                    e.calculateZoom().let { if (it != 1f && it.isFinite()) latest(it) }
                    e.changes.forEach { it.consume() }
                }
            } while (e.changes.any { it.pressed })
        }
    }
}

/**
 * A finger held still, then drawn. Until [start] says yes to it nothing is taken; from then on it belongs to this alone,
 * ahead of what lies under it: the lists there would scroll with the first quick move, and lifting it would be a tap.
 */
private fun Modifier.holdAndDraw(start: (Offset) -> Boolean, move: (Offset) -> Unit, end: () -> Unit): Modifier = composed {
    val begin by rememberUpdatedState(start)
    val go by rememberUpdatedState(move)
    val stop by rememberUpdatedState(end)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val left = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.changes.size > 1 || e.changes.any { !it.pressed || it.isConsumed || (it.position - down.position).getDistance() > viewConfiguration.touchSlop }) break
                }
            }
            if (left != null || !begin(down.position)) return@awaitEachGesture
            try {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    val f = e.changes.firstOrNull { it.id == down.id }
                    if (f == null || e.changes.size > 1) break
                    f.consume()
                    if (!f.pressed) break
                    go(f.position)
                }
            } finally { stop() }
        }
    }
}

@Composable
private fun HeadCell(text: String, w: Dp, h: Dp, font: TextUnit, onClick: () -> Unit) {
    Box(Modifier.width(w).height(h).padding(if (h < 24.dp) .5.dp else 1.dp).background(C.CardHi).tapClickable(onClick = onClick), contentAlignment = Alignment.Center) {
        T(text, font, C.Sub, FontWeight.SemiBold, maxLines = 1, textAlign = TextAlign.Center)
    }
}

@file:OptIn(ExperimentalLayoutApi::class)

package kg.forester.sg.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
    BackHandler { if (table != null) table = null else close() }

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
            Panel(Modifier.width(320.dp).fillMaxHeight(), padding = 12.dp) { list(Modifier.weight(1f), low) }
            Panel(Modifier.weight(1f).fillMaxHeight(), padding = 12.dp) {
                if (t == null) T("Выберите таблицу слева", 16.sp, C.Sub) else key(t) { RomTableView(o, t, version, other?.second, low, touch, { table = it }, null) }
            }
        } else Panel(Modifier.fillMaxSize(), padding = 12.dp) {
            if (t == null) list(Modifier.weight(1f), low) else key(t) { RomTableView(o, t, version, other?.second, low, touch, { table = it }) { table = null } }
        }
    }

    when (ask) {
        Ask.NONE -> {}
        Ask.CLOSE -> ConfirmDialog("Закрыть без сохранения?", "Несохранённые правки пропадут: таблиц ${changed.size}.", "Закрыть", { RomWork.open.value = null }, { ask = Ask.NONE })
        Ask.SAVE -> {
            val odd = remember(version) { changed.filter { s.odd(it).isNotEmpty() } }
            ConfirmDialog("Сохранить в новый файл?",
                "Изменено таблиц: ${changed.size}. " + changed.take(6).joinToString(", ") { it.name } + (if (changed.size > 6) "…" else "") +
                    (if (odd.isEmpty()) "" else "\n\nЗначения за пределами описания: ${odd.joinToString(", ") { it.name }}. Проверьте их ещё раз.") +
                    "\n\nИсходный файл останется прежним, контрольная сумма будет пересчитана. Перед заливкой сверьте файл в ECUFlash.",
                "Сохранить", {
                    scope.launch {
                        val (f, why) = withContext(Dispatchers.IO) { RomStore.of(ctx).save(o) }
                        said = if (f != null) "Сохранено в папку приложения: ${f.name}" else "Не сохранено: $why"
                        if (f != null) fresh = f
                        touch()
                    }
                }, { ask = Ask.NONE }, danger = odd.isNotEmpty())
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

private val HEAD_W = 76.dp
private val CELL_W = 72.dp
private val CELL_H = 48.dp

@Composable
private fun ColumnScope.RomTableView(o: RomOpen, t: RomTable, version: Int, other: ByteArray?, low: Boolean, touch: () -> Unit, show: (RomTable) -> Unit, onBack: (() -> Unit)?) {
    val s = o.session
    val sc = t.scaling
    val can = remember { s.editable(t) }
    val changed = remember(version) { s.changed(t) }
    val differs = remember(version, other) { if (other == null) emptySet() else s.changed(t, other, s.bytes) }
    var typing by remember { mutableStateOf<Typing?>(null) }
    fun edit(f: () -> Unit) { f(); touch() }

    PanelTitle(Lucide.Table2, t.name) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (s.canUndo) SmallAction("Отменить", Lucide.Undo2) { edit { s.undo()?.let(show) } }
            if (onBack != null) SmallAction("К таблицам", Lucide.ArrowLeft) { onBack() }
        }
    }
    if (t.description.isNotEmpty()) T(t.description, 13.sp, C.Sub, maxLines = if (low) 1 else 3)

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
    val cells = sel?.cells(t.cols).orEmpty()
    val picked = remember(sel) { cells.toHashSet() }
    val lo = remember(version) { g.v.filter { it.isFinite() }.minOrNull() ?: 0.0 }
    val hi = remember(version) { g.v.filter { it.isFinite() }.maxOrNull() ?: 0.0 }
    fun label(a: RomAxis?, v: Double, i: Int): String = if (v.isFinite()) RomSession.text(v, a?.scaling?.decimals ?: 0) else a?.labels?.getOrNull(i) ?: if (a == null) "" else "${i + 1}"

    T(listOfNotNull(sc.units.takeIf(String::isNotEmpty), t.x?.let { "→ ${it.name}" + unit(it) }, t.y?.let { "↓ ${it.name}" + unit(it) }).joinToString("   "), 13.sp, C.Sub, maxLines = 2)
    if (!can) T("Только просмотр: формула в описании не переводит значение обратно.", 13.sp, C.Orange)
    Spacer(Modifier.height(6.dp))

    val across = rememberScrollState()
    val down = rememberLazyListState()
    Column(Modifier.weight(1f)) {
        Row {
            HeadCell("", Modifier.width(HEAD_W)) { sel = RomSelection(0, t.count - 1) }
            Row(Modifier.horizontalScroll(across)) { for (c in 0 until t.cols) HeadCell(label(t.x, g.x[c], c), Modifier.width(CELL_W)) { sel = RomSelection(t.cell(c, 0), t.cell(c, t.rows - 1)) } }
        }
        LazyColumn(Modifier.scrollCue(down, null), state = down) {
            items(t.rows) { r ->
                Row {
                    HeadCell(label(t.y, g.y[r], r), Modifier.width(HEAD_W)) { sel = RomSelection(t.cell(0, r), t.cell(t.cols - 1, r)) }
                    Row(Modifier.horizontalScroll(across)) {
                        for (c in 0 until t.cols) {
                            val i = t.cell(c, r)
                            val v = g[c, r]
                            val heat = if (hi > lo && v.isFinite()) ((v - lo) / (hi - lo)).toFloat() else 0f
                            Box(
                                Modifier.width(CELL_W).height(CELL_H).padding(1.dp).background(if (hi > lo) HeatColours.cell(heat, true) else HeatColours.cell(0f, true))
                                    .then(if (i in picked) Modifier.border(3.dp, Color(0xFF1D4ED8)) else Modifier)
                                    .tapClickable { sel = RomSelection.tap(sel, i, area) },
                                contentAlignment = Alignment.Center,
                            ) {
                                T(RomSession.text(v, sc.decimals), 14.sp, HeatColours.BRIGHT_TEXT, if (i in changed) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                                if (i in changed || i in differs) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(7.dp).background(if (i in changed) Color(0xFF111827) else Color(0xFF1D4ED8)))
                            }
                        }
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    // what is picked: one cell with what was there, or how many
    val one = cells.singleOrNull()
    T(when {
        one != null -> "Сейчас ${RomSession.text(s.value(t, one), sc.decimals)}, в открытом файле ${RomSession.text(s.value(t, one, s.original), sc.decimals)}" +
            (other?.let { ", в другом ${RomSession.text(s.value(t, one, it), sc.decimals)}" } ?: "")
        cells.isNotEmpty() -> "Выбрано ячеек: ${cells.size}"
        else -> "Нажмите ячейку. «Область» выделяет прямоугольник, заголовок выделяет строку или столбец."
    }, 13.sp, C.Sub)
    if (s.odd(t).isNotEmpty()) T("Есть значения за пределами описания (${sc.min?.let { RomSession.text(it, sc.decimals) } ?: "…"} … ${sc.max?.let { RomSession.text(it, sc.decimals) } ?: "…"})", 13.sp, C.Orange)
    Spacer(Modifier.height(6.dp))
    Row(Modifier.cueRow(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val on = can && cells.isNotEmpty()
        Chip("Область", area, { area = !area })
        if (on) {
            val step = RomSession.text(s.inc(t), 4).trimEnd('0').trimEnd('.')
            Chip("− $step", false, { edit { s.step(t, cells, -1) } })
            Chip("+ $step", false, { edit { s.step(t, cells, 1) } })
            Chip("Задать", false, { typing = Typing.SET })
            Chip("Прибавить", false, { typing = Typing.ADD })
            Chip("На %", false, { typing = Typing.PERCENT })
            if (cells.size > 2) Chip("Сгладить", false, { edit { s.smooth(t, cells) } })
            if (cells.any { it in changed }) Chip("Вернуть", false, { edit { s.revert(t, cells) } })
        }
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

@Composable
private fun HeadCell(text: String, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(CELL_H).padding(1.dp).background(C.CardHi).tapClickable(onClick = onClick), contentAlignment = Alignment.Center) {
        T(text, 13.sp, C.Sub, FontWeight.SemiBold, maxLines = 1, textAlign = TextAlign.Center)
    }
}

package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.LayoutGrid
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Activity
import com.composables.icons.lucide.Maximize2
import com.composables.icons.lucide.Minimize2
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.RotateCcw
import com.composables.icons.lucide.Search
import com.composables.icons.lucide.Table
import com.composables.icons.lucide.X
import kg.forester.sg.data.Repo
import kg.forester.sg.ssm.RrParam

/** Why an extended parameter shows a dash (service.RomTrust). */
internal const val ROM_WRONG = "не сходится со штатным датчиком"

private val filters = listOf("all" to "Все", "ecu" to "Двигатель", "tcu" to "АКПП", "sw" to "Переключатели", "ext" to "Расширенные", "own" to "Свои")

/** Whether [p] belongs under the filter [kind] (see [filters]). */
internal fun sensorIn(kind: String, p: RrParam): Boolean = when (kind) {
    "ecu" -> p.target != 2 && p.kind != RrParam.Kind.SWITCH
    "tcu" -> p.target == 2
    "sw" -> p.kind == RrParam.Kind.SWITCH
    "ext" -> p.kind == RrParam.Kind.EXT
    "own" -> p.desc == "свой адрес"
    else -> true
}

/** The filters worth a place above the list: those with something under them, and the [chosen] one, or there is no way back from it. */
internal fun sensorKinds(avail: List<RrParam>, chosen: String): List<String> =
    filters.map { it.first }.filter { k -> k == "all" || k == chosen || avail.any { sensorIn(k, it) } }

/** Where [now] stands between the lowest and the highest seen, 0..1; nothing to draw while they are one. */
internal fun sensorLevel(low: Double?, now: Double?, high: Double?): Float? {
    if (low == null || now == null || high == null || now.isNaN() || high <= low) return null
    return ((now - low) / (high - low)).coerceIn(0.0, 1.0).toFloat()
}

/** How [boardFit] lays the tiles out: [across] in a row, [down] rows of them (0: more than the screen holds, they scroll), each [scale] times its usual size. */
internal data class BoardFit(val across: Int, val down: Int, val scale: Float)

/**
 * The board over the whole screen: [n] tiles as large as lets all of them be seen at once in [width] × [height], up to
 * [BOARD_MOST] times the usual [tileW] × [tileH] with [gap] between. More than fit at the usual size keep it and scroll.
 */
internal fun boardFit(n: Int, width: Float, height: Float, tileW: Float, tileH: Float, gap: Float): BoardFit {
    val most = maxOf(1, ((width + gap) / (tileW + gap)).toInt())
    val best = (1..most).map { across ->
        val down = (n + across - 1) / across
        BoardFit(across, down, minOf((width - gap * (across - 1)) / across / tileW, (height - gap * (down - 1)) / down / tileH))
    }.maxBy { it.scale }
    return if (best.scale < 1f) BoardFit(most, 0, 1f) else best.copy(scale = best.scale.coerceAtMost(BOARD_MOST))
}

/** The board with its tiles [scale] times the usual size, as many across as the width takes; what is past the height scrolls. */
internal fun boardOf(scale: Float, width: Float, tileW: Float, gap: Float): BoardFit =
    BoardFit(maxOf(1, ((width + gap) / (tileW * scale + gap)).toInt()), 0, scale)

/** The size after a pinch by [z]: from what is [shown], within what can be read and still says more than one value. */
internal fun boardPinched(shown: Float, z: Float): Float = (shown * z).coerceIn(BOARD_LEAST, BOARD_MOST)

private const val BOARD_LEAST = 0.6f
private const val BOARD_MOST = 3f

/** A row of the table: its text [scale] times the usual size, [pad] above it and under it. */
internal data class RowLook(val scale: Float, val pad: Float)

/**
 * A row [r] times as high as usual, its text a [line] high. Smaller ones give up the room around the text first and the
 * text's own size after it; larger ones grow as a whole.
 */
internal fun rowLook(r: Float, line: Float): RowLook {
    if (r >= 1f) return RowLook(r, ROW_PAD * r)
    val high = r * (line + 2 * ROW_PAD)
    val pad = (high - line) / 2
    return if (pad >= ROW_PAD_LEAST) RowLook(1f, pad) else RowLook((high - 2 * ROW_PAD_LEAST) / line, ROW_PAD_LEAST)
}

/** The share of the usual height at which a row's text is [scale] times its size, 1 at most. */
private fun rowShare(scale: Float, line: Float): Float = (line * scale + 2 * ROW_PAD_LEAST) / (line + 2 * ROW_PAD)

/** The height of [n] rows, [notes] of them with a [note] under the name. */
internal fun rowsHigh(n: Int, notes: Int, line: Float, note: Float, look: RowLook): Float =
    n * (line * look.scale + 2 * look.pad) + notes * note * look.scale

/**
 * The table over the whole screen: the share of the usual height that shows all [n] rows in [height] at once, with the
 * text [ROWS_FIT] of its size at the least. More than fit even so scroll: close rows, the text as large as ever.
 */
internal fun rowsFit(n: Int, notes: Int, height: Float, line: Float, note: Float): Float {
    val least = rowShare(ROWS_FIT, line)
    return generateSequence(1f) { it - 0.01f }.takeWhile { it >= least }
        .firstOrNull { rowsHigh(n, notes, line, note, rowLook(it, line)) <= height } ?: rowShare(1f, line)
}

/** The share after a pinch by [z], from what is [shown]. */
internal fun rowsPinched(shown: Float, z: Float, line: Float): Float = (shown * z).coerceIn(rowShare(BOARD_LEAST, line), ROWS_MOST)

private const val ROW_PAD = 7f
private const val ROW_PAD_LEAST = 2f
private const val ROWS_FIT = 0.8f
private const val ROWS_MOST = 2f

/** The table of what is ticked, its head and its rows: the name, the lowest, now, the highest, the unit; [SensorGap] between. */
internal val SensorColumns = listOf(2.3f, 0.8f, 0.9f, 0.8f, 0.8f)
private val SensorGap = 10.dp

/**
 * Every parameter of the RomRaider logger definitions this car's units have, like a laptop logger:
 * tick what to watch on the left, see current / min / max on the right (also written to the CSV log), as a table or as a
 * board of tiles.
 *
 * The list has one row of buttons above it: with its title, the explanation, two rows of filters and the search field
 * there, a phone showed four parameters (2026-12-31).
 */
@Composable
fun SensorsScreen() {
    val s = Repo.settings
    val carAvail by Repo.rrAvailable.collectAsState()
    // handed down as a state: read here, each reading (7-13 a second) had the whole list filtered and drawn again
    val carValues = Repo.rrValues.collectAsState()
    val carPolled by Repo.rrPolled.collectAsState()
    val distrust by Repo.rrDistrust.collectAsState()
    val init by Repo.ecuInit.collectAsState()
    val obd by Repo.obdMode.collectAsState()
    // a pre-1999 unit has no init: with it on the line the list said «подключитесь к машине»
    val old by Repo.ssm1.collectAsState()
    Repo.watchVersion.collectAsState().value
    // the demo (uxfix #20): a Forester's usual parameters with the demo drive's values, ticks kept on this screen only
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val demoOn by Repo.demoOn.collectAsState()
    val automatic = Repo.carVersion.collectAsState().value.let { s.gearbox != "mt" }
    val demoList by androidx.compose.runtime.produceState(emptyList<RrParam>(), demoOn, automatic) {
        value = if (!demoOn) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            SensorsDemo.params(kg.forester.sg.ssm.RomRaider.load(ctx), automatic)
        }
    }
    val demoValues = androidx.compose.runtime.produceState(emptyMap<String, Double>(), demoOn) {
        if (demoOn) Repo.live.collect { value = SensorsDemo.values(it, Repo.tcu.value, Repo.guard.value) }
    }
    var demoWatch by remember { mutableStateOf(SensorsDemo.TICKED) }
    val demo = demoOn && carAvail.isEmpty() && demoList.isNotEmpty()
    val avail = if (demo) demoList else carAvail
    val values = if (demo) demoValues else carValues
    val polled = if (demo) demoList else carPolled
    val answered = remember(polled) { polled.mapTo(HashSet()) { it.id } }
    val watch = if (demo) demoWatch else s.watchIds
    fun tick(id: String, on: Boolean) {
        val next = if (on) watch - id else watch + id
        if (demo) demoWatch = next else s.watchIds = next
    }
    // one of the panels over the whole screen, without the menu: «list» on the left or «chosen» on the right; "" is both
    var whole by remember { mutableStateOf("") }
    androidx.activity.compose.BackHandler(enabled = whole.isNotEmpty()) { whole = "" }
    if (whole.isNotEmpty()) WholeScreen()
    var filter by remember { mutableStateOf("all") }
    var query by remember { mutableStateOf("") }
    // the demo's marks are not the car's
    val mins = remember(demo) { mutableStateMapOf<String, Double>() }
    val maxs = remember(demo) { mutableStateMapOf<String, Double>() }
    LaunchedEffect(values, mins) {
        snapshotFlow { values.value }.collect { now ->
            now.forEach { (id, v) ->
                if (!v.isNaN()) {
                    if (mins[id].let { it == null || v < it }) mins[id] = v
                    if (maxs[id].let { it == null || v > it }) maxs[id] = v
                }
            }
        }
    }

    // what they gave before they were found wrong is no minimum or maximum
    LaunchedEffect(distrust) { distrust.forEach { mins.remove(it); maxs.remove(it) } }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (whole != "chosen") Panel(Modifier.weight(1f).fillMaxHeight(), padding = 12.dp) {
            var own by remember { mutableStateOf(false) }
            var searching by remember { mutableStateOf(false) }
            val q = query.trim().lowercase()
            val shown = remember(avail, filter, q) { avail.filter { p ->
                sensorIn(filter, p) && (q.isEmpty() || p.name.lowercase().contains(q) || p.nameEn.lowercase().contains(q) || p.id.lowercase() == q)
            } }
            if (own) CustomParamsDialog { own = false }
            androidx.compose.runtime.CompositionLocalProvider(LocalMinTap provides HEAD_TAP) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (searching) {
                        OutlinedTextField(
                            value = query, onValueChange = { query = it }, singleLine = true,
                            placeholder = { FieldLabel("Поиск") },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = C.Text, unfocusedTextColor = C.Text,
                                focusedBorderColor = C.Purple, unfocusedBorderColor = C.Border,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        IconTap(Lucide.X, "Закрыть", { searching = false; query = "" }, side = HEAD_TAP)
                    } else {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                            val kinds = remember(avail, filter) { sensorKinds(avail, filter) }
                            filters.forEach { (k, l) -> if (k in kinds) Chip(l, filter == k, { filter = k }) }
                        }
                        Spacer(Modifier.width(4.dp))
                        IconTap(Lucide.Search, "Поиск", { searching = true }, side = HEAD_TAP)
                        IconTap(Lucide.Plus, "Свой адрес", { own = true }, side = HEAD_TAP)
                        WholeTap(whole == "list") { whole = if (whole == "list") "" else "list" }
                        InfoButton("Все параметры ЭБУ")
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            val listState = rememberLazyListState()
            // another filter starts at its top
            LaunchedEffect(filter, q) { listState.scrollToItem(0) }
            LazyColumn(Modifier.fillMaxWidth().weight(1f).scrollCue(listState), state = listState) {
                item(key = "about") {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        T(
                            when {
                                obd -> "Машина отвечает только по стандартному OBD-II: параметров Subaru нет, а стандартных у неё ${avail.count { it.id.startsWith("OBD_") }}. " +
                                    "Отметьте, что смотреть (каждый отмеченный замедляет опрос, особенно на K-Line)."
                                kg.forester.sg.data.CanEcu.active -> "Спортивный ЭБУ по CAN: ${avail.size} значений из его потока и своих значений из CAN " +
                                    "(Настройки, Машина и адаптер). Отметьте, что смотреть."
                                demo -> "Демо: обычные параметры ЭБУ Forester, значения выдуманы. Отметки в демо не сохраняются. С машиной список зависит от её ЭБУ и прошивки."
                                old != null -> "Старый ЭБУ (SSM1), ROM ${old?.romId}: доступно ${avail.size}. Главное идёт на экран и в запись само. Остальное отметьте, " +
                                    "но чем больше отмечено, тем реже обновляется каждое."
                                init == null -> "Список зависит от ЭБУ и его прошивки: подключитесь к машине."
                                else -> "ROM ${init?.romId}: доступно ${avail.size} (база RomRaider). Отметьте, что смотреть."
                            },
                            12.sp, C.Sub,
                        )
                        if (!demo && avail.any { it.id in distrust }) T("Расширенные параметры этой прошивки не сходятся со штатными датчиками: адреса из базы ей не подходят. " +
                            "Вместо их значений прочерк, приложение берёт штатные. Скрыто: ${avail.count { it.id in distrust }}.", 12.sp, C.Orange)
                        if (obd) ObdbPanel()
                    }
                }
                // over the whole screen two of them stand in a row
                val across = if (whole == "list") 2 else 1
                items(shown.chunked(across), key = { it.first().id + it.first().target }) { pair -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp)) { pair.forEach { p ->
                    val on = p.id in watch
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                            .clickable { tick(p.id, on) }
                            .heightIn(min = 40.dp).padding(vertical = 3.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TickBox(on)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            T(p.name, 14.sp, maxLines = 2)
                            val note = listOfNotNull(
                                if (!demo && p.id in distrust) ROM_WRONG else null,
                                // an address not from this ROM's definition: found by the probe on this ECU (RomProbe)
                                if (p.desc.startsWith(kg.forester.sg.ssm.RomProbe.NOTE)) "подобрано" else null,
                                // an AVCS value this ECU's capability bits leave out, read and found sane (AvcsProbe)
                                if (p.desc.startsWith(kg.forester.sg.service.AvcsProbe.NOTE)) "не в списке ЭБУ" else null,
                            ).joinToString(" · ")
                            if (note.isNotEmpty()) T(note, 11.sp, C.Sub, maxLines = 1)
                        }
                        Spacer(Modifier.width(8.dp))
                        // two parameters can have one name: the id tells them apart, as in RomRaider's own list
                        T(listOfNotNull(p.id, if (p.target == 2) "АКПП" else null, p.shownUnit.ifEmpty { null }).joinToString(" · "), 11.sp, C.Sub, maxLines = 1)
                    }
                }; if (pair.size < across) Spacer(Modifier.weight(1f)) } }
            }
        }
        if (whole != "list") Panel(Modifier.weight(1.25f).fillMaxHeight()) {
            val stacked = LocalCar.current.small && whole != "chosen"
            val ticked = avail.filter { it.id in watch }
            var tiles by remember { mutableStateOf(s.sensorsTiles) }
            val alone = whole == "chosen"
            var pinched by remember(alone) { mutableStateOf(s.sensorsScale(alone)) }
            LaunchedEffect(alone, pinched) {
                if (pinched == s.sensorsScale(alone)) return@LaunchedEffect
                kotlinx.coroutines.delay(300)
                s.setSensorsScale(alone, pinched)
            }
            // the table's own size: a share of the usual height of its rows (rowLook), 0 = as the app lays them out
            var rows by remember(alone) { mutableStateOf(s.sensorsScale(alone, table = true)) }
            LaunchedEffect(alone, rows) {
                if (rows == s.sensorsScale(alone, table = true)) return@LaunchedEffect
                kotlinx.coroutines.delay(300)
                s.setSensorsScale(alone, rows, table = true)
            }
            fun noteOf(p: RrParam): String? = when {
                !demo && p.id in distrust -> ROM_WRONG
                p.id !in answered && init != null -> "ЭБУ не отдаёт этот параметр"
                else -> null
            }
            val title: @Composable () -> Unit = { PanelTitle(Lucide.Activity, "Выбранные параметры") {
                ViewTap(Lucide.Table, "Таблица", !tiles) { if (!tiles) rows = 0f; tiles = false; s.sensorsTiles = false }
                Spacer(Modifier.width(4.dp))
                // once more on the board itself: the size is the app's again
                ViewTap(Lucide.LayoutGrid, "Дашборд", tiles) { if (tiles) pinched = 0f; tiles = true; s.sensorsTiles = true }
                Spacer(Modifier.width(4.dp))
                // in words where there is room: beside the list they pushed the buttons to a line of their own
                if (alone) Box(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(C.CardHi)
                        .clickable { mins.clear(); maxs.clear() }.padding(horizontal = 10.dp, vertical = 6.dp),
                ) { T("Сбросить мин/макс", 12.sp, C.Sub) }
                else IconTap(Lucide.RotateCcw, "Сбросить мин/макс", { mins.clear(); maxs.clear() }, side = HEAD_TAP)
                WholeTap(alone) { whole = if (alone) "" else "chosen" }
            } }
            if (tiles && ticked.isNotEmpty()) {
                title()
                Spacer(Modifier.height(8.dp))
                // the size on the screen now, which a pinch goes on from
                val shown = remember { floatArrayOf(1f) }
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).pinch { z -> pinched = boardPinched(shown[0], z) }) {
                val tileW = roomFor(110.dp, 13f)
                val tileH = tileHeight()
                val fit = if (alone && pinched <= 0f) boardFit(ticked.size, maxWidth.value, maxHeight.value, tileW.value, tileH.value, TileGap.value)
                    else boardOf(if (pinched > 0f) pinched else 1f, maxWidth.value, tileW.value, TileGap.value)
                val scale = fit.scale
                androidx.compose.runtime.SideEffect { shown[0] = scale }
                // all of them on one screen: the rows share its height; up to the largest scale a few tiles don't stretch over it
                val least = if (fit.down == 0) 0.dp else minOf((maxHeight - TileGap * (fit.down - 1)) / fit.down, tileH * scale * 1.3f)
                LazyVerticalGrid(
                    GridCells.Fixed(fit.across), Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(TileGap), verticalArrangement = Arrangement.spacedBy(TileGap),
                ) {
                    gridItems(ticked, key = { "t" + it.id + it.target }) { p ->
                        SensorTile(p, values, mins, maxs, noteOf(p), scale, least)
                    }
                }
                }
            } else {
            val rowText = parkedSp(14f, LocalCar.current).sp
            val noteText = parkedSp(11f, LocalCar.current).sp
            val line = rowText.lineDp()
            val shown = remember { floatArrayOf(1f) }
            val pinching = Modifier.pinch { z -> rows = rowsPinched(shown[0], z, line.value) }
            if (alone && ticked.isNotEmpty()) {
                title()
                Spacer(Modifier.height(4.dp))
                TableHead()
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).then(pinching)) {
                    // each row's height is rounded to a pixel: half of one spare for each, or the last is cut by a hair
                    val room = maxHeight.value - ticked.size * 0.5f / androidx.compose.ui.platform.LocalDensity.current.density
                    val notes = ticked.count { noteOf(it) != null }
                    val noteLine = noteText.lineDp()
                    val r = if (rows > 0f) rows else remember(ticked.size, notes, room, line, noteLine) { rowsFit(ticked.size, notes, room, line.value, noteLine.value) }
                    androidx.compose.runtime.SideEffect { shown[0] = r }
                    val look = rowLook(r, line.value)
                    val state = rememberLazyListState()
                    LazyColumn(Modifier.fillMaxSize().scrollCue(state, null), state = state) {
                        items(ticked, key = { "w" + it.id + it.target }) { p ->
                            // of a set height: what the count above goes by, a long name gets smaller in its line
                            SensorRow(p, values, mins, maxs, noteOf(p), look, rowText, noteText, line)
                        }
                    }
                }
            } else {
            val look = rowLook(if (rows > 0f) rows else 1f, line.value)
            androidx.compose.runtime.SideEffect { shown[0] = if (rows > 0f) rows else 1f }
            ListWithHead({
            title()
            Spacer(Modifier.height(8.dp))
            if (stacked) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                FitText("Мин", LocalCar.current.secondary, Modifier.weight(1f), C.Sub)
                FitText("Сейчас", LocalCar.current.secondary, Modifier.weight(1.4f), C.Sub)
                FitText("Макс", LocalCar.current.secondary, Modifier.weight(1f), C.Sub)
            } else TableHead()
            if (ticked.isEmpty()) {
                Spacer(Modifier.height(12.dp))
                T("Отметьте параметры слева. Они опрашиваются отдельным запросом и попадают в CSV-лог. " +
                    "На K-Line каждый параметр добавляет к циклу опроса примерно 15 мс, так что выбирайте нужное.", 13.sp, C.Sub)
            }
            }, pinching) {
                items(ticked, key = { "w" + it.id + it.target }) { p ->
                    if (stacked) {
                        // the numbers under the name: at this size of text, in a row with it, they went to «…»
                        val size = LocalCar.current.secondary * look.scale
                        Column(Modifier.fillMaxWidth().padding(vertical = look.pad.dp)) {
                            RowName(p, noteOf(p), look.scale, rowText, noteText)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                MarkText(p, mins, Modifier.weight(1f), size = size)
                                NowText(p, values, " " + p.shownUnit, Modifier.weight(1.4f), size)
                                MarkText(p, maxs, Modifier.weight(1f), size = size)
                            }
                        }
                    } else SensorRow(p, values, mins, maxs, noteOf(p), look, rowText, noteText, null)
                }
            }
            }
            }
            T(if (old != null) "Определения параметров: FreeSSM и SelectMonitor (JECSScan)." else "Определения параметров: RomRaider (romraider.com), версия 370.", 10.sp, C.Sub)
        }
    }
}

/** The buttons above the list: lower than the parked 56 dp, the list needs the room more. */
private val HEAD_TAP = 44.dp

/** While it is there the menu, the header and the bottom bar leave their room to one panel; a warning still shows at the bottom. */
@Composable
private fun WholeScreen() = androidx.compose.runtime.DisposableEffect(Unit) {
    Repo.logOpen.value = true
    Repo.panelWhole.value = true
    onDispose { Repo.logOpen.value = false; Repo.panelWhole.value = false }
}

/** A panel's button for the whole screen and back. */
@Composable
private fun WholeTap(on: Boolean, onClick: () -> Unit) =
    IconTap(if (on) Lucide.Minimize2 else Lucide.Maximize2, if (on) "Свернуть" else "На весь экран", onClick, side = HEAD_TAP)

@Composable
private fun TableHead() = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(SensorGap)) {
    listOf("Параметр", "Мин", "Сейчас", "Макс", "Ед.").forEachIndexed { i, head ->
        FitText(head, LocalCar.current.secondary, Modifier.weight(SensorColumns[i]), C.Sub)
    }
}

/** A ticked parameter in the table; with [line], the height of a line at the usual size, the row is exactly as high as [rowsHigh] counts it. */
@Composable
private fun SensorRow(
    p: RrParam, values: State<Map<String, Double>>, mins: Map<String, Double>, maxs: Map<String, Double>, note: String?,
    look: RowLook, rowText: TextUnit, noteText: TextUnit, line: androidx.compose.ui.unit.Dp?,
) {
    val size = LocalCar.current.secondary * look.scale
    // a pinched or a fitted number gets smaller before it is cut
    val least = if (line == null && look.scale == 1f) size else size * 0.65f
    val high = line?.let { it * look.scale + (if (note != null) noteText.lineDp() * look.scale else 0.dp) + (look.pad * 2).dp }
    Row(
        (if (high != null) Modifier.fillMaxWidth().height(high) else Modifier.fillMaxWidth()).padding(vertical = look.pad.dp),
        Arrangement.spacedBy(SensorGap), Alignment.CenterVertically,
    ) {
        if (line == null) Column(Modifier.weight(SensorColumns[0])) { RowName(p, note, look.scale, rowText, noteText) }
        else Column(Modifier.weight(SensorColumns[0])) {
            val name = rowText * look.scale
            FitText(p.name, name, Modifier.fillMaxWidth().height(line * look.scale), min = name * 0.65f)
            if (note != null) FitText(note, noteText * look.scale, Modifier.fillMaxWidth(), C.Orange, min = noteText * look.scale * 0.65f)
        }
        MarkText(p, mins, Modifier.weight(SensorColumns[1]), size = size, least = least)
        NowText(p, values, "", Modifier.weight(SensorColumns[2]), size, least)
        MarkText(p, maxs, Modifier.weight(SensorColumns[3]), size = size, least = least)
        FitText(p.shownUnit, size, Modifier.weight(SensorColumns[4]), C.Sub, min = least)
    }
}

/** The name in up to two lines and what is wrong with the parameter, [scale] times the usual sizes: a pinch goes below the parked least. */
@Composable
private fun RowName(p: RrParam, note: String?, scale: Float, rowText: TextUnit, noteText: TextUnit) =
    androidx.compose.runtime.CompositionLocalProvider(LocalTextFloor provides null) {
        T(p.name, rowText * scale, maxLines = 2)
        if (note != null) T(note, noteText * scale, C.Orange)
    }

private val TileGap = 8.dp

/** A tile's height at the usual size: two lines of the name, the reading, the bar and what is around them. */
@Composable
private fun tileHeight() = LocalCar.current.let { it.secondary.lineDp() * 2.2f + it.value.lineDp() } + 22.dp

/** One of the two looks of what is ticked. */
@Composable
private fun ViewTap(icon: ImageVector, name: String, on: Boolean, onClick: () -> Unit) =
    IconTap(icon, name, onClick, tint = if (on) C.activeText(C.Violet) else C.Sub, side = HEAD_TAP,
        background = if (on) C.activeFill(C.Purple.copy(alpha = 0.28f)) else C.idleFill(C.CardHi))

/** A ticked parameter on the board: its name and unit, the reading, the lowest and the highest, and where it stands between them; [scale] times the usual size and at least [least] high. */
@Composable
private fun SensorTile(p: RrParam, values: State<Map<String, Double>>, mins: Map<String, Double>, maxs: Map<String, Double>, note: String?, scale: Float, least: androidx.compose.ui.unit.Dp) {
    val car = LocalCar.current
    val small = car.secondary * scale
    val large = car.value * scale
    // three tiles in a row of half a screen: a long name or number gets smaller before it is cut
    val floor = small * 0.65f
    Column(
        Modifier.fillMaxWidth().heightIn(min = least).clip(RoundedCornerShape(12.dp)).background(C.CardHi).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // two lines for every name, so the tiles of a row are of one height
        FitText(listOf(p.name, p.shownUnit).filter { it.isNotEmpty() }.joinToString(", "), small,
            Modifier.fillMaxWidth().height(small.lineDp() * 2.2f), C.Sub, min = floor, maxLines = 2)
        Row(Modifier.fillMaxWidth().height(large.lineDp()), verticalAlignment = Alignment.CenterVertically) {
            if (note != null) FitText(note, small, Modifier.weight(1f), C.Orange, min = floor, maxLines = 2)
            else {
                NowText(p, values, "", Modifier.weight(1.5f), large, floor)
                Column(Modifier.weight(1f)) {
                    MarkText(p, maxs, Modifier.fillMaxWidth(), "↑ ", small, floor)
                    MarkText(p, mins, Modifier.fillMaxWidth(), "↓ ", small, floor)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        val track = C.Border
        val fill = C.Violet
        // read while drawing: a reading redraws the bar and nothing else
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).drawBehind {
            drawRect(track)
            if (note == null) sensorLevel(mins[p.id], values.value[p.id], maxs[p.id])?.let { drawRect(fill, size = Size(size.width * it, size.height)) }
        })
    }
}

/** The reading of [p], at the pace the eye reads digits. */
@Composable
private fun NowText(p: RrParam, values: State<Map<String, Double>>, unit: String, m: Modifier, size: TextUnit = LocalCar.current.secondary, least: TextUnit = size) {
    val text by rememberDigits { p.shownText(values.value[p.id]) + unit }
    // one the ECU doesn't stream is read now and then: dimmed until its next read
    val old by remember(p) { derivedStateOf { values.value.let { p.target != 2 && kg.forester.sg.data.RrAge.old(p.id) } } }
    if (least == size) FitText(text, size, m, C.Text.aged(old), FontWeight.SemiBold)
    else FitText(text, size, m, C.Text.aged(old), FontWeight.SemiBold, min = least)
}

/** Its lowest or highest in [marks], after [sign]. */
@Composable
private fun MarkText(p: RrParam, marks: Map<String, Double>, m: Modifier, sign: String = "", size: TextUnit = LocalCar.current.secondary, least: TextUnit = size) {
    val text by remember(p, marks) { derivedStateOf { sign + p.shownText(marks[p.id]) } }
    if (least == size) FitText(text, size, m, C.Sub) else FitText(text, size, m, C.Sub, min = least)
}

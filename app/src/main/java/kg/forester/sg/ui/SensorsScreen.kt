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
import com.composables.icons.lucide.Plus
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
        Panel(Modifier.weight(1f).fillMaxHeight(), padding = 12.dp) {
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
                items(shown, key = { it.id + it.target }) { p ->
                    val on = p.id in watch
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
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
                }
            }
        }
        Panel(Modifier.weight(1.25f).fillMaxHeight()) {
            val stacked = LocalCar.current.small
            val ticked = avail.filter { it.id in watch }
            var tiles by remember { mutableStateOf(s.sensorsTiles) }
            val title: @Composable () -> Unit = { PanelTitle(Lucide.Activity, "Выбранные параметры") {
                ViewTap(Lucide.Table, "Таблица", !tiles) { tiles = false; s.sensorsTiles = false }
                Spacer(Modifier.width(4.dp))
                ViewTap(Lucide.LayoutGrid, "Дашборд", tiles) { tiles = true; s.sensorsTiles = true }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(C.CardHi)
                        .clickable { mins.clear(); maxs.clear() }.padding(horizontal = 10.dp, vertical = 6.dp),
                ) { T("Сбросить мин/макс", 12.sp, C.Sub) }
                Spacer(Modifier.width(6.dp))
            } }
            if (tiles && ticked.isNotEmpty()) {
                title()
                Spacer(Modifier.height(8.dp))
                LazyVerticalGrid(
                    GridCells.Adaptive(roomFor(190.dp, 13f)), Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    gridItems(ticked, key = { "t" + it.id + it.target }) { p ->
                        val note = when {
                            !demo && p.id in distrust -> ROM_WRONG
                            p.id !in answered && init != null -> "ЭБУ не отдаёт этот параметр"
                            else -> null
                        }
                        SensorTile(p, values, mins, maxs, note)
                    }
                }
            } else ListWithHead({
            title()
            Spacer(Modifier.height(8.dp))
            if (stacked) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                FitText("Мин", LocalCar.current.secondary, Modifier.weight(1f), C.Sub)
                FitText("Сейчас", LocalCar.current.secondary, Modifier.weight(1.4f), C.Sub)
                FitText("Макс", LocalCar.current.secondary, Modifier.weight(1f), C.Sub)
            } else Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(SensorGap)) {
                listOf("Параметр", "Мин", "Сейчас", "Макс", "Ед.").forEachIndexed { i, head ->
                    FitText(head, LocalCar.current.secondary, Modifier.weight(SensorColumns[i]), C.Sub)
                }
            }
            if (ticked.isEmpty()) {
                Spacer(Modifier.height(12.dp))
                T("Отметьте параметры слева. Они опрашиваются отдельным запросом и попадают в CSV-лог. " +
                    "На K-Line каждый параметр добавляет к циклу опроса примерно 15 мс, так что выбирайте нужное.", 13.sp, C.Sub)
            }
            }) {
                items(ticked, key = { "w" + it.id + it.target }) { p ->
                    val reading = p.id in answered
                    if (stacked) {
                        // the numbers under the name: at this size of text, in a row with it, they went to «…»
                        Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                            T(p.name, 14.sp, maxLines = 2)
                            if (!demo && p.id in distrust) T(ROM_WRONG, 11.sp, C.Orange)
                            else if (!reading && init != null) T("ЭБУ не отдаёт этот параметр", 11.sp, C.Orange)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                MarkText(p, mins, Modifier.weight(1f))
                                NowText(p, values, " " + p.shownUnit, Modifier.weight(1.4f))
                                MarkText(p, maxs, Modifier.weight(1f))
                            }
                        }
                    } else Row(
                        Modifier.fillMaxWidth().padding(vertical = 7.dp), Arrangement.spacedBy(SensorGap), Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(SensorColumns[0])) {
                            T(p.name, 14.sp, maxLines = 2)
                            if (!demo && p.id in distrust) T(ROM_WRONG, 11.sp, C.Orange)
                            else if (!reading && init != null) T("ЭБУ не отдаёт этот параметр", 11.sp, C.Orange)
                        }
                        MarkText(p, mins, Modifier.weight(SensorColumns[1]))
                        NowText(p, values, "", Modifier.weight(SensorColumns[2]))
                        MarkText(p, maxs, Modifier.weight(SensorColumns[3]))
                        FitText(p.shownUnit, LocalCar.current.secondary, Modifier.weight(SensorColumns[4]), C.Sub)
                    }
                }
            }
            T(if (old != null) "Определения параметров: FreeSSM и SelectMonitor (JECSScan)." else "Определения параметров: RomRaider (romraider.com), версия 370.", 10.sp, C.Sub)
        }
    }
}

/** The buttons above the list: lower than the parked 56 dp, the list needs the room more. */
private val HEAD_TAP = 44.dp

/** One of the two looks of what is ticked. */
@Composable
private fun ViewTap(icon: ImageVector, name: String, on: Boolean, onClick: () -> Unit) =
    IconTap(icon, name, onClick, tint = if (on) C.activeText(C.Violet) else C.Sub, side = HEAD_TAP,
        background = if (on) C.activeFill(C.Purple.copy(alpha = 0.28f)) else C.idleFill(C.CardHi))

/** A ticked parameter on the board: its name and unit, the reading, the lowest and the highest, and where it stands between them. */
@Composable
private fun SensorTile(p: RrParam, values: State<Map<String, Double>>, mins: Map<String, Double>, maxs: Map<String, Double>, note: String?) {
    val car = LocalCar.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.CardHi).padding(horizontal = 12.dp, vertical = 8.dp)) {
        // two lines for every name, so the tiles of a row are of one height
        FitText(listOf(p.name, p.shownUnit).filter { it.isNotEmpty() }.joinToString(", "), car.secondary,
            Modifier.fillMaxWidth().height(car.secondary.lineDp() * 2.2f), C.Sub, maxLines = 2)
        Row(Modifier.fillMaxWidth().height(car.value.lineDp()), verticalAlignment = Alignment.CenterVertically) {
            if (note != null) FitText(note, car.secondary, Modifier.weight(1f), C.Orange, maxLines = 2)
            else {
                NowText(p, values, "", Modifier.weight(1.5f), car.value)
                Column(Modifier.weight(1f)) {
                    MarkText(p, maxs, Modifier.fillMaxWidth())
                    MarkText(p, mins, Modifier.fillMaxWidth())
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
private fun NowText(p: RrParam, values: State<Map<String, Double>>, unit: String, m: Modifier, size: TextUnit = LocalCar.current.secondary) {
    val text by rememberDigits { p.shownText(values.value[p.id]) + unit }
    // one the ECU doesn't stream is read now and then: dimmed until its next read
    val old by remember(p) { derivedStateOf { values.value.let { p.target != 2 && kg.forester.sg.data.RrAge.old(p.id) } } }
    FitText(text, size, m, C.Text.aged(old), FontWeight.SemiBold)
}

/** Its lowest or highest in [marks]. */
@Composable
private fun MarkText(p: RrParam, marks: Map<String, Double>, m: Modifier) {
    val text by remember(p, marks) { derivedStateOf { p.shownText(marks[p.id]) } }
    FitText(text, LocalCar.current.secondary, m, C.Sub)
}

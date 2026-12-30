package kg.forester.sg.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.ChartScatter
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Gauge
import com.composables.icons.lucide.GitCompareArrows
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Ruler
import com.composables.icons.lucide.Tag
import com.composables.icons.lucide.TriangleAlert
import com.composables.icons.lucide.X
import kg.forester.sg.data.Repo
import kg.forester.sg.service.DynoRun
import kg.forester.sg.service.DynoStore
import kg.forester.sg.service.Interval
import kg.forester.sg.service.Measured
import kg.forester.sg.service.Perf
import kg.forester.sg.service.PerfCalc
import kg.forester.sg.service.PerfRun
import kg.forester.sg.service.RunTrace
import kg.forester.sg.service.Spool
import kg.forester.sg.service.SpoolTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---- names and texts of the results

/** The keys of the results shown, in order: the intervals, then 60 ft, 201 and 402 m, then the braking 100–0. */
fun resultKeys(intervals: List<Interval>) = Interval.shownNow(intervals).map { it.key } + PerfCalc.DISTANCES.map { it.second } + PerfCalc.BRAKE

/** The keys for [run]: a run kept without its samples has no mile results and shows what it has, in km/h and said so. */
fun keysOfRun(run: PerfRun, keys: List<String>): List<String> =
    if (!kg.forester.sg.data.DistanceUnits.miles || keys.any { it.endsWith(Interval.MI) && it in run.results }) keys
    else run.results.keys.filter { k -> Interval.parse(k) != null } + keys.filter { k -> !k.endsWith(Interval.MI) }

/** "0-100" → "0–100 км/ч", "0-60mi" → "0–60 миль/ч", "402m" → "402 м (1/4 мили)". */
fun resultName(key: String) = when (key) {
    "18m" -> "60 футов (18 м)"
    "201m" -> "201 м (1/8 мили)"
    "402m" -> "402 м (1/4 мили)"
    PerfCalc.BRAKE -> "Торможение " + (if (kg.forester.sg.data.DistanceUnits.miles) PerfCalc.brakeFromMiles().toString() + "–0" else "100–0") + " " + kg.forester.sg.data.DistanceUnits.speedUnit
    else -> key.removeSuffix(Interval.MI).replace("-", "–") + " " + (if (key.endsWith(Interval.MI)) "миль/ч" else kg.forester.sg.data.DistanceUnits.STORED_SPEED)
}

/** The short name for lists: "0–100", "60ft", "402м". */
fun resultShort(key: String) = when (key) {
    "18m" -> "60ft"
    "201m" -> "201м"
    "402m" -> "402м"
    PerfCalc.BRAKE -> if (kg.forester.sg.data.DistanceUnits.miles) PerfCalc.brakeFromMiles().toString() + "–0" else "100–0"
    // in miles a result timed to km/h says so: 100 is not 100 mph
    else -> key.removeSuffix(Interval.MI).replace("-", "–") + if (kg.forester.sg.data.DistanceUnits.miles && Interval.parse(key)?.mi == false) " км/ч" else ""
}

fun flagText(flag: String, run: PerfRun?) = when (flag) {
    PerfCalc.Flag.WOT -> "газ не в пол"
    PerfCalc.Flag.LIMP -> "педаль в полу, дроссель прикрыт (аварийный режим?)"
    PerfCalc.Flag.ZERO -> "время шло, когда машина стояла"
    PerfCalc.Flag.GAP -> "пропуски данных"
    PerfCalc.Flag.SLOPE -> run?.slope?.let { "уклон %+.1f %%".format(it) } ?: "уклон"
    PerfCalc.Flag.GNSS -> "слабый сигнал GPS"
    else -> flag
}

/** The flags of a run in one line, by result: "100–200: газ не в пол; уклон +1,4 %". */
fun flagsLine(run: PerfRun, keys: List<String>): String? = keys.mapNotNull { k ->
    run.flags[k]?.takeIf { it.isNotEmpty() }?.let { f -> "${resultShort(k)}: " + f.joinToString(", ") { flagText(it, run) } }
}.distinct().joinToString("; ").ifEmpty { null }

/** "IAT 18° · 99,1 кПа · ОЖ 90° · IAM 1,00 · «98» · двое". */
fun condLine(run: PerfRun): String {
    val c = run.cond
    return listOfNotNull(
        c.iatC?.let { "IAT $it°" }, c.baroKpa?.let { "%.1f кПа".format(it) }, c.ectC?.let { "ОЖ $it°" },
        c.iam?.let { "IAM ${kg.forester.sg.data.IamScale.text(it)}" }, c.label.takeIf { it.isNotEmpty() }?.let { "«$it»" }, c.note.takeIf { it.isNotEmpty() },
    ).joinToString(" · ")
}

private val DISTANCE_KEYS = PerfCalc.DISTANCES.map { it.second }

/** [corrected] as text with its unit: seconds, or km/h for a trap speed. */
fun correctedText(run: PerfRun, key: String): String? =
    corrected(run, key)?.let { if (key.endsWith("v")) kg.forester.sg.data.DistanceUnits.speedText(it) else "%.2f с".format(it) }

/** The run's result in standard air (SAE J1349), null without the intake temperature or the barometer, or for a braking. */
fun corrected(run: PerfRun, key: String): Float? =
    run.results[key]?.takeIf { key != PerfCalc.BRAKE }?.let {
        val fix: (Double, Double?, Double?) -> Double? = when {
            key in DISTANCE_KEYS -> PerfCalc::correctedDistance
            key.endsWith("v") -> PerfCalc::correctedSpeed // the trap speed at 201 / 402 m
            else -> PerfCalc::corrected
        }
        fix(it.toDouble(), run.cond.iatC?.toDouble(), run.cond.baroKpa?.toDouble())?.toFloat()
    }

/**
 * What a run puts into its series: the time as driven, or with [weather] the one in standard air. Null for a run without
 * the temperature or the barometer then: as driven among the corrected ones it would move the series by up to a tenth,
 * more than the gain looked for. A braking has no weather to correct for.
 */
fun seriesValue(run: PerfRun, key: String, weather: Boolean): Double? =
    (if (weather && key != PerfCalc.BRAKE) corrected(run, key) else run.results[key])?.toDouble()

// ---- layout

/** Panels side by side on a wide screen, one under another (scrolled) on a narrow one (a phone held upright). */
@Composable
fun PerfColumns(vararg parts: Pair<Float, @Composable (Modifier) -> Unit>) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 720.dp) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            parts.forEach { (w, c) -> c(Modifier.weight(w).fillMaxHeight()) }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            parts.forEach { (_, c) -> c(Modifier.fillMaxWidth().height(470.dp)) }
        }
    }
}

// ---- a run from its samples

/** A run counted from its samples on [intervals], read off the main thread; null while reading or for a run without them. */
@Composable
fun rememberMeasured(run: PerfRun?, intervals: List<Interval>): Pair<RunTrace, Measured>? {
    val v by produceState<Pair<RunTrace, Measured>?>(null, run?.timeMs, run?.trace, intervals) {
        value = run?.let { r -> withContext(Dispatchers.IO) { Perf.trace(r)?.let { it to PerfCalc.measure(it, intervals) } } }
    }
    return v
}

/**
 * Labels [widths] wide over [centres], in up to [rows] rows between [from] and [to]: the row and the left end of each, null
 * where it would print over another. The first row starts [indent] further in and ends that much earlier on the other side.
 */
internal fun labelRows(
    centres: List<Float>, widths: List<Float>, from: Float, to: Float, gap: Float, rows: Int, indent: Pair<Float, Float> = 0f to 0f,
): List<Pair<Int, Float>?> {
    val ends = FloatArray(rows) { Float.NEGATIVE_INFINITY }
    return centres.indices.map { i ->
        (0 until rows).firstNotNullOfOrNull { r ->
            val lo = from + if (r == 0) indent.first else 0f
            val hi = to - widths[i] - if (r == 0) indent.second else 0f
            if (hi < lo) return@firstNotNullOfOrNull null
            val left = (centres[i] - widths[i] / 2f).coerceIn(lo, hi)
            // moved far off its place it would name another one
            if (left < ends[r] + gap || kotlin.math.abs(left + widths[i] / 2f - centres[i]) > widths[i]) null
            else { ends[r] = left + widths[i]; r to left }
        }
    }
}

/**
 * The acceleration of a run in G over the time from the start (or over the speed), the speed under it, the gear
 * changes shaded with how long each took: where the G drops at a shift, the time goes. The numbers stand outside the
 * plot, G on the left, the speed on the right, the shifts above: on the plot they lay over the curves and each other.
 */
@Composable
fun RunGraph(m: Measured, bySpeed: Boolean, modifier: Modifier) {
    val a = m.start ?: m.speed.t.firstOrNull() ?: 0.0
    val b = m.end ?: m.speed.t.lastOrNull() ?: 1.0
    val g = remember(m) { PerfCalc.gCurve(m.speed, a - 0.3, b + 0.3) }
    if (g.size < 2) { Box(modifier, contentAlignment = Alignment.Center) { T("Слишком мало замеров для графика", 13.sp, C.Sub) }; return }
    val violet = C.Violet
    val blue = C.Blue
    // a braking goes below zero, down to a g or more
    val braking = m.braking
    val ink = rememberAxisInk()
    val unit = kg.forester.sg.data.DistanceUnits.speedUnit
    // shown units in a km/h
    val k = kg.forester.sg.data.DistanceUnits.speed(100f) / 100f
    Canvas(modifier) {
        // a braking's top line (0.2 g) kept inside the graph, its label off the panel's title
        val gMax = if (braking) maxOf(0.3, g.maxOf { it.g } * 1.2) else maxOf(0.5, g.maxOf { it.g } * 1.2)
        val gMin = if (braking) minOf(-0.5, g.minOf { it.g } * 1.2).coerceAtLeast(-2.0) else minOf(0.0, g.minOf { it.g }).coerceAtLeast(-0.4)
        val vMax = maxOf(1.0, g.maxOf { it.kmh } * 1.05)
        val t0 = a - 0.3; val t1 = b + 0.3
        val gap = 5.dp.toPx()
        val line = ink.line
        val foot = size.height - line - 2.dp.toPx()
        // as many lines as their numbers have room for
        val fit = ((foot - line * 1.5f) / (line * 1.4f)).toInt().coerceIn(1, 8)
        val gStep = maxOf(0.1, roundStep(gMax - gMin, fit))
        val gMarks = generateSequence(kotlin.math.ceil(gMin / gStep - 1e-6) * gStep) { it + gStep }.takeWhile { it <= gMax + 1e-6 }
            .map { if (kotlin.math.abs(it) < 1e-6) 0.0 else it }.toList()
        val vStep = maxOf(10.0, roundStep(vMax * k, fit))
        val vMarks = if (bySpeed) emptyList() else generateSequence(0.0) { it + vStep }.takeWhile { it <= vMax * k + 1e-6 }.toList()
        fun gText(v: Double) = "%.1f".format(v)
        val left = gMarks.maxOf { ink.width(gText(it)) } + gap
        val right = size.width - if (vMarks.isEmpty()) 0f else vMarks.maxOf { ink.width("%.0f".format(it)) } + gap
        val w = right - left
        fun x(p: Double, kmh: Double) = left + ((if (bySpeed) kmh / vMax else (p - t0) / (t1 - t0)).toFloat()).coerceIn(0f, 1f) * w
        // the shifts' times above the plot, between the two units
        val shifts = m.shifts.filter { it.to >= t0 && it.from <= t1 }
        val spans = shifts.map { sh -> x(sh.from, sh.kmh).let { xa -> xa to (if (bySpeed) xa + 6f else x(sh.to, sh.kmh)).coerceAtLeast(xa + 3f) } }
        val times = shifts.map { "%.2f с".format(it.sec) }
        // «g» stands left of the plot: up to there, or a shift's time ran into it
        val ends = maxOf(left, ink.width("g") + gap * 2) to if (bySpeed) 0f else ink.width(unit) + gap * 2
        val places = labelRows(spans.map { (p, q) -> (p + q) / 2f }, times.map(ink::width), 0f, size.width, gap, if (size.height > line * 11) 2 else 1, ends)
        val head = line * ((places.maxOfOrNull { it?.first ?: 0 } ?: 0) + 1) + 2.dp.toPx()
        // half a line free over the plot, or its top number touches the units
        val top = head + line * 0.35f
        val h = (foot - line * 0.35f - top).coerceAtLeast(1f)
        fun yg(v: Double) = (top + h - (v - gMin) / (gMax - gMin) * h).toFloat()
        fun yv(kmh: Double) = (top + h - kmh / vMax * h).toFloat()
        ink.draw(this, "g", left - gap, line / 2, violet, android.graphics.Paint.Align.RIGHT)
        if (!bySpeed) ink.draw(this, unit, size.width, line / 2, blue, android.graphics.Paint.Align.RIGHT)
        for (v in gMarks) {
            drawLine(C.Border, Offset(left, yg(v)), Offset(right, yg(v)), if (v == 0.0) 2f else 1f)
            ink.draw(this, gText(v), left - gap, yg(v), C.Sub, android.graphics.Paint.Align.RIGHT)
        }
        for (v in vMarks) ink.draw(this, "%.0f".format(v), size.width, yv(v / k), blue, android.graphics.Paint.Align.RIGHT)
        spans.forEachIndexed { i, (xa, xb) ->
            drawRect(C.Orange.copy(alpha = 0.18f), Offset(xa, top), Size(xb - xa, h))
            places[i]?.let { (row, lx) -> ink.draw(this, times[i], lx, line * (row + 0.5f), C.Orange) }
        }
        clipRect(left, top - 2f, right, top + h + 2f) {
            if (!bySpeed) {
                val sp = Path()
                g.forEachIndexed { i, q -> if (i == 0) sp.moveTo(x(q.t, q.kmh), yv(q.kmh)) else sp.lineTo(x(q.t, q.kmh), yv(q.kmh)) }
                drawPath(sp, blue.copy(alpha = 0.7f), style = Stroke(2.5f))
            }
            val gp = Path()
            g.forEachIndexed { i, q -> if (i == 0) gp.moveTo(x(q.t, q.kmh), yg(q.g)) else gp.lineTo(x(q.t, q.kmh), yg(q.g)) }
            drawPath(gp, violet, style = Stroke(4f))
        }
        // the axis under it: seconds from the start, or the speed
        val most = (w / (ink.width("000 с") * 1.5f)).toInt().coerceIn(1, 10)
        val marks = if (bySpeed) roundStep(vMax * k, most).coerceAtLeast(10.0).let { st -> generateSequence(0.0) { it + st }.takeWhile { it <= vMax * k }.map { "%.0f".format(it) to x(0.0, it / k) } }.toList()
        else roundStep(b - a, most).coerceAtLeast(1.0).let { st -> generateSequence(0.0) { it + st }.takeWhile { a + it <= t1 }.map { "%.0f с".format(it) to x(a + it, 0.0) } }.toList()
        spacedLabels(marks.map { it.second }, marks.map { ink.width(it.first) }, size.width, gap).forEachIndexed { i, lx ->
            if (lx != null) ink.draw(this, marks[i].first, lx, size.height - line / 2, C.Sub)
        }
    }
}

/**
 * A chart with what is said about it. With room the chart takes what the words leave; on a low card (7", 1024×600: 35 px
 * of chart under six lines) all of it scrolls, the chart as tall as it takes to read it.
 */
@Composable
fun androidx.compose.foundation.layout.ColumnScope.ReadColumn(content: @Composable androidx.compose.foundation.layout.ColumnScope.(chart: Modifier) -> Unit) {
    val line = LocalCar.current.secondary.lineDp()
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val low = maxHeight < line * 17
        val chart = maxOf(maxHeight * 0.62f, line * 8)
        Column(Modifier.fillMaxSize().then(if (low) Modifier.cueScroll(null) else Modifier)) {
            content(if (low) Modifier.fillMaxWidth().height(chart) else Modifier.fillMaxWidth().weight(1f))
        }
    }
}

// ---- dialogs

/** The label and note of new runs ([run] = null) or of a run already kept. */
@Composable
fun RunLabelDialog(run: PerfRun?, onClose: () -> Unit) {
    val s = Repo.settings
    LabelDialog(if (run == null) "Метка новых замеров" else "Метка замера", run?.cond?.label ?: s.perfLabel, run?.cond?.note ?: s.perfNote, run == null, { label, note ->
        if (run == null) { s.perfLabel = label.trim(); s.perfNote = note.trim() } else Perf.setRunInfo(run.timeMs, label, note)
    }, onClose)
}

/** The label of a pull on the dyno. */
@Composable
fun RunLabelDialog(run: DynoRun, onClose: () -> Unit) {
    LabelDialog("Метка заезда", run.label ?: "", null, false, { label, _ -> Perf.setDynoLabel(run, label) }, onClose)
}

@Composable
private fun LabelDialog(title: String, label0: String, note0: String?, advice: Boolean, onSave: (String, String) -> Unit, onClose: () -> Unit) {
    var label by remember { mutableStateOf(label0) }
    var note by remember { mutableStateOf(note0 ?: "") }
    val perf by Repo.perf.collectAsState()
    // the mods of «Доработки машины» first: the series a pull without a label goes into by itself
    val known = (listOf(Repo.settings.carMods.tag()) + perf.runs.map { it.cond.label } + perf.dynoRuns.mapNotNull { it.label })
        .filter { it.isNotEmpty() }.distinct().take(8)
    CarAlertDialog(
        onDismissRequest = onClose,
        containerColor = C.CardHi, textScrolls = false,
        title = { T(title, 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).cueScroll(C.CardHi)) {
                T("По метке замеры собираются в серии для сравнения: топливо (95, 98, 100), присадка, доработка.", 13.sp, C.Sub)
                Spacer(Modifier.height(8.dp))
                TextFieldDark("Метка серии", label) { label = it }
                if (known.isNotEmpty()) Row(Modifier.cueRow().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    known.forEach { k -> SmallAction(k, null) { label = k } }
                }
                if (note0 != null) {
                    Spacer(Modifier.height(8.dp))
                    TextFieldDark("Заметка: пассажиры, груз, шины", note) { note = it }
                }
                if (advice) {
                    Spacer(Modifier.height(8.dp))
                    T("Новая серия для A/B-сравнения? Сбросьте ЭБУ (клемму АКБ на 10–15 минут), проедьте одинаково для прогрева, " +
                        "и только потом мерьте: иначе выученные коррекции и IAM смешают результаты.", 12.sp, C.Orange)
                }
            }
        },
        confirmButton = {
            TextButton({ onSave(label, note); onClose() }) { T("Сохранить", 15.sp, C.Violet) }
        },
        dismissButton = { TextButton(onClose) { T("Отмена", 15.sp, C.Sub) } },
    )
}

private val PRESETS = listOf("0-60", "0-100", "0-150", "0-200", "50-150", "60-100", "80-120", "100-150", "100-200", "150-200")
private val PRESETS_MI = listOf("0-30mi", "0-60mi", "0-100mi", "30-70mi", "40-60mi", "50-70mi", "60-100mi")

/** The intervals the runs are timed on; on «Готово» every kept run is counted again on them. */
@Composable
fun IntervalsDialog(onClose: () -> Unit) {
    var list by remember { mutableStateOf(Repo.perf.value.intervals) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    CarAlertDialog(
        onDismissRequest = onClose,
        containerColor = C.CardHi, textScrolls = false,
        title = { T("Отрезки замера", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).cueScroll(C.CardHi)) {
                T("От 0 — с места, остальные — на ходу: замер начинается, когда газ в полу. Старые замеры пересчитаются по сохранённой записи.", 13.sp, C.Sub)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.cueRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    list.filter { it.mi == kg.forester.sg.data.DistanceUnits.miles }.forEach { iv -> SmallAction(resultShort(iv.key), Lucide.X, C.Sub) { list = list - iv } }
                }
                Spacer(Modifier.height(10.dp))
                T("Добавить", 13.sp, C.Sub)
                Row(Modifier.cueRow().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (if (kg.forester.sg.data.DistanceUnits.miles) PRESETS_MI else PRESETS).mapNotNull { Interval.parse(it) }.filter { it !in list }.forEach { iv -> SmallAction(resultShort(iv.key), null) { list = Interval.list((list + iv).joinToString(",") { it.key }) } }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { NumberField("от, ${kg.forester.sg.data.DistanceUnits.speedUnit}", from) { from = it } }
                    Box(Modifier.weight(1f)) { NumberField("до, ${kg.forester.sg.data.DistanceUnits.speedUnit}", to) { to = it } }
                    val iv = Interval.parse("${from.substringBefore('.')}-${to.substringBefore('.')}" + if (kg.forester.sg.data.DistanceUnits.miles) Interval.MI else "")
                    SmallAction("Добавить", null, if (iv != null) C.Violet else C.Sub) {
                        if (iv != null && iv !in list) { list = Interval.list((list + iv).joinToString(",") { it.key }); from = ""; to = "" }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                val l = list
                scope.launch(Dispatchers.IO) { Perf.setIntervals(l) }
                onClose()
            }) { T("Готово", 15.sp, C.Violet) }
        },
        dismissButton = { TextButton(onClose) { T("Отмена", 15.sp, C.Sub) } },
    )
}

// ---- series and A/B

/**
 * «Серии»: the runs of one interval grouped by their label, with the mean and the scatter of each, and two of them
 * compared: is the difference more than the scatter explains, or within it.
 */
@Composable
fun SeriesTab() {
    val p by Repo.perf.collectAsState()
    val keys = resultKeys(p.intervals)
    var key by remember(PerfCalc.headline) { mutableStateOf(PerfCalc.headline) }
    // the interval picked, or the first one with runs
    if (key !in keys || p.runs.none { key in it.results }) keys.firstOrNull { k -> p.runs.any { k in it.results } }?.let { if (it != key) key = it }
    var weather by remember { mutableStateOf(false) }
    var flagged by remember { mutableStateOf(false) }
    var editLabel by remember { mutableStateOf(false) }
    // the times of the series, newest first within each
    val counted = p.runs.filter { key in it.results && (flagged || it.clean(key)) }
    val rows = counted.mapNotNull { r -> seriesValue(r, key, weather)?.let { r to it } }
    val noWeather = counted.size - rows.size
    val groups = rows.groupBy { it.first.cond.label }.entries.sortedBy { e -> e.value.minOf { it.first.timeMs } }
    var a by remember { mutableStateOf<String?>(null) }
    var b by remember { mutableStateOf<String?>(null) }
    val labels = groups.map { it.key }
    if (a !in labels) a = null
    if (b !in labels) b = null
    if (a == null && b == null && labels.size == 2) { a = labels[0]; b = labels[1] }
    val ta = groups.firstOrNull { it.key == a }?.value?.map { it.second } ?: emptyList()
    val tb = groups.firstOrNull { it.key == b }?.value?.map { it.second } ?: emptyList()
    val hidden = p.runs.count { key in it.results && !it.clean(key) }
    fun name(l: String?) = if (l.isNullOrEmpty()) "без метки" else "«$l»"

    PerfColumns(
        1.1f to { m ->
            Panel(m) {
                ListWithHead({
                PanelTitle(Lucide.Tag, "Серии замеров")
                Spacer(Modifier.height(8.dp))
                Row(Modifier.cueRow(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    keys.filter { k -> p.runs.any { k in it.results } }.forEach { k -> Chip(resultShort(k), k == key, { key = k }) }
                }
                Spacer(Modifier.height(8.dp))
                SwitchRow("С поправкой на погоду", "SAE J1349 по IAT и давлению, без учёта влажности; у турбо давление приблизительно", weather) { weather = it }
                if (noWeather > 0) T("Без температуры или давления, в сериях не учтено: $noWeather", 12.sp, C.Orange, maxLines = 2)
                SwitchRow("Учитывать замеры с пометками", if (hidden > 0) "сейчас не учтено: $hidden" else "газ не в пол, уклон, пропуски", flagged) { flagged = it }
                Spacer(Modifier.height(8.dp))
                if (groups.isEmpty()) T("Замеров «${resultShort(key)}» ещё нет", 13.sp, C.Sub)
                T("Нажмите на серию, чтобы выбрать её как A или B", 11.sp, C.Sub)
                }) {
                    items(groups, key = { it.key }) { (label, list) ->
                        val st = PerfCalc.stats(list.map { it.second })!!
                        val tag = when (label) { a -> "A"; b -> "B"; else -> null }
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (tag != null) C.Purple.copy(alpha = 0.2f) else C.CardHi)
                                .clickable {
                                    when {
                                        label == a -> a = null
                                        label == b -> b = null
                                        a == null -> a = label
                                        else -> b = label
                                    }
                                }.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            T(tag ?: "", 16.sp, if (tag == "A") C.Blue else C.Orange, FontWeight.Bold, modifier = Modifier.width(roomFor(22.dp, 16f)))
                            Column(Modifier.weight(1f)) {
                                T(name(label) + "  ·  ${st.n} шт.", 13.sp, C.Sub, maxLines = 1)
                                T("%.2f ± %.2f с  ·  лучший %.2f".format(st.mean, st.sd, st.min), 14.sp, weight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        },
        1.3f to { m ->
            Panel(m) {
                PanelTitle(Lucide.ChartScatter, "Сравнение A/B")
                Spacer(Modifier.height(8.dp))
                val v = if (ta.isNotEmpty() && tb.isNotEmpty()) PerfCalc.compare(ta, tb) else null
                val (text, color) = when {
                    v == null -> "Выберите две серии слева: A — как было, B — что проверяете" to C.Sub
                    v.significant == null -> "Мало замеров: нужно хотя бы по 2 в каждой серии, лучше 3–5" to C.Orange
                    v.significant -> "${name(b)} ${if (v.diff < 0) "быстрее" else "медленнее"} на %.2f с: больше погрешности (±%.2f с)".format(kotlin.math.abs(v.diff), v.margin) to
                        (if (v.diff < 0) C.Green else C.Red)
                    else -> "Разница %.2f с — в пределах погрешности (±%.2f с): разницы не видно, или нужно больше замеров".format(v.diff, v.margin) to C.Text
                }
                T(text, 16.sp, color, FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (ta.isNotEmpty() || tb.isNotEmpty()) SeriesPlot(ta, tb, Modifier.fillMaxSize())
                }
                Spacer(Modifier.height(6.dp))
                listOf("A" to (a to ta), "B" to (b to tb)).forEach { (tag, g) ->
                    val st = PerfCalc.stats(g.second) ?: return@forEach
                    Row {
                        T("$tag ", 13.sp, if (tag == "A") C.Blue else C.Orange, FontWeight.Bold)
                        T("${name(g.first)}: среднее %.2f с, разброс ±%.2f с (%d шт.), %.2f…%.2f".format(st.mean, st.sd, st.n, st.min, st.max), 12.sp, C.Sub, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(4.dp))
                T("Погрешность дана с запасом 95 %: разница меньше неё может быть случайной.", 10.sp, C.Sub)
            }
        },
        0.9f to { m ->
            Panel(m.verticalScroll(rememberScrollState())) {
                PanelTitle(Lucide.Gauge, "Как сравнивать")
                Spacer(Modifier.height(8.dp))
                T("Новые замеры: " + (Repo.settings.perfLabel.ifEmpty { "без метки" }) + Repo.settings.perfNote.let { if (it.isEmpty()) "" else " · $it" }, 14.sp, weight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                ActionButton("Сменить метку", true) { editLabel = true }
                Spacer(Modifier.height(10.dp))
                T("• Перед новой серией сбросьте ЭБУ (клемма АКБ на 10–15 минут) и прогрейте одинаково: иначе коррекции и IAM смешают результаты.\n" +
                    "• Один и тот же участок, в обе стороны (ветер и уклон), чередуйте A и B.\n" +
                    "• Хотя бы 3–5 замеров в серии; одинаковые бак, пассажиры, давление в шинах.\n" +
                    "• Замеры с пометками (газ не в пол, уклон больше 1 %, пропуски) в сравнение не идут.\n" +
                    "• Поправка на погоду пересчитывает время к 25 °C и 99 кПа по IAT и давлению из ЭБУ; у турбомотора с регулировкой наддува она завышена — сравнивайте в похожую погоду.",
                    12.sp, C.Sub)
            }
        },
    )
    if (editLabel) RunLabelDialog(null) { editLabel = false }
}

/** The numbers of a chart's axes in the size of the captions around it. */
@Composable
internal fun rememberAxisInk(): AxisInk {
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { LocalCar.current.secondary.toPx() }
    return remember(px) { AxisInk(px) }
}

/** The times of two series as dots on one axis, each with its mean and ±1 scatter. */
@Composable
private fun SeriesPlot(a: List<Double>, b: List<Double>, modifier: Modifier) {
    val all = a + b
    val lo = all.min() - 0.1; val hi = all.max() + 0.1
    val ink = rememberAxisInk()
    Canvas(modifier) {
        // the letters in a margin of their own, the seconds centred under their lines
        val left = maxOf(ink.width("A"), ink.width("B")) + 8.dp.toPx()
        val foot = size.height - ink.line - 2.dp.toPx()
        val w = size.width - left - 8.dp.toPx()
        fun x(v: Double) = left + ((v - lo) / (hi - lo)).toFloat() * w
        val step = maxOf(0.1, roundStep(hi - lo, (w / (ink.width("00.0") * 1.6f)).toInt().coerceIn(1, 10)))
        val ticks = generateSequence(kotlin.math.ceil(lo / step - 1e-6) * step) { it + step }.takeWhile { it <= hi }.toList()
        val texts = ticks.map { "%.1f".format(it) }
        ticks.forEach { drawLine(C.Border, Offset(x(it), 0f), Offset(x(it), foot), 1f) }
        spacedLabels(ticks.map(::x), texts.map(ink::width), size.width, 6.dp.toPx()).forEachIndexed { i, lx ->
            if (lx != null) ink.draw(this, texts[i], lx, size.height - ink.line / 2, C.Sub)
        }
        val half = minOf(foot / 7f, 26.dp.toPx())
        listOf(a to C.Blue, b to C.Orange).forEachIndexed { row, (l, c) ->
            if (l.isEmpty()) return@forEachIndexed
            val y = foot * (row + 1) / 3f
            val st = PerfCalc.stats(l)!!
            drawRect(c.copy(alpha = 0.18f), Offset(x(st.mean - st.sd), y - half), Size((x(st.mean + st.sd) - x(st.mean - st.sd)).coerceAtLeast(2f), half * 2))
            drawLine(c, Offset(x(st.mean), y - half * 1.15f), Offset(x(st.mean), y + half * 1.15f), 2.dp.toPx())
            l.forEach { drawCircle(c, minOf(half * 0.4f, 6.dp.toPx()), Offset(x(it), y)) }
            ink.draw(this, if (row == 0) "A" else "B", 0f, y, c)
        }
    }
}

// ---- spool

/** The engine speed and the boost of now, apart from the panel around them: a new reading redraws these two. */
@Composable
private fun SpoolNow(pulling: Boolean) {
    val live = Repo.live.collectAsState()
    val rpm by rememberDigits { orDash(live.value.rpm) }
    val boost by rememberDigits { live.value.gaugeKpa?.let { "%+.2f бар".format(it / 100f) } ?: "—" }
    FitValue(rpm, "об/мин", 48f, Modifier.fillMaxWidth().height(64.dp), if (pulling) C.Violet else C.Text)
    T("наддув $boost", 18.sp)
}

/** «Спул»: the rpm where the boost comes, tested now and then the same way, and how it moved over the months. */
@Composable
fun SpoolTab() {
    val p by Repo.perf.collectAsState()
    val sp = p.spool
    var picked by remember { mutableStateOf<Long?>(null) }
    val test = sp.tests.firstOrNull { it.timeMs == picked } ?: sp.tests.firstOrNull()
    // only tests in the same gear compare: the engine speed per km/h within 8 %
    val same = test?.rpmPerKmh?.let { k -> sp.tests.filter { t -> t.rpmPerKmh != null && kotlin.math.abs(t.rpmPerKmh / k - 1) < 0.08f } } ?: emptyList()
    val drift = PerfCalc.spoolDrift(same.reversed().mapNotNull { it.rpm1 ?: it.rpm0 })
    val first = same.lastOrNull()?.takeIf { it != test }
    PerfColumns(
        1f to { m ->
            Panel(m) {
                PanelTitle(Lucide.Gauge, "Тест спула")
                Spacer(Modifier.height(8.dp))
                // the words scroll on a low screen and the button stays: it was squeezed to an empty bar there
                Column(Modifier.weight(1f).fillMaxWidth().cueScroll(null)) {
                T(when {
                    sp.pulling -> "Держите газ в полу до ~4500 об/мин"
                    sp.armed -> "Ровная дорога, 4-я передача, 1500–2000 об/мин — и газ в пол до ~4500"
                    else -> "Раз в месяц один и тот же тест: на 4-й передаче с 1500–2000 об/мин газ в пол. Приложение запишет, на каких оборотах пришли 0 и 1 бар."
                }, 13.sp, if (sp.armed) C.Green else C.Sub)
                if (sp.hint.isNotEmpty()) T(sp.hint, 13.sp, C.Orange)
                Spacer(Modifier.height(12.dp))
                SpoolNow(sp.pulling)
                Spacer(Modifier.height(12.dp))
                test?.let { t ->
                    T("Последний: 1 бар на ${t.rpm1 ?: "—"} об/мин", 16.sp, weight = FontWeight.SemiBold)
                    T("0 бар на ${t.rpm0 ?: "—"}" + (t.rpmTarget?.let { " · цель ${"%.2f".format((t.targetKpa ?: 0f) / 100f)} бар на $it" } ?: "") +
                        " · пик %.2f бар".format(t.peakKpa / 100f), 13.sp, C.Sub)
                }
                }
                Spacer(Modifier.height(8.dp))
                ActionButton(if (sp.armed) "Отменить тест" else "Начать тест", true, danger = sp.armed) { Spool.arm(!sp.armed) }
            }
        },
        1.3f to { m ->
            Panel(m) {
                PanelTitle(Lucide.ChartScatter, "Наддув по оборотам")
                Spacer(Modifier.height(6.dp))
                if (drift != null) T(if (drift >= 300) "Спул сместился вверх на $drift об/мин: проверьте впуск на утечки (тест дымом), вестгейт и соленоид наддува"
                    else "Спул стабилен: %+d об/мин к первым тестам".format(drift), 13.sp, if (drift >= 300) C.Red else C.Green)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (test != null && test.curve.size >= 2) SpoolPlot(test, first, Modifier.fillMaxSize())
                    else T("Здесь будет кривая наддува по оборотам", 13.sp, C.Sub)
                }
                if (test != null && test.curve.size >= 2) Row {
                    T("— этот тест   ", 12.sp, C.Violet)
                    if (first != null) T("— первый на той же передаче", 12.sp, C.Sub)
                }
            }
        },
        0.9f to { m ->
            Panel(m) {
                PanelTitle(Lucide.Ruler, "История спула")
                Spacer(Modifier.height(6.dp))
                if (sp.tests.isEmpty()) T("Тестов ещё нет", 13.sp, C.Sub)
                LazyColumn(Modifier.weight(1f)) {
                    items(sp.tests, key = { it.timeMs }) { t -> SpoolRow(t, t == test) { picked = t.timeMs } }
                }
            }
        },
    )
}

@Composable
private fun SpoolRow(t: SpoolTest, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (on) C.Purple.copy(alpha = 0.2f) else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            T(SimpleDateFormat("dd.MM.yy HH:mm", Locale.getDefault()).format(Date(t.timeMs)) +
                listOfNotNull(t.iatC?.let { "  ·  IAT $it°" }, t.rpmPerKmh?.let { kg.forester.sg.data.DistanceUnits.label("  ·  %.0f об/км/ч".format(kg.forester.sg.data.DistanceUnits.perSpeed(it))) }).joinToString("") +
                if (t.demo) "  ·  демо" else "", 11.sp, C.Sub, maxLines = 1)
            T("0 бар ${t.rpm0 ?: "—"}  ·  1 бар ${t.rpm1 ?: "—"}" + (t.rpmTarget?.let { "  ·  цель $it" } ?: ""), 13.sp, maxLines = 1)
        }
        var ask by remember(t.timeMs) { mutableStateOf(false) }
        IconTap(Lucide.X, "Удалить", { ask = true }, tint = C.Sub, iconSize = 20.dp)
        if (ask) ConfirmDialog(
            "Удалить тест спула?", "Тест от ${SimpleDateFormat("dd.MM.yy HH:mm", Locale.getDefault()).format(Date(t.timeMs))} вместе с кривой наддува. Вернуть его будет нельзя.",
            "Удалить", { Spool.delete(t.timeMs) }, { ask = false },
        )
    }
}

@Composable
private fun SpoolPlot(t: SpoolTest, ref: SpoolTest?, modifier: Modifier) {
    val violet = C.Violet
    val ink = rememberAxisInk()
    Canvas(modifier) {
        val pts = t.curve + (ref?.curve ?: emptyList())
        val r0 = (pts.minOf { it.rpm } / 500) * 500f; val r1 = maxOf(r0 + 500f, pts.maxOf { it.rpm }.toFloat())
        val k0 = minOf(-60f, pts.minOf { it.kpa }); val k1 = maxOf(120f, pts.maxOf { it.kpa } + 10f)
        val levels = listOf(0f to "0 бар", 100f to "1 бар")
        val left = levels.maxOf { ink.width(it.second) } + 6.dp.toPx()
        val foot = size.height - ink.line - 2.dp.toPx()
        fun x(r: Int) = left + (r - r0) / (r1 - r0) * (size.width - left)
        fun y(k: Float) = foot - (k - k0) / (k1 - k0) * foot
        for ((k, text) in levels) {
            drawLine(C.Border, Offset(left, y(k)), Offset(size.width, y(k)), 2f)
            ink.draw(this, text, left - 6.dp.toPx(), y(k), C.Sub, android.graphics.Paint.Align.RIGHT)
        }
        val ticks = (r0.toInt()..r1.toInt() step 500).toList()
        ticks.forEach { drawLine(C.Border, Offset(x(it), 0f), Offset(x(it), foot), 1f) }
        spacedLabels(ticks.map(::x), ticks.map { ink.width("$it") }, size.width, 8.dp.toPx()).forEachIndexed { i, lx ->
            if (lx != null) ink.draw(this, "${ticks[i]}", lx, size.height - ink.line / 2, C.Sub)
        }
        fun line(c: List<kg.forester.sg.service.SpoolPt>, color: Color, w: Float) {
            val path = Path()
            c.forEachIndexed { i, q -> if (i == 0) path.moveTo(x(q.rpm), y(q.kpa)) else path.lineTo(x(q.rpm), y(q.kpa)) }
            drawPath(path, color, style = Stroke(w))
        }
        ref?.let { line(it.curve, C.Sub, 2.5f) }
        line(t.curve, violet, 4f)
        for (rp in listOfNotNull(t.rpm0, t.rpm1)) drawCircle(C.Orange, 4.dp.toPx(), Offset(x(rp), y(if (rp == t.rpm0) 0f else 100f)))
    }
}

// ---- dyno

/** A pull in the list: tap to show it, the second icon compares with it (orange when it is the one compared with). */
@Composable
fun DynoRow(r: DynoRun, gear: Int?, view: DynoStore.View?, on: Boolean, compared: Boolean, onClick: () -> Unit, onCompare: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (on) C.Purple.copy(alpha = 0.2f) else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            T(SimpleDateFormat("dd.MM.yy HH:mm", Locale.getDefault()).format(Date(r.startMs)) +
                listOfNotNull(gear?.let { "  ·  $it-я" }, r.label?.let { "  ·  «$it»" }).joinToString(""), 11.sp, C.Sub, maxLines = 1)
            val hp = view?.curve?.maxByOrNull { it.hp }
            val nm = view?.curve?.maxByOrNull { it.nm }
            T(if (hp != null && nm != null) "≈ %.0f л.с.  ·  ≈ %.0f Н·м".format(hp.hp, nm.nm) else " ", 13.sp, maxLines = 1)
        }
        IconTap(Lucide.GitCompareArrows, "Сравнить", onCompare, tint = if (compared) C.Orange else C.Sub, iconSize = 22.dp)
        var ask by remember(r.startMs) { mutableStateOf(false) }
        IconTap(Lucide.X, "Удалить", { ask = true }, tint = C.Sub, iconSize = 20.dp)
        if (ask) ConfirmDialog(
            "Удалить заезд на диностенде?", "Заезд от ${SimpleDateFormat("dd.MM.yy HH:mm", Locale.getDefault()).format(Date(r.startMs))} уйдёт вместе с кривой. Вернуть его будет нельзя.",
            "Удалить", onDelete, { ask = false },
        )
    }
}

/**
 * Counts pulls again with another mass: the one shown, any chosen or all. The samples and the mass a run was driven
 * with stay as they are ([DynoStore.recount]), so «Вернуть массу заезда» takes it back. [onRecount] with null = back.
 */
@Composable
fun DynoRecountDialog(runs: List<DynoRun>, shown: DynoRun?, onRecount: (List<DynoRun>, Float?) -> Unit, onClose: () -> Unit) {
    var mass by remember { mutableStateOf(Repo.settings.massKg.toString()) }
    var chosen by remember { mutableStateOf(setOfNotNull(shown?.startMs)) }
    val kg = mass.toFloatOrNull()?.takeIf { it in 600f..4000f }
    val picked = runs.filter { it.startMs in chosen }
    CarAlertDialog(
        onDismissRequest = onClose,
        containerColor = C.CardHi, textScrolls = false,
        title = { T("Пересчитать заезды", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 460.dp)) {
                T("Мощность и момент выбранных заездов посчитаются заново с этой массой. Записанные замеры не меняются, вернуть прежнюю массу можно в любой момент.", 13.sp, C.Sub)
                Spacer(Modifier.height(8.dp))
                NumberField("Масса машины с водителем, кг", mass) { mass = it }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallAction("Выбрать все", null) { chosen = runs.map { it.startMs }.toSet() }
                    SmallAction("Снять выбор", null, C.Sub) { chosen = emptySet() }
                    if (picked.any { it.recountKg != null }) SmallAction("Вернуть массу заезда", null, C.Orange) { onRecount(picked, null); onClose() }
                }
                Spacer(Modifier.height(6.dp))
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(runs, key = { it.startMs }) { r ->
                        val on = r.startMs in chosen
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = LocalMinTap.current).clip(RoundedCornerShape(10.dp))
                                .background(if (on) C.Purple.copy(alpha = 0.2f) else Color.Transparent)
                                .clickable { chosen = if (on) chosen - r.startMs else chosen + r.startMs }.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(20.dp)) { if (on) Icon(Lucide.Check, null, tint = C.Violet, modifier = Modifier.size(20.dp)) }
                            Spacer(Modifier.width(8.dp))
                            T(SimpleDateFormat("dd.MM.yy HH:mm", Locale.getDefault()).format(Date(r.startMs)) + (r.label?.let { "  ·  «$it»" } ?: ""),
                                13.sp, maxLines = 1, modifier = Modifier.weight(1f))
                            T(dynoMass(r), 12.sp, C.Sub, maxLines = 1)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ if (kg != null) { onRecount(picked, kg); onClose() } }, enabled = kg != null && picked.isNotEmpty()) {
                T("Пересчитать: ${picked.size}", 15.sp, if (kg != null && picked.isNotEmpty()) C.Violet else C.Sub)
            }
        },
        dismissButton = { TextButton(onClose) { T("Отмена", 15.sp, C.Sub) } },
    )
}

// ---- the run under the graph

/** Peak G, 60 ft, the shifts and where the speed came from, in one line. */
fun runFacts(run: PerfRun, m: Measured?): String = listOfNotNull(
    run.peakG?.let { "пик %.2f g".format(it) },
    run.results["18m"]?.let { "60 футов %.2f с".format(it) },
    // the same standing interval as a drag strip or Dragy times it, from one foot of roll-out
    run.results.keys.filter { PerfCalc.isRollout(it) && it.removeSuffix(PerfCalc.ROLLOUT).endsWith(Interval.MI) == kg.forester.sg.data.DistanceUnits.miles }.let { ks -> ks.firstOrNull { it == PerfCalc.headline + PerfCalc.ROLLOUT } ?: ks.firstOrNull() }
        ?.let { k -> "${resultShort(k.removeSuffix(PerfCalc.ROLLOUT))} с roll-out 1 фут %.2f с".format(run.results[k]) },
    m?.shifts?.takeIf { it.isNotEmpty() }?.let { s -> "переключения " + s.joinToString(" / ") { "%.2f".format(it.sec) } + " с" },
    run.source.takeIf { it.isNotEmpty() },
).joinToString("  ·  ")

/** The flags of [run] with a warning sign, if there are any. */
@Composable
fun RunFlags(run: PerfRun, keys: List<String>) {
    val line = flagsLine(run, keys) ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Lucide.TriangleAlert, null, tint = C.Orange, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        T(line, 12.sp, C.Orange, maxLines = 2)
    }
}

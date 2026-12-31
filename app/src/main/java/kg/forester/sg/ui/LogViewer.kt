package kg.forester.sg.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.composables.icons.lucide.*
import kg.forester.sg.data.LogBlocks
import kg.forester.sg.data.LogGrid
import kg.forester.sg.data.LogReader
import kg.forester.sg.data.LogRole
import kg.forester.sg.data.emptyCells
import kg.forester.sg.data.logHoles
import kg.forester.sg.data.Repo
import kg.forester.sg.service.LogColumns
import kg.forester.sg.service.LogCompare
import kg.forester.sg.service.LogRate
import kg.forester.sg.service.LogReview
import kg.forester.sg.service.Pauses
import kg.forester.sg.service.PullFinder
import kg.forester.sg.service.RateText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One numeric column of a CSV log; NaN where the cell was empty; [holes]: before which rows the line breaks (see logHoles). */
private class LogSeries(
    val key: String, val title: String, val unit: String, val group: String, val v: FloatArray, private val holes: java.util.BitSet,
    /** What it is, on the first column of the log that is that. */
    val role: LogRole? = null,
    /** Empty cells among its numbers (see emptyCells). */
    private val patchy: Boolean = false,
) {
    /** The same in another unit. */
    fun times(k: Float, unit: String) = LogSeries(key, title, unit, group, FloatArray(v.size) { v[it] * k }, holes, role, patchy)
    /** The same with what its empty cells ask for, the rows being at [t]. */
    fun over(t: DoubleArray): LogSeries =
        if (nowAndThen) this else emptyCells(v, t, holes)?.let { LogSeries(key, title, unit, group, v, it, role, patchy = true) } ?: this
    // worked out off the main thread for the table, which needs all of them at once
    val blocks by lazy(LazyThreadSafetyMode.PUBLICATION) { LogBlocks(v, holes) }
    val decimals by lazy(LazyThreadSafetyMode.PUBLICATION) { LogGrid.decimals(v) }
    /** Timing taken away for knock, or the IAM: in the table less of it is redder. */
    val kind = when {
        KNOCK.containsMatchIn(key) || KNOCK.containsMatchIn(title) -> LogGrid.Kind.KNOCK
        IAM.containsMatchIn(key) || IAM.containsMatchIn(title) -> LogGrid.Kind.IAM
        else -> LogGrid.Kind.PLAIN
    }
    /** Read now and then, with empty cells between (the gearbox's, the ones ticked on «Датчики»): a thin line joins the reads. */
    val nowAndThen get() = patchy || group == LogColumns.GEARBOX || group == TICKED_ECU || group == TICKED_TCU
}

/**
 * A CSV log read back: [t] seconds from the first line, [startMs] the wall clock of the first line if known;
 * [sep] the file's separator (to cut a piece of the file out the same way); [rate] how often it has a row and its pauses
 * (null for battery.csv and knock.csv, whose records are minutes and days apart); [seconds]: they matter in a record's time; [pulls] its full-throttle pulls, null when it has no revs or
 * no gas to tell them by.
 */
private class LogData(
    val t: DoubleArray, val startMs: Long?, val series: List<LogSeries>, val sep: Char = ',',
    val rate: LogRate? = null, val pulls: PullFinder.Found? = null, val seconds: Boolean = rate != null,
    /** «Разбор»: null when the file is too short for one or has no revs. */
    val review: LogReview.Review? = null,
) {
    val duration get() = if (t.isEmpty()) 0.0 else t.last() - t.first()
    val rpm get() = of(LogRole.RPM)?.v
    fun of(role: LogRole) = series.firstOrNull { it.role == role }

    /**
     * How far in the charts go: 256 times, and down to [SHORTEST_S] whatever the length of the drive: on an hour's log 256
     * times was 14 s, two pulls in one window.
     */
    val maxZoom get() = if (rate == null) MAX_ZOOM else maxOf(MAX_ZOOM, (duration / SHORTEST_S).toFloat())

    private companion object {
        const val MAX_ZOOM = 256f
        const val SHORTEST_S = 4.0
    }
}

/** The groups of the parameters ticked on «Датчики». */
private const val TICKED_ECU = "Датчики ЭБУ"
private const val TICKED_TCU = "Датчики АКПП"

private val KNOCK = Regex("(?i)fbkc|flkc|knock_deg|max_pull|knock corr|knock learn|детонац")
private val IAM = Regex("(?i)\\b[id]am\\b|advance multiplier")

/** The colour of the chart in place [i] of up to [LogGrid.MOST_CHARTS]. Red is kept for what is wrong. */
private fun laneColor(i: Int): Color = when (i.coerceAtLeast(0) % LogGrid.MOST_CHARTS) {
    0 -> C.Blue; 1 -> C.Orange; 2 -> C.Green; 3 -> C.Violet
    4 -> Color(0xFF15AABF); 5 -> Color(0xFFE64980); 6 -> C.Yellow; else -> Color(0xFFB08968)
}

/** How the viewer was left, for the next log opened in this run of the app: several drives are gone through one by one. */
private object LogLook {
    var picked = emptyList<String>()
    var overview: String? = null
    var side = true
    var table = false
    /** The table's rows; null: every parameter of the log. */
    var rows: Set<String>? = null
}

private fun pullsOf(t: DoubleArray, series: List<LogSeries>): PullFinder.Found? =
    PullFinder.find(t, series.filter { it.role != null }.associate { it.role!! to PullFinder.Column(it.v, it.unit) })

/**
 * Reads a log the app wrote (or battery.csv), or a CSV from elsewhere: the time column, then the numeric ones
 * become charts. Another program's file may use ; or tabs, a decimal comma, units in brackets and clock times.
 */
private fun readLog(f: File, rr: Map<String, kg.forester.sg.ssm.RrParam> = emptyMap(), car: LogReview.Car = LogReview.Car()): LogData {
    val tb = LogReader.read({ f.bufferedReader() }, f.length()) ?: return LogData(DoubleArray(0), null, emptyList())
    val head = tb.head
    val ms = tb.ms
    // the wall clock: epoch ms in the first column, else (ms from the start there) the start in the file name
    val wall = ms[0].takeIf { it > 1_000_000_000_000L }
        ?: Regex("\\d{4}-\\d{2}-\\d{2}[_ ]\\d{2}-\\d{2}-\\d{2}").find(f.name)?.value
            ?.let { runCatching { SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).parse(it.replace(' ', '_'))?.time }.getOrNull() }
            ?.let { it + ms[0] }
    val t = DoubleArray(ms.size) { (ms[it] - ms[0]) / 1000.0 }
    val rate = Pauses.of(t)
    val holes = logHoles(t, rate?.limitS ?: (Pauses.MIN_MS / 1000.0))
    // battery.csv: a type per line (resting / crank / charging) — the voltage and the further numbers of each type
    val types = tb.words
    if (types != null) {
        val vi = head.indexOf("volts")
        fun col(name: String) = head.indexOf(name)
        fun series(key: String, title: String, unit: String, group: String, type: String, c: Int, k: Float = 1f): LogSeries? {
            val from = tb.column(c) ?: return null
            val v = FloatArray(from.size) { i -> if (types[i] == type) from[i] * k else Float.NaN }
            return if (v.all { it.isNaN() }) null else LogSeries(key, title, unit, group, v, holes)
        }
        val list = listOfNotNull(
            series("resting", "Напряжение покоя", "В", "Покой", "resting", vi),
            series("parked", "Стояла перед замером", "ч", "Покой", "resting", col("parked_h")),
            series("soc", "Заряд по покою", "%", "Покой", "resting", col("soc_pct")),
            series("crank", "Минимум при пуске", "В", "Пуск", "crank", vi),
            series("crank_s", "Крутил стартер", "с", "Пуск", "crank", col("extra"), 0.001f),
            series("recovery", "До 13.2 В после пуска", "с", "Пуск", "crank", col("recovery_s")),
            series("crank_rpm", "Обороты прокрутки", "об/мин", "Пуск", "crank", col("crank_rpm")),
            series("crank_t", "Темп. впуска при пуске", "°C", "Пуск", "crank", col("intake_c")),
            series("charging", "Заряд, среднее", "В", "Генератор", "charging", vi),
            series("idle_v", "На холостых", "В", "Генератор", "charging", col("idle_v")),
            series("rev_v", "На 1800–3500 об/мин", "В", "Генератор", "charging", col("rev_v")),
            series("min_v", "Минимум за поездку", "В", "Генератор", "charging", col("min_v")),
            series("max_v", "Максимум за поездку", "В", "Генератор", "charging", col("max_v")),
            // 0 stands for an ECU that doesn't report it (DeadValue): no line then
            series("duty", "Загрузка генератора", "%", "Генератор", "charging", col("extra"))?.takeIf { d -> d.v.any { it > 0f } },
        )
        return LogData(t, wall, list)
    }
    if (!tb.own) {
        // a file from another program: every numeric column but the time, the unit from its header
        val taken = HashSet<LogRole>()
        val list = head.indices.filter { it != tb.timeCol }.mapNotNull { c ->
            val v = tb.column(c) ?: return@mapNotNull null
            val (name, unit) = kg.forester.sg.data.CsvRead.nameAndUnit(head[c])
            val told = unit.ifBlank { LogRole.pressureUnit(name, unit, v) ?: "" }
            LogSeries("c$c ${head[c]}", name.replace('_', ' ').trim().ifEmpty { "#${c + 1}" }, kg.forester.sg.data.CsvRead.unitRu(told), "Из файла", v, holes,
                LogRole.of(name, told)?.takeIf { taken.add(it) })
        }
        // the pulls of a RomRaider log are found as well as ours (up to beta32 only a log of ours had the button)
        val pulls = if (rate == null) null else pullsOf(t, list)
        val review = if (rate == null) null else reviewOf(t, pulls, car) { key ->
            LogRole.ofKey(key)?.let { r -> list.firstOrNull { it.role == r }?.let { LogRole.metric(r, it.v, it.unit) } }
        }
        return LogData(t, wall, list, tb.sep, rate, pulls, review = review)
    }
    val known = LogColumns.all.associateBy { it.key }
    // a log written with «Полные названия столбцов» reads as one with the short ones
    val keys = head.map { LogColumns.keyOf(it) }.toSet()
    // before the columns are turned into the driver's units below, which is done in place
    val review = if ("max_pull_deg" in keys || rate == null) null else {
        val at = head.withIndex().drop(1).associate { (i, h) -> LogColumns.keyOf(h) to i }
        val col = { key: String -> at[key]?.let(tb::column) }
        reviewOf(t, PullFinder.find(t, col("rpm"), col("pedal_pct"), col("throttle_pct"), col("boost_kpa"), col("fbkc_deg"), col("wideband_afr") ?: col("afr"), null), car, col)
    }
    val series = (1 until head.size).mapNotNull { c ->
        // a RomRaider parameter that repeats a regular column (older logs wrote both): shown once, under the regular name
        val param = Regex("^([PE]\\d+) ").find(head[c].trim())?.groupValues?.get(1)?.let { rr[it] }
        if (param != null && LogColumns.twinOf(param) in keys) return@mapNotNull null
        // a pre-1999 unit's block, «SSM1_MB_QA Airflow sensor voltage В»; one that repeats a regular column is left out as above
        val old = kg.forester.sg.ssm.SsmP1Defs.ofHeader(head[c])
        if (old != null && kg.forester.sg.ssm.SsmP1Defs.column(old.first) in keys) return@mapNotNull null
        // the second clock at the end (the wall clock, or ms from the start in 0.9-beta21's logs) is no chart
        if (head[c].trim() == LogColumns.EPOCH_MS || head[c].trim() == LogColumns.T_MS) return@mapNotNull null
        val v = tb.column(c) ?: return@mapNotNull null
        val key = LogColumns.keyOf(head[c])
        val col = known[key]
        val unit = LogColumns.unit(key)
        // the file stays in metric; a chart of it speaks the driver's unit
        fun shownValues(u: String): FloatArray {
            kg.forester.sg.data.DistanceUnits.kindOf(u)?.let { k -> for (i in v.indices) if (!v[i].isNaN()) v[i] = kg.forester.sg.data.DistanceUnits.shown(k, v[i]) }
            return v
        }
        when {
            // the file has it from 0 to 1 whatever the driver chose to see
            col != null && key == "iam" && kg.forester.sg.data.IamScale.sixteen -> LogSeries(key, col.title, "", col.group, v, holes).times(16f, kg.forester.sg.data.IamScale.OF16)
            col != null -> LogSeries(key, col.title.substringBefore(","), kg.forester.sg.data.DistanceUnits.kindOf(unit)?.let(kg.forester.sg.data.DistanceUnits::unit) ?: unit, col.group, shownValues(unit), holes, LogRole.ofKey(key))
            // the mixture asked for, in the unit of the file's own AFR column, to be read beside it
            param != null && param.mixture -> LogSeries(key, param.name, "AFR", if (param.target == 2) TICKED_TCU else TICKED_ECU,
                FloatArray(v.size) { i -> if (v[i].isNaN()) v[i] else param.afr(v[i].toDouble()).toFloat() }, holes)
            // a RomRaider parameter ticked on «Датчики»: "P12 Name units"
            param != null -> LogSeries(key, param.name, param.shownUnit, if (param.target == 2) TICKED_TCU else TICKED_ECU, shownValues(param.unitsRu), holes)
            old != null -> LogSeries(key, old.second, old.third, TICKED_ECU, shownValues(old.third), holes)
            Regex("^[PE]\\d+ ").containsMatchIn(key) -> LogSeries(key, key.substringAfter(' '), "", TICKED_ECU, v, holes)
            key in kg.forester.sg.data.KnockFile.TITLES -> kg.forester.sg.data.KnockFile.TITLES.getValue(key).let { (name, u) -> LogSeries(key, name, u, "Зажигание и детонация", v, holes) }
            else -> LogSeries(key, key, "", "Прочее", v, holes)
        }
    }.map { it.over(t) }
    // the journal of pulls is a row for each of them, not a recording: no rate, no pauses, no full-throttle runs in it
    if ("max_pull_deg" in keys) return LogData(t, wall, series, tb.sep, seconds = true)
    val pulls = pullsOf(t, series)
    return LogData(t, wall, series, tb.sep, rate, pulls, review = review)
}

/** Nor may what it is told about the car: the log opens with the defaults then. */
private fun carOf(ctx: android.content.Context): LogReview.Car =
    runCatching { kg.forester.sg.service.RulesHost.logCar(ctx) }.onFailure { kg.forester.sg.ssm.SsmTrace.log("log review, the car: $it") }.getOrDefault(LogReview.Car())

/** The review must not cost the log itself: whatever goes wrong in it, the charts are shown. */
private fun reviewOf(t: DoubleArray, pulls: PullFinder.Found?, car: LogReview.Car, col: (String) -> FloatArray?): LogReview.Review? =
    runCatching { LogReview.of(t, pulls, car, col) }.onFailure { kg.forester.sg.ssm.SsmTrace.log("log review: $it") }.getOrNull()

private fun groupIcon(g: String): ImageVector = when (g) {
    "Двигатель" -> Lucide.Gauge
    "Топливо" -> Lucide.Fuel
    "Зажигание и детонация" -> Lucide.Zap
    "Наддув" -> Lucide.Fan
    "GPS" -> Lucide.Satellite
    "Перегрузки" -> Lucide.Crosshair
    "АКПП" -> Lucide.Cog
    "Уровень топлива" -> Lucide.Droplets
    "Датчики ЭБУ" -> Lucide.ListChecks
    "Покой" -> Lucide.Moon
    "Пуск" -> Lucide.Zap
    "Генератор" -> Lucide.BatteryCharging
    else -> Lucide.Activity
}

private fun clock(s: Double): String {
    val x = s.toLong().coerceAtLeast(0)
    return if (x >= 3600) "%d:%02d:%02d".format(x / 3600, x / 60 % 60, x % 60) else "%d:%02d".format(x / 60, x % 60)
}

private fun num(v: Float): String = when {
    v.isNaN() -> "—"
    kotlin.math.abs(v) >= 100 -> "%.0f".format(v)
    kotlin.math.abs(v) >= 10 -> "%.1f".format(v)
    else -> "%.2f".format(v)
}

/** "512 Б", "41 КБ", "3.2 МБ". */
fun fileSize(b: Long): String = when {
    b < 1024 -> "$b Б"
    b < 1024 * 1024 -> "${b / 1024} КБ"
    else -> "%.1f МБ".format(b / 1048576.0)
}

/**
 * Work on a file off the main thread (a drive's log is 13 MB an hour: copied in the tap itself, the app stood still for
 * it), then what it says as a toast. It is not dropped when the screen is left meanwhile: half a file is worse than none.
 */
private fun CoroutineScope.fileWork(ctx: Context, work: () -> String) {
    launch(NonCancellable) { say(ctx, withContext(Dispatchers.IO) { work() }) }
}

private fun say(ctx: Context, text: String) = android.widget.Toast.makeText(ctx, kg.forester.sg.data.tr(text), android.widget.Toast.LENGTH_LONG).show()

/** Hands the file to another app (Telegram, mail, Drive…) through a copy in the shared cache folder. */
private fun CoroutineScope.shareLog(ctx: Context, f: File) {
    launch(NonCancellable) {
        runCatching {
            val copy = withContext(Dispatchers.IO) { f.copyTo(File(File(ctx.cacheDir, "share").apply { mkdirs() }, f.name), overwrite = true) }
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", copy)
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Отправить лог")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { kg.forester.sg.ssm.SsmTrace.log("log share: $it") }
    }
}

private val LOG_NAME = Regex("""^(\d{4})-(\d{2})-(\d{2})_(\d{2})-(\d{2})(?:-\d{2})?(.*)\.csv$""")

/** A drive's log as the list shows it: «17.11.2026 16:00» for «2026-11-17_16-00-15.csv»; any other file keeps its name. */
fun logLabel(name: String): String {
    val m = LOG_NAME.matchEntire(name) ?: return name
    val (y, mo, d, h, mi, rest) = m.destructured
    return "$d.$mo.$y $h:$mi" + rest.trim('_', '-', ' ').let { if (it.isEmpty()) "" else " · $it" }
}

/** The log being written right now, which cannot be deleted. */
@Composable
private fun beingWritten(file: File) = kg.forester.sg.data.Repo.logFile.collectAsState().value == file.name ||
    kg.forester.sg.data.Repo.defogLogFile.collectAsState().value == file.name ||
    kg.forester.sg.service.HandLog.file.collectAsState().value == file.name

private fun CoroutineScope.saveWhole(ctx: Context, file: File) { askMemory(ctx)?.let { say(ctx, it) } ?: fileWork(ctx) { saveLog(ctx, file) } }

/**
 * Saves the file to «Загрузки/CarPulse», shares it, and (with [onDeleted]) deletes it after a confirmation;
 * the log being written right now cannot be deleted.
 */
@Composable
fun LogFileActions(file: File, onDeleted: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val writing = beingWritten(file)
    var ask by remember(file) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    IconTap(Lucide.Download, "Скачать", { scope.saveWhole(ctx, file) }, tint = C.Text)
    IconTap(Lucide.Share2, "Поделиться", { scope.shareLog(ctx, file) }, tint = C.Text)
    if (onDeleted != null) IconTap(Lucide.Trash2, "Удалить", { ask = true }, tint = C.Text, enabled = !writing)
    if (ask) DeleteLogDialog(file, { ask = false }, onDeleted)
}

@Composable
private fun DeleteLogDialog(file: File, onClose: () -> Unit, onDeleted: (() -> Unit)?) {
    val ctx = LocalContext.current
    CarAlertDialog(
        onDismissRequest = onClose,
        containerColor = C.Card, titleContentColor = C.Text, textContentColor = C.Text,
        icon = { Icon(Lucide.Trash2, null, tint = C.Red, modifier = Modifier.size(26.dp)) },
        title = { T("Удалить лог?", 19.sp, weight = FontWeight.SemiBold) },
        text = {
            T("${file.name} (${fileSize(file.length())}) будет удалён с магнитолы. Это нельзя отменить." +
                if (file.name.startsWith("battery")) " Журнал на экране «АКБ» останется, новый файл начнётся с первой записи." else "", 14.sp)
        },
        confirmButton = {
            androidx.compose.material3.TextButton({
                onClose()
                val ok = file.delete()
                android.widget.Toast.makeText(ctx, kg.forester.sg.data.tr(if (ok) "Удалено: ${file.name}" else "Не удалось удалить"), android.widget.Toast.LENGTH_SHORT).show()
                if (ok) onDeleted?.invoke()
            }) { Text("Удалить", color = C.Red) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClose) { Text("Отмена", color = C.Sub) } },
    )
}

/** Android 9 and older give the shared memory by a permission: asked for here, and what to say meanwhile; null when a file can go there. */
private fun askMemory(ctx: Context): String? {
    if (android.os.Build.VERSION.SDK_INT >= 29) return null
    val perm = android.Manifest.permission.WRITE_EXTERNAL_STORAGE
    if (ctx.checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED) return null
    (ctx as? android.app.Activity)?.requestPermissions(arrayOf(perm), 41)
    return "Не удалось сохранить: разрешите доступ к памяти и нажмите ещё раз"
}

/** Copies the log into the public Downloads folder, where a file manager or a USB cable finds it; what to tell the driver. Off the main thread. */
private fun saveLog(ctx: Context, f: File): String = runCatching {
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Downloads.DISPLAY_NAME, f.name)
            put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/csv")
            put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/CarPulse")
        }
        val uri = ctx.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("нет доступа")
        ctx.contentResolver.openOutputStream(uri)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
    } else {
        @Suppress("DEPRECATION")
        val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "CarPulse").apply { mkdirs() }
        f.copyTo(File(dir, f.name), overwrite = true)
    }
    "Сохранено: Загрузки/CarPulse/${f.name}"
}.getOrElse { kg.forester.sg.ssm.SsmTrace.log("log save: $it"); "Не удалось сохранить: ${kg.forester.sg.data.Failure.text(it)}" }

/**
 * The part of a log on the charts: its rows [i0] to [i1], [w0] to [w1] s, and where the [cursor] is in it. The cursor is
 * read by what shows it (the time, the values, its own layer over the curves), not by the viewer: a finger moved over the
 * charts had all of it composed again at every step.
 */
private class LogWindow(val d: LogData, val i0: Int, val i1: Int, val w0: Double, val w1: Double, val cursor: MutableFloatState) {
    val at get() = w0 + cursor.floatValue * (w1 - w0)
    /** The row at the cursor or the next after it. */
    val row get() = lowerBound(d.t, at).coerceIn(0, d.t.size - 1)
    /** The sample of [s] nearest to the cursor (the battery journal has one every few minutes). */
    fun nearest(s: LogSeries): Int? = nearestRow(s.v, d.t, at, row)
    /** The same for a second log laid on the first: nothing past its ends or in a pause of it. */
    fun near(s: LogSeries): Int? = nearest(s)?.takeIf { kotlin.math.abs(d.t[it] - at) <= LogCompare.NEAR_S }
    /** The cursor to where [s] is the highest or the lowest of the window. */
    fun toExtreme(s: LogSeries, highest: Boolean) {
        val i = s.blocks.extreme(i0, i1, highest) ?: return
        cursor.floatValue = ((d.t[i] - w0) / (w1 - w0)).toFloat().coerceIn(0f, 1f)
    }
}

/** The log laid on the one opened: [pull] is its number when a pull was picked, null: the whole of it. */
private class SecondLog(val name: String, val d: LogData, val pull: Int?) {
    private val twins = HashMap<LogSeries, LogSeries?>()
    /** The parameter [s] of the first log in this one. */
    fun twin(s: LogSeries): LogSeries? = twins.getOrPut(s) {
        fun LogSeries.name() = LogCompare.Name(key, title, unit, role)
        if (s in d.series) s
        else LogCompare.twin(s.name(), d.series.map { it.name() })?.let { w -> d.series[w.at].let { if (w.times == 1f) it else it.times(w.times, s.unit) } }
    }
    val theirs get() = pull?.let { d.pulls?.pulls?.getOrNull(it) }
    /** The same with its clock bent to the revs of the pull [mine] of [first]; null when they have no revs in common. */
    fun byRpm(first: LogData, mine: PullFinder.Pull): SecondLog? {
        val t = LogCompare.byRpm(first.t, first.rpm ?: return null, mine, d.t, d.rpm ?: return null, theirs ?: return null) ?: return null
        return SecondLog(name, LogData(t, d.startMs, d.series, d.sep, d.rate, d.pulls), pull)
    }
}

/** What two pulls laid together have to tell: [mine] of the log opened, the second's own clock bent to its revs, their times. */
private class Laid(val mine: PullFinder.Pull, val bent: SecondLog?, val times: LogCompare.Common?)

/** The second log's lines and numbers beside the coloured ones of the first. */
private val SECOND get() = C.Text.copy(alpha = 0.72f)

/** The range of both logs, so that one scale fits the two lines. */
private fun bothStats(a: FloatArray, b: FloatArray?): FloatArray = when {
    b == null || b[0].isNaN() -> a
    a[0].isNaN() -> b
    else -> floatArrayOf(minOf(a[0], b[0]), a[1], maxOf(a[2], b[2]), a[3])
}

/**
 * The log viewer of the «Лог» screen: up to [LogGrid.MOST_CHARTS] parameters on stacked charts over the time of the drive,
 * a cursor that shows the values at one moment (drag over the charts), and an overview strip of the whole file to move the
 * zoomed window. «Таблица» shows the same file in numbers. One thin bar on top and the rest in its menu: on a car screen
 * the bars took what the charts needed. [bare]: the app's header and bottom bar step aside too (not from a dialog, which
 * covers them itself).
 */
@Composable
fun LogViewer(file: File, bare: Boolean = true, onClose: () -> Unit) {
    val ctx = LocalContext.current
    // Back closes the log and returns to the screen it was opened from, not to Home
    androidx.activity.compose.BackHandler(onBack = onClose)
    if (bare) androidx.compose.runtime.DisposableEffect(Unit) {
        kg.forester.sg.data.Repo.logOpen.value = true
        onDispose { kg.forester.sg.data.Repo.logOpen.value = false }
    }
    var data by remember(file) { mutableStateOf<LogData?>(null) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    LaunchedEffect(file) {
        runCatching { withContext(Dispatchers.IO) { readLog(file, kg.forester.sg.ssm.RomRaider.load(ctx).associateBy { it.id }, carOf(ctx)) } }
            .onSuccess { data = it }.onFailure { kg.forester.sg.ssm.SsmTrace.log("log read: $it"); error = if (it is OutOfMemoryError) "лог слишком большой для этой магнитолы" else kg.forester.sg.data.Failure.text(it, "файл испорчен") }
    }
    var picked by remember(file) { mutableStateOf(listOf<String>()) }
    // the window shown: centre and width as fractions of the whole file
    var zoom by remember(file) { mutableStateOf(1f) }
    var centre by remember(file) { mutableStateOf(0.5f) }
    val cursor = remember(file) { mutableFloatStateOf(0.5f) } // 0…1 across the window
    val scope = rememberCoroutineScope()
    // all picked lines on one tall chart (each in its own scale), and a value scale over the whole file
    var together by remember { mutableStateOf(false) }
    var wholeScale by remember { mutableStateOf(false) }
    var table by remember { mutableStateOf(LogLook.table) }
    var brightPicked by remember { mutableStateOf(Repo.settings.logTableBright) }
    val bright = HeatColours.bright(brightPicked, isDark(C.palette))
    var side by remember { mutableStateOf(LogLook.side) }
    var overviewKey by remember { mutableStateOf(LogLook.overview) }
    val grid = remember(file) { TableView() }
    var pickAll by remember(file) { mutableStateOf(false) }
    // the table has a choice of its own: a chart is one of eight, a row one of all
    var rows by remember(file) { mutableStateOf<Set<String>?>(null) }
    var delete by remember(file) { mutableStateOf(false) }
    // another log, or another pull of this one, laid on the charts: its time is moved by [shift] s, by a finger while [sliding]
    var second by remember(file) { mutableStateOf<SecondLog?>(null) }
    var shift by remember(file) { mutableDoubleStateOf(0.0) }
    // where it was laid by itself: what is told is how far it was moved from there
    var laidAt by remember(file) { mutableDoubleStateOf(0.0) }
    var laid by remember(file) { mutableStateOf<Laid?>(null) }
    var byRpm by remember(file) { mutableStateOf(false) }
    var sliding by remember(file) { mutableStateOf(false) }
    var compare by remember(file) { mutableStateOf(false) }
    var review by remember(file) { mutableStateOf(false) }
    val d = data
    if (delete) DeleteLogDialog(file, { delete = false }, onClose)

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val lanes = LogGrid.charts(maxHeight.value)
    val narrow = maxWidth < 860.dp
    val roomy = maxWidth >= 1000.dp
    // beside a navigator: two fingers zoom, the buttons for it have no room
    val tiny = maxWidth < 620.dp
    // a phone held upright: beside the list the table would be one column wide, so there the list opens over it
    val overTable = table && maxWidth < 520.dp
    val beside = side && !overTable
    val fine = fineSp()
    val tall = maxHeight - 130.dp
    // together with the data, not in an effect after it: that showed «Выберите параметры» for a moment at every opening
    var started by remember(file) { mutableStateOf(false) }
    if (d != null && !started) {
        fun List<String>.here() = filter { k -> d.series.any { it.key == k } }
        val pref = listOf("rpm", "speed_kmh", "boost_kpa", "coolant_c", "resting", "crank", "charging", "atf_c") +
            listOf(LogRole.RPM, LogRole.SPEED, LogRole.BOOST).mapNotNull { d.of(it)?.key }
        picked = LogLook.picked.here().take(lanes).ifEmpty { (pref.here() + d.series.map { it.key }).distinct().take(3) }
        rows = LogGrid.kept(LogLook.rows, d.series.mapTo(HashSet()) { it.key })
        started = true
    }
    val shown = picked.mapNotNull { k -> d?.series?.firstOrNull { it.key == k } }

    // the window shown and the moment under the cursor, for the bar, the charts and the map
    val n = d?.t?.size ?: 0
    val total = (d?.duration ?: 0.0).coerceAtLeast(1.0)
    val t0 = if (n > 0) d!!.t.first() else 0.0
    val half = 0.5f / zoom
    val c = centre.coerceIn(half, 1f - half)
    val w0 = t0 + (c - half) * total
    val w1 = t0 + (c + half) * total
    val win = if (d == null || n == 0) null else {
        val i0 = lowerBound(d.t, w0).coerceIn(0, n - 1)
        val i1 = (lowerBound(d.t, w1) + 1).coerceIn(i0 + 1, n)
        remember(d, i0, i1, w0, w1) { LogWindow(d, i0, i1, w0, w1, cursor) }
    }
    // the piece of the second log under this window; null where it has nothing there
    val bent = laid?.bent?.takeIf { byRpm }
    val moved = if (bent != null) 0.0 else shift
    val over = (bent ?: second)?.takeIf { !table && win != null && it.d.t.isNotEmpty() && it.d.t.last() >= w0 - moved && it.d.t.first() <= w1 - moved }
    val win2 = if (over == null) null else {
        val t2 = over.d.t
        val a = w0 - moved; val b = w1 - moved
        val j0 = lowerBound(t2, a).coerceIn(0, t2.size - 1)
        val j1 = (lowerBound(t2, b) + 1).coerceIn(j0 + 1, t2.size)
        remember(over, j0, j1, a, b) { LogWindow(over.d, j0, j1, a, b, cursor) }
    }
    fun show(from: Double, to: Double, cursorAt: Double) {
        if (d == null || to <= from) return
        zoom = (total / (to - from)).toFloat().coerceIn(1f, d.maxZoom)
        centre = (((from + to) / 2 - t0) / total).toFloat()
        cursor.floatValue = ((cursorAt - from) / (to - from)).toFloat().coerceIn(0f, 1f)
    }
    // the second log's pull on the pull [mine] of this one, both whole in the window
    fun lay(o: SecondLog, mine: PullFinder.Pull) {
        val p = o.theirs ?: return
        val ra = d!!.rpm
        val rb = o.d.rpm
        shift = LogCompare.shift(d.t, ra, mine, o.d.t, rb, p)
        laidAt = shift
        laid = Laid(mine, o.byRpm(d, mine), if (ra == null || rb == null) null else LogCompare.common(d.t, ra, mine, o.d.t, rb, p))
        val (a, b) = LogCompare.window(mine, p, shift, d.t)
        show(a, b, mine.startS)
    }
    // the cursor at a moment of the log; a moment outside the zoomed window: the window moves to it
    fun seek(t: Double) {
        val cc = ((t - t0) / total).toFloat().coerceIn(half, 1f - half)
        val out = t < w0 || t > w1
        if (out) centre = cc
        val a = if (out) t0 + (cc - half) * total else w0
        val b = if (out) t0 + (cc + half) * total else w1
        cursor.floatValue = ((t - a) / (b - a)).toFloat().coerceIn(0f, 1f)
    }
    val flip = {
        // back on the charts: the moment picked in the table, or the middle of what was in it
        if (table && win != null && n > 0) {
            val from = grid.first.toInt()
            if (win.row < from || win.row > from + grid.columns) seek(win.d.t[(from + (grid.columns / 2).toInt()).coerceIn(0, n - 1)])
        }
        table = !table; LogLook.table = table
    }

    Column(Modifier.fillMaxSize()) {
        // small print and 48 dp targets: this screen is read parked, and what it is opened for is the charts
        androidx.compose.runtime.CompositionLocalProvider(LocalTextFloor provides null, LocalMinTap provides BAR_TAP) {
            Row(Modifier.fillMaxWidth().clip(Rounded).panelFill().border(1.dp, C.Border, Rounded).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconTap(Lucide.ArrowLeft, "Назад", onClose, tint = C.Text, side = BAR_TAP)
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    T(file.name, fine, weight = FontWeight.SemiBold, maxLines = 1)
                    val bytes = remember(file, d) { file.length() }
                    val info = if (d == null) error?.let { "не удалось прочитать: $it" } ?: "читаю…"
                    else if (zoom > 1f && !table) "показано ${clock(w1 - w0)} из ${clock(total)}"
                    else {
                        val start = d.startMs?.let { ms -> SimpleDateFormat("d MMM, HH:mm", Locale("ru")).format(Date(ms)) + " · " } ?: ""
                        // how often it was read and where it was not: the peaks between two rows are not in the file
                        val rate = d.rate?.let { r -> " · " + RateText.log(r) } ?: ""
                        "$start${clock(d.duration)} · ${d.t.size} строк · ${fileSize(bytes)}$rate"
                    }
                    T(info, (fine.value - 1f).sp, C.Sub, maxLines = 1)
                }
                if (win != null) {
                    // where there is room for it: in the menu it is on every screen
                    if (roomy) win.d.review?.let { r ->
                        Chip("Разбор", false, { review = true }, Lucide.ClipboardCheck)
                        Spacer(Modifier.width(6.dp))
                    }
                    // the moment under the cursor
                    MomentText(win, if (table) null else shown.firstOrNull(), fine, wall = !narrow)
                    Spacer(Modifier.width(6.dp))
                    win.d.pulls?.let { found ->
                        PullsChip(found, win.d.startMs, short = narrow) { p ->
                            // compared: the second pull goes along to the one picked
                            val o = second
                            if (o?.theirs != null) {
                                lay(o, p)
                                grid.first = LogGrid.centred(lowerBound(win.d.t, p.startS).coerceIn(0, n - 1), grid.columns, n)
                                return@PullsChip
                            }
                            val (a, b) = PullFinder.window(p, win.d.t)
                            zoom = (total / (b - a)).toFloat().coerceIn(1f, win.d.maxZoom)
                            centre = (((a + b) / 2 - t0) / total).toFloat()
                            // the cursor at the start of the pull
                            cursor.floatValue = ((p.startS - a) / (b - a)).toFloat().coerceIn(0f, 1f)
                            grid.first = LogGrid.centred(lowerBound(win.d.t, p.startS).coerceIn(0, n - 1), grid.columns, n)
                        }
                    }
                    if (!table) {
                        if (!tiny) {
                            IconTap(Lucide.ZoomOut, "Уменьшить", { zoom = (zoom / 2f).coerceAtLeast(1f) }, tint = C.Text, enabled = zoom > 1f, side = BAR_TAP)
                            IconTap(Lucide.ZoomIn, "Увеличить", { centre = windowAt(centre, zoom, cursor.floatValue); zoom = (zoom * 2f).coerceAtMost(win.d.maxZoom); cursor.floatValue = 0.5f },
                                tint = C.Text, enabled = zoom < win.d.maxZoom, side = BAR_TAP)
                        }
                        IconTap(Lucide.Maximize2, "Весь график", { zoom = 1f; centre = 0.5f }, tint = C.Text, enabled = zoom > 1f, side = BAR_TAP)
                    }
                    // the list of parameters folded away: the charts or the table on the whole width
                    IconTap(if (beside) Lucide.PanelLeftClose else Lucide.PanelLeftOpen, if (beside) "Скрыть список параметров" else "Показать список параметров",
                        { if (overTable) pickAll = true else { side = !side; LogLook.side = side } }, tint = C.Text, side = BAR_TAP)
                    if (narrow) IconTap(if (table) Lucide.ChartLine else Lucide.Table2, if (table) "Графики" else "Таблица", flip, tint = C.Text, side = BAR_TAP)
                    else Chip(if (table) "Графики" else "Таблица", false, flip, if (table) Lucide.ChartLine else Lucide.Table2)
                }
                Box {
                    var menu by remember(file) { mutableStateOf(false) }
                    fun tap(act: () -> Unit) = { menu = false; act() }
                    IconTap(Lucide.EllipsisVertical, "Ещё", { menu = true }, tint = C.Text, side = BAR_TAP)
                    CarDropdownMenu(menu, { menu = false }) {
                        if (win?.d?.rate != null) MenuRow("Разбор лога", Lucide.ClipboardCheck, onClick = tap { review = true })
                        if (win != null) MenuRow("Все параметры", Lucide.LayoutGrid, onClick = tap { pickAll = true })
                        if (win != null && table) MenuRow("Яркие цвета", Lucide.Palette, on = bright, onClick = tap { brightPicked = !bright; Repo.settings.logTableBright = !bright })
                        if (win != null && !table) {
                            if (shown.size > 1) MenuRow("Вместе", Lucide.Layers, on = together, onClick = tap { together = !together })
                            // battery.csv has records minutes apart, nothing there is laid second on second
                            if (win.d.rate != null) MenuRow("Сравнить с другим разгоном или логом", Lucide.GitCompareArrows, on = if (second != null) true else null, onClick = tap { compare = true })
                            MenuRow("Шкала по всему логу", Lucide.MoveVertical, on = wholeScale, onClick = tap { wholeScale = !wholeScale })
                            // the piece on screen as its own file: easier to send than the whole drive
                            MenuRow("Сохранить показанный отрезок", Lucide.Scissors, enabled = zoom > 1f, onClick = tap {
                                askMemory(ctx)?.let { say(ctx, it) } ?: scope.fileWork(ctx) { saveWindow(ctx, file, win.d, w0, w1) }
                            })
                        }
                        MenuRow("Скачать", Lucide.Download, onClick = tap { scope.saveWhole(ctx, file) })
                        MenuRow("Поделиться", Lucide.Share2, onClick = tap { scope.shareLog(ctx, file) })
                        MenuRow("Удалить", Lucide.Trash2, enabled = !beingWritten(file), onClick = tap { delete = true })
                        if (win != null) T(if (table) "нажмите на клетку: этот момент будет на графиках" else "палец: курсор, два пальца: масштаб", 12.sp, C.Sub,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
                    }
                }
            }
        }
        second?.takeIf { win != null && !table }?.let { o ->
            Spacer(Modifier.height(4.dp))
            SecondBar(o, shift - laidAt, sliding, byRpm.takeIf { laid?.bent != null }, laid?.times, narrow, fine,
                wrong = when { shown.isNotEmpty() && shown.none { s -> o.twin(s) != null } -> "в нём нет параметров с этих графиков"; win2 == null -> "здесь второго лога нет, подвиньте его"; else -> null },
                onRpm = { byRpm = !byRpm; sliding = false }, onSlide = { sliding = !sliding }, onStep = { k -> shift += k * LogCompare.step(w1 - w0) },
                onPick = { compare = true }) { second = null; laid = null; sliding = false }
        }
        if (compare && d != null && win != null) CompareDialog(file, d, LogCompare.pullAt(d.pulls?.pulls.orEmpty(), win.at), low = this@BoxWithConstraints.maxHeight < 440.dp, { compare = false }) { o, mine ->
            compare = false
            second = o
            sliding = false
            if (mine != null && o.theirs != null) lay(o, mine)
            // a whole log is laid from the left edge of what is shown, a finger moves it on
            else { shift = w0 - o.d.t.first(); laidAt = shift; laid = null; sliding = true }
        }
        if (review && d != null && win != null) ReviewDialog(d.review, d.startMs, { review = false }) { line ->
            review = false
            // the charts of what was told about, at the moment it was seen
            val at = line.atS ?: return@ReviewDialog
            line.topic.columns.mapNotNull { k -> (d.series.firstOrNull { it.key == k } ?: LogRole.ofKey(k)?.let(d::of))?.key }.distinct().take(lanes)
                .takeIf { it.isNotEmpty() }?.let { picked = it; LogLook.picked = it }
            table = false; LogLook.table = false
            show((at - REVIEW_BEFORE_S).coerceAtLeast(t0), (at + REVIEW_AFTER_S).coerceAtMost(t0 + total), at)
        }
        Spacer(Modifier.height(6.dp))
        if (d != null && (win == null || d.series.isEmpty())) T("В файле нет данных.", 14.sp, C.Sub)
        if (d == null || win == null || d.series.isEmpty()) return@Column

        // a log with GPS: where the car was, the dot follows the cursor
        val track = remember(d) {
            val la = d.series.firstOrNull { it.key == "gps_lat" }
            val lo = d.series.firstOrNull { it.key == "gps_lon" }
            if (la == null || lo == null) null
            else Track(DoubleArray(n) { la.v[it].toDouble() }, DoubleArray(n) { lo.v[it].toDouble() }).takeIf { it.any }
        }

        // one lambda for the life of the file: the list of parameters is not composed again on every step of the cursor
        val toggle = remember(file, lanes) {
            { key: String -> picked = if (key in picked) picked - key else (picked + key).takeLast(lanes); LogLook.picked = picked }
        }
        val caches = remember(d) { HashMap<String, CurveCache>() }
        val cacheOf = remember(d) { { key: String -> caches.getOrPut(key) { CurveCache() } } }
        val overview = remember(d) { CurveCache() }
        val every = remember(d) { d.series.mapTo(HashSet()) { it.key } }
        val setRows = remember(file, d) { { keys: Set<String>? -> rows = keys; LogLook.rows = keys } }
        val toggleRow = remember(file, d) { { key: String -> setRows(LogGrid.toggled(rows, every, key)) } }
        val inTable = rows ?: every
        val tableRows = remember(d, inTable) { d.series.filter { it.key in inTable } }
        if (pickAll) {
            if (table) SeriesDialog(d.series, { if (it in inTable) C.Violet else null }, "в таблице ${tableRows.size} из ${d.series.size}", false,
                "Нажмите, чтобы добавить строку в таблицу или убрать её.", toggleRow, { AllRows(inTable.size == every.size, Modifier.fillMaxWidth()) { setRows(if (it) null else emptySet()) } }) { pickAll = false }
            else SeriesDialog(d.series, { chartColor(picked, it) }, "на графике ${picked.size} из $lanes", picked.size >= lanes,
                "Нажмите, чтобы показать или убрать. Сразу видно до $lanes графиков; следующий заменит первый.", toggle) { pickAll = false }
        }

        Row(Modifier.fillMaxSize()) {
            // on a 600-high screen the 250 dp map left the parameters a strip of two rows: it gives way on low screens
            if (beside) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.width(if (narrow) 220.dp else 270.dp).fillMaxHeight()) {
                val mapHeight = (maxHeight * 0.38f).coerceIn(130.dp, 250.dp)
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (track != null && !table) Panel(Modifier.fillMaxWidth().height(mapHeight), padding = 8.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Lucide.Map, null, tint = C.Violet, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            T("Траектория", 13.sp, C.Sub, weight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            T("нажмите на точку", 11.sp, C.Sub)
                        }
                        // a tap (or a finger moved) on the track puts the charts' cursor at that moment
                        fun near(size: androidx.compose.ui.unit.IntSize, p: Offset) {
                            val fit = TrackFit.of(listOf(track), null, size.width.toFloat(), size.height.toFloat()) ?: return
                            seek(d.t[fit.nearest(track, p) ?: return])
                        }
                        Canvas(
                            Modifier.fillMaxWidth().weight(1f)
                                .pointerInput(track, zoom, centre) { detectTapGestures { p -> near(size, p) } }
                                .pointerInput(track, zoom, centre) { detectDragGestures { ch, _ -> near(size, ch.position) } },
                        ) {
                            drawTracks(listOf(TrackLine(track, C.Violet, 3.5f, hi = if (zoom > 1f) win.i0 until win.i1 else null, mark = win.row, start = true, finish = true)))
                        }
                    }
                    // parameters to show
                    androidx.compose.runtime.CompositionLocalProvider(LocalTextFloor provides null, LocalMinTap provides BAR_TAP) {
                    Panel(Modifier.fillMaxWidth().weight(1f), padding = 10.dp) {
                        // a driver did not notice the list scrolls: the whole list opens wide on a tap, a bar and «ещё ниже» mark the rest
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                T("Параметры", (fine.value + 2f).sp, weight = FontWeight.SemiBold)
                                if (table) T("в таблице ${tableRows.size} из ${d.series.size}", fine, C.Sub)
                                else T("на графике ${picked.size} из $lanes", fine, if (picked.size >= lanes) C.Orange else C.Sub)
                            }
                            if (!table) Chip("Все ${d.series.size}", false, { pickAll = true }, Lucide.LayoutGrid)
                        }
                        if (table) {
                            Spacer(Modifier.height(8.dp))
                            AllRows(inTable.size == every.size, Modifier.fillMaxWidth()) { setRows(if (it) null else emptySet()) }
                        }
                        Spacer(Modifier.height(8.dp))
                        val list = rememberScrollState()
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            Column(Modifier.fillMaxSize().cueScroll(null, list), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (table) SeriesGroups(d.series, { if (it in inTable) C.Violet else null }, toggleRow, (fine.value + 1.5f).sp)
                                else SeriesGroups(d.series, { chartColor(picked, it) }, toggle, (fine.value + 1.5f).sp)
                            }
                            // gone at the end of the list, so it never hides the last chips
                            // (not measured yet, its end is Int.MAX_VALUE)
                            if (list.value < list.maxValue && list.maxValue != Int.MAX_VALUE) MoreBelow(Modifier.align(Alignment.BottomCenter)) {
                                scope.launch { list.animateScrollTo(list.value + (list.viewportSize * 0.7f).toInt()) }
                            }
                        }
                    }
                    }
                }
            }
            if (beside) Spacer(Modifier.width(8.dp))
            Panel(Modifier.weight(1f).fillMaxHeight(), padding = 8.dp) {
                val none = if (beside) "Выберите параметры слева." else "Выберите параметры в меню."
                if (table) LogTableView(win, tableRows, none, grid, fine, bright, Modifier.weight(1f).fillMaxWidth()) { i -> seek(d.t[i]) }
                else Column(
                    Modifier.weight(1f).fillMaxWidth()
                        .pointerInput(file) {
                            // the plot starts after the lane padding and the value scale
                            val left = (LANE_PAD + GUTTER).toPx(); val right = LANE_PAD.toPx()
                            fun frac(x: Float) = ((x - left) / (size.width - left - right)).coerceIn(0f, 1f)
                            // one finger moves the cursor; two fingers zoom about the point between them and move the window
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                // a tap on a lane's «мин» or «макс» moves the cursor there, not under the finger
                                if (down.isConsumed) return@awaitEachGesture
                                if (!sliding) cursor.floatValue = frac(down.position.x)
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val pressed = ev.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break
                                    if (pressed.size >= 2) {
                                        val z = ev.calculateZoom()
                                        val pan = ev.calculatePan()
                                        val fx = frac(ev.calculateCentroid(useCurrent = true).x)
                                        val oldW = 1f / zoom
                                        val start = centre.coerceIn(oldW / 2, 1f - oldW / 2) - oldW / 2
                                        val p = start + fx * oldW
                                        val nz = (zoom * z).coerceIn(1f, d.maxZoom)
                                        val nw = 1f / nz
                                        val ns = p - fx * nw - pan.x / (size.width - left - right) * nw
                                        zoom = nz
                                        centre = (ns + nw / 2).coerceIn(nw / 2, 1f - nw / 2)
                                    } else if (sliding) shift += (pressed[0].position.x - pressed[0].previousPosition.x) / (size.width - left - right) * (total / zoom)
                                    else cursor.floatValue = frac(pressed[0].position.x)
                                    ev.changes.forEach { it.consume() }
                                }
                            }
                        },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (shown.isEmpty()) T(none, 14.sp, C.Sub)
                    if (together && shown.size > 1) {
                        OverlayLane(win, shown, picked, wholeScale, cacheOf, win2, over)
                        TimeAxis(w0, w1, d.startMs)
                        return@Column
                    }
                    // low lanes: the names' lines no higher than their text, what is left goes to the curves
                    val dense = tall / shown.size.coerceAtLeast(1) < 90.dp
                    shown.forEachIndexed { idx, s ->
                        val color = laneColor(picked.indexOf(s.key))
                        val stats = remember(s, win.i0, win.i1) { s.blocks.stats(win.i0, win.i1) }
                        val scaleStats = if (wholeScale) remember(s) { s.blocks.stats(0, n) } else stats
                        // the same parameter of the second log, on the same scale
                        val s2 = if (win2 == null) null else over?.twin(s)
                        val stats2 = if (s2 == null || win2 == null) null else if (wholeScale) remember(s2) { s2.blocks.stats(0, win2.d.t.size) }
                            else remember(s2, win2.i0, win2.i1) { s2.blocks.stats(win2.i0, win2.i1) }
                        val range = axis(bothStats(scaleStats, stats2))
                        Column(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.CardHi)
                            .padding(horizontal = LANE_PAD, vertical = if (dense) 2.dp else 5.dp)) {
                            androidx.compose.runtime.CompositionLocalProvider(LocalTextFloor provides null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(9.dp).clip(CircleShape).background(color))
                                    Spacer(Modifier.width(6.dp))
                                    T(s.title, fine, C.Sub, modifier = Modifier.weight(1f), maxLines = 1)
                                    ValueAt(win, s, color, if (dense) (fine.value + 1f).sp else 16.sp)
                                    if (s2 != null && win2 != null) SecondAt(win, s, win2, s2, if (dense) (fine.value + 1f).sp else 16.sp, fine)
                                    Spacer(Modifier.width(6.dp))
                                    val small = (fine.value - 1f).sp
                                    // two values and what is between them take the place of the rest where it is short
                                    if (over == null || !narrow) {
                                        MarkChip(kg.forester.sg.data.I18n.pick("мин", "min"), stats[0], small, dense) { win.toExtreme(s, highest = false) }
                                        T(if (over == null) "· ${kg.forester.sg.data.I18n.pick("ср", "avg")} ${num(stats[1])} ·" else "·", small, C.Sub, maxLines = 1)
                                        MarkChip(kg.forester.sg.data.I18n.pick("макс", "max"), stats[2], small, dense) { win.toExtreme(s, highest = true) }
                                    }
                                }
                            }
                            Box(Modifier.weight(1f).fillMaxWidth().padding(top = if (dense) 1.dp else 4.dp)) {
                                // a layer of its own: the cursor over it moves without the curve being drawn again
                                Canvas(Modifier.fillMaxSize().graphicsLayer { }) {
                                    val g = GUTTER.toPx()
                                    drawScale(range.first, range.second, g)
                                    inset(left = g, top = 0f, right = 0f, bottom = 0f) {
                                        // under the first: where they are the same, the log opened is seen
                                        if (s2 != null && win2 != null) drawSecond(cacheOf(SECOND_CACHE + s.key), win2, s2, range, SECOND)
                                        drawSeries(cacheOf(s.key), d.t, s, win.i0, win.i1, w0, w1, range.first, range.second, color, fill = idx == 0 && s2 == null)
                                    }
                                }
                                Canvas(Modifier.fillMaxSize()) {
                                    if (s2 != null && win2 != null) drawCursor(win2, listOf(Triple(s2, SECOND, range)), second = true)
                                    drawCursor(win, listOf(Triple(s, color, range)))
                                }
                            }
                        }
                    }
                    if (shown.isNotEmpty()) TimeAxis(w0, w1, d.startMs)
                }
                // the whole file by one parameter of the driver's choice, with the window marked; tap or drag to move it
                Spacer(Modifier.height(6.dp))
                val first = d.series.firstOrNull { it.key == overviewKey } ?: shown.firstOrNull() ?: d.series.first()
                val all = remember(first) { first.blocks.stats(0, n) }
                fun go(x: Float) {
                    val f = x.coerceIn(0f, 1f)
                    if (table) grid.first = LogGrid.centred(lowerBound(d.t, t0 + f * total).coerceIn(0, n - 1), grid.columns, n) else centre = f
                }
                Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                    OverviewPick(d.series, first, auto = d.series.none { it.key == overviewKey }, fine) { overviewKey = it; LogLook.overview = it }
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(C.Card)
                        .border(1.dp, C.Border, RoundedCornerShape(8.dp))
                        .pointerInput(d, table) { detectTapGestures { p -> go(p.x / size.width) } }
                        .pointerInput(d, table) { detectDragGestures { ch, _ -> go(ch.position.x / size.width) } }) {
                        Canvas(Modifier.fillMaxSize().padding(vertical = 4.dp).graphicsLayer { }) {
                            val (alo, ahi) = axis(all)
                            drawSeries(overview, d.t, first, 0, n, t0, t0 + total, alo, ahi, C.Gray, fill = false)
                        }
                        Canvas(Modifier.fillMaxSize().padding(vertical = 4.dp)) {
                            val (l, w) = if (table) {
                                val a = grid.first.toInt().coerceIn(0, n - 1)
                                val b = (a + grid.columns.toInt()).coerceIn(0, n - 1)
                                val x = ((d.t[a] - t0) / total * size.width).toFloat()
                                // a dozen records of an hour is less than a pixel: still to be seen
                                val wide = ((d.t[b] - d.t[a]) / total * size.width).toFloat().coerceAtLeast(6.dp.toPx())
                                x.coerceAtMost(size.width - wide) to wide
                            } else (c - half) * size.width to size.width / zoom
                            if (table || zoom > 1f) {
                                drawRect(C.Violet.copy(alpha = 0.22f), Offset(l, -4f), Size(w, size.height + 8f))
                                drawRect(C.Violet, Offset(l, -4f), Size(w, size.height + 8f), style = Stroke(2f))
                            }
                        }
                        val hm = SimpleDateFormat("HH:mm", Locale.US)
                        androidx.compose.runtime.CompositionLocalProvider(LocalTextFloor provides null) {
                        T(d.startMs?.let { hm.format(Date(it)) } ?: clock(0.0), 10.sp, C.Sub,
                            modifier = Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = 2.dp))
                        T(d.startMs?.let { hm.format(Date(it + (total * 1000).toLong())) } ?: clock(total), 10.sp, C.Sub,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 2.dp))
                        }
                    }
                }
            }
        }
    }
    }
}

/** The bar's targets: the app's own 64 dp made it a third of a chart taller. */
private val BAR_TAP = 48.dp

/** The viewer's text: smaller than what the app has on parked screens, larger in dp where a dp is smaller. */
@Composable
private fun fineSp() = (LocalCar.current.secondary.value * 0.7f).coerceIn(11.5f, 14f).sp

/** One line of the viewer's menu; [on] for what is switched there. */
@Composable
private fun MenuRow(text: String, icon: ImageVector, on: Boolean? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tapClickable(enabled = enabled, onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (!enabled) C.Border else if (on == true) C.Violet else C.Sub, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        T(text, 15.sp, if (enabled) C.Text else C.Sub, maxLines = 1)
        if (on == true) { Spacer(Modifier.width(12.dp)); Icon(Lucide.Check, null, tint = C.Violet, modifier = Modifier.size(20.dp)) }
    }
}

/** What the strip of the whole file is drawn by: a tap opens the list, as in the tuners' programs. */
@Composable
private fun OverviewPick(series: List<LogSeries>, now: LogSeries, auto: Boolean, size: androidx.compose.ui.unit.TextUnit, onPick: (String?) -> Unit) {
    var open by remember(series) { mutableStateOf(false) }
    Box {
        Row(Modifier.width(150.dp).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(C.CardHi).tapClickable { open = true }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.runtime.CompositionLocalProvider(LocalTextFloor provides null) {
                T(now.title, size, C.Text, modifier = Modifier.weight(1f), maxLines = 2)
            }
            Spacer(Modifier.width(4.dp))
            Icon(Lucide.ChevronDown, "Параметр полоски внизу", tint = C.Sub, modifier = Modifier.size(16.dp))
        }
        CarDropdownMenu(open, { open = false }) {
            MenuRow("Как первый график", Lucide.ChartLine, on = auto) { open = false; onPick(null) }
            series.forEach { s -> MenuRow(s.title, groupIcon(s.group), on = !auto && s === now) { open = false; onPick(s.key) } }
        }
    }
}

/** Where the table stands. Read by what draws it, so a finger over it composes nothing again. */
private class TableView {
    /** The leftmost record shown, with the part of its column that is already off the edge. */
    var first by mutableDoubleStateOf(0.0)
    /** How far the rows are scrolled, px. */
    var top by mutableFloatStateOf(0f)
    /** How many records fit. */
    var columns by mutableFloatStateOf(1f)
}

/**
 * The log in numbers, as tuners read it: a row a parameter, a column a record, the names and the least, mean and most of the
 * whole file stay on the left. A cell goes from green to red by where its value is between those two ([LogGrid.heat]).
 * Drawn on one canvas, only what is on screen: an hour's log is 40 000 columns. The rows are the driver's choice ([series]);
 * a tap on a cell picks the moment ([onRow]).
 */
@Composable
private fun LogTableView(
    win: LogWindow, series: List<LogSeries>, none: String, view: TableView, fine: androidx.compose.ui.unit.TextUnit, bright: Boolean, modifier: Modifier,
    onRow: (Int) -> Unit,
) {
    val d = win.d
    val n = d.t.size
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        // the least and the most stay beside every name, on a phone as well; what gives way is the mean
        val roomy = maxWidth >= 500.dp
        val m = remember(density, fine, maxWidth) {
            with(density) {
                val text = fine.toPx()
                TableSizes(text = text, name = (maxWidth * 0.24f).coerceIn(if (roomy) 130.dp else 100.dp, 250.dp).toPx(), stat = text * 3.6f, shown = if (roomy) listOf(0, 1, 2) else listOf(0, 2),
                    column = text * 4.2f, row = text * 2f, head = text * 2.7f)
            }
        }
        val columns = ((constraints.maxWidth - m.left) / m.column).coerceAtLeast(1f)
        // the table opens at the charts' moment, set before the numbers are ready: a tap on the strip meanwhile is not lost.
        // Then the numbers of every parameter over the whole file, off the main thread
        var ready by remember(d) { mutableStateOf(false) }
        LaunchedEffect(d) {
            view.first = LogGrid.centred(win.row, columns, n)
            withContext(Dispatchers.Default) { d.series.forEach { it.blocks; it.decimals } }
            ready = true
        }
        LaunchedEffect(columns, n) { view.columns = columns; view.first = LogGrid.inside(view.first, columns, n) }
        if (!ready) { T("читаю…", 14.sp, C.Sub); return@BoxWithConstraints }
        // no row picked yet: the table stays, so it does not lose its place between «Снять все» and the first row
        if (series.isEmpty()) { T(none, 14.sp, C.Sub); return@BoxWithConstraints }
        val names = remember(series, m, kg.forester.sg.data.I18n.english) {
            val p = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = m.text }
            series.map { s ->
                val unit = if (s.unit.isEmpty()) "" else ", " + kg.forester.sg.data.tr(s.unit)
                fitName(kg.forester.sg.data.tr(s.title), unit, m.name - m.text * 0.9f, p::measureText)
            }
        }
        val stats = remember(series) { series.map { it.blocks.stats(0, n) } }
        val most = (m.head + m.row * series.size - constraints.maxHeight).coerceAtLeast(0f)
        val across = rememberScrollableState { dx ->
            val was = view.first
            view.first = LogGrid.inside(was - dx / m.column, columns, n)
            ((was - view.first) * m.column).toFloat()
        }
        val down = rememberScrollableState { dy ->
            val was = view.top
            view.top = (was - dy).coerceIn(0f, most)
            was - view.top
        }
        LaunchedEffect(most) { view.top = view.top.coerceIn(0f, most) }
        val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
        // the hour of a record and, for the battery's weeks, its day
        val clocks = remember(d) { SimpleDateFormat(if (d.seconds) "HH:mm:ss" else "HH:mm", Locale.US) to SimpleDateFormat("dd.MM", Locale.US) }
        // the last one given: it goes by the charts' window, which a tap before this one may have moved
        val pickRow by androidx.compose.runtime.rememberUpdatedState(onRow)
        val labels = listOf(kg.forester.sg.data.I18n.pick("мин", "min"), kg.forester.sg.data.I18n.pick("ср", "avg"), kg.forester.sg.data.I18n.pick("макс", "max"))
        Canvas(Modifier.fillMaxSize().scrollable(across, Orientation.Horizontal).scrollable(down, Orientation.Vertical)
            .pointerInput(d, m) {
                detectTapGestures { p -> if (p.x >= m.left) pickRow((view.first + (p.x - m.left) / m.column).toInt().coerceIn(0, n - 1)) }
            }) {
            drawTable(win, series, view, m, names, stats, labels, clocks, paint, bright)
        }
    }
}

/** The table's measures, px: [left] is where the records begin. */
/** [name] with its [unit] in [width]: the unit goes first, then the end of the name. */
internal fun fitName(name: String, unit: String, width: Float, measure: (String) -> Float): String {
    if (measure(name + unit) <= width) return name + unit
    if (measure(name) <= width) return name
    for (n in name.length - 1 downTo 1) name.take(n).trimEnd().let { if (measure("$it…") <= width) return "$it…" }
    return "…"
}

/** [shown]: which of the least, the mean and the most have a column. */
private class TableSizes(val text: Float, val name: Float, val stat: Float, val shown: List<Int>, val column: Float, val row: Float, val head: Float) {
    val left get() = name + stat * shown.size
}

private fun DrawScope.drawTable(
    win: LogWindow, series: List<LogSeries>, view: TableView, m: TableSizes, names: List<String>, stats: List<FloatArray>, labels: List<String>,
    clocks: Pair<SimpleDateFormat, SimpleDateFormat>, paint: android.graphics.Paint, bright: Boolean,
) {
    val d = win.d
    val n = d.t.size
    val text = C.Text.toArgb(); val sub = C.Sub.toArgb()
    val onCell = if (bright) HeatColours.BRIGHT_TEXT.toArgb() else text
    val line = C.Border.copy(alpha = 0.5f)
    val from = view.first.toInt()
    val off = ((view.first - from) * m.column).toFloat()
    val last = minOf(n - 1, from + ((size.width - m.left + off) / m.column).toInt())
    val r0 = (view.top / m.row).toInt().coerceAtLeast(0)
    val r1 = minOf(series.size - 1, ((view.top + size.height - m.head) / m.row).toInt())
    val now = win.row
    val canvas = drawContext.canvas.nativeCanvas
    fun say(s: String, x: Float, y: Float, colour: Int, size: Float = m.text, align: android.graphics.Paint.Align = android.graphics.Paint.Align.CENTER) {
        if (s.isEmpty()) return
        paint.color = colour; paint.textSize = size; paint.textAlign = align
        canvas.drawText(s, x, y, paint)
    }
    fun x(i: Int) = m.left + (i - from) * m.column - off
    fun y(r: Int) = m.head + r * m.row - view.top
    val base = m.row / 2 + m.text * 0.35f
    clipRect(left = 0f, top = m.head, right = size.width, bottom = size.height) {
        for (r in r0..r1) {
            val s = series[r]; val st = stats[r]; val top = y(r)
            if (r % 2 == 1) drawRect(C.CardHi.copy(alpha = C.CardHi.alpha * 0.6f), Offset(0f, top), Size(m.left, m.row))
            say(names[r], m.text * 0.5f, top + base, text, align = android.graphics.Paint.Align.LEFT)
            m.shown.forEachIndexed { at, k -> say(LogGrid.text(st[k], s.decimals), m.name + m.stat * (at + 0.5f), top + base, sub, m.text * 0.92f) }
        }
        clipRect(left = m.left, top = m.head, right = size.width, bottom = size.height) {
            for (r in r0..r1) {
                val s = series[r]; val st = stats[r]; val top = y(r)
                for (i in from..last) {
                    val v = s.v[i]
                    if (v.isNaN()) continue
                    val heat = LogGrid.heat(v, st[0], st[2], s.kind)
                    if (heat != null) drawRect(HeatColours.cell(heat, bright), Offset(x(i) + 0.5f, top + 0.5f), Size(m.column - 1f, m.row - 1f))
                    say(LogGrid.text(v, s.decimals), x(i) + m.column / 2, top + base, if (heat != null) onCell else text)
                }
            }
        }
        for (r in r0..r1 + 1) drawLine(line, Offset(0f, y(r)), Offset(size.width, y(r)), 1f)
    }
    // the head: the names of the three numbers, and when each record was made
    val (hour, day) = clocks
    m.shown.forEachIndexed { at, k -> say(labels[k], m.name + m.stat * (at + 0.5f), m.head / 2 + m.text * 0.35f, sub, m.text * 0.92f) }
    clipRect(left = m.left, top = 0f, right = size.width, bottom = size.height) {
        for (i in from..last) {
            val at = x(i) + m.column / 2
            // the battery's journal is weeks of records: the day over the hour, not hours from its start
            val date = d.startMs?.let { Date(it + (d.t[i] * 1000).toLong()) }
            val upper = date?.let(hour::format)
            val lower = if (d.rate == null && date != null) day.format(date) else LogGrid.moment(d.t[i])
            if (upper == null) say(lower, at, m.head / 2 + m.text * 0.35f, text, m.text * 0.9f)
            else { say(upper, at, m.head * 0.42f, text, m.text * 0.86f); say(lower, at, m.head * 0.84f, sub, m.text * 0.8f) }
            // where the log was silent
            if (i > 0 && d.rate != null && d.t[i] - d.t[i - 1] > d.rate.limitS) drawLine(C.Orange, Offset(x(i), 0f), Offset(x(i), size.height), 3f)
        }
        // the moment picked
        if (now in from..last) drawRect(C.Violet, Offset(x(now), 1f), Size(m.column, size.height - 2f), style = Stroke(2.5f))
    }
    drawLine(C.Border, Offset(0f, m.head), Offset(size.width, m.head), 1.5f)
    drawLine(C.Border, Offset(m.left, 0f), Offset(m.left, size.height), 1.5f)
    // more rows than fit: how far down
    val room = size.height - m.head
    val whole = m.row * series.size
    if (whole > room) {
        val bar = room * room / whole
        drawRoundRect(C.Sub.copy(alpha = 0.6f), Offset(size.width - 5f, m.head + (room - bar) * (view.top / (whole - room))), Size(4f, bar), androidx.compose.ui.geometry.CornerRadius(2f))
    }
}

/**
 * The picked lines on one tall chart, each in its own scale (boost, throttle and knock side by side read easier than
 * four lanes of 100 px on a 600-high screen); the scale on the left is the first line's, in its colour.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.OverlayLane(
    win: LogWindow, shown: List<LogSeries>, picked: List<String>, wholeScale: Boolean, cacheOf: (String) -> CurveCache,
    win2: LogWindow? = null, over: SecondLog? = null,
) {
    val d = win.d
    val from = if (wholeScale) 0 else win.i0
    val to = if (wholeScale) d.t.size else win.i1
    val twins = if (win2 == null || over == null) emptyList() else shown.map { over.twin(it) }
    val from2 = if (wholeScale) 0 else win2?.i0 ?: 0
    val to2 = if (wholeScale) win2?.d?.t?.size ?: 0 else win2?.i1 ?: 0
    val ranges = remember(d, picked, from, to, twins, from2, to2) { shown.mapIndexed { k, s -> axis(bothStats(s.blocks.stats(from, to), twins.getOrNull(k)?.blocks?.stats(from2, to2))) } }
    val lanes = shown.mapIndexed { k, s ->
        val color = laneColor(picked.indexOf(s.key))
        Triple(s, color, ranges[k])
    }
    Column(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(C.CardHi)
        .padding(horizontal = LANE_PAD, vertical = 6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            lanes.forEachIndexed { k, (s, color, _) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(6.dp))
                    T(s.title, 13.sp, C.Sub, maxLines = 1)
                    Spacer(Modifier.width(6.dp))
                    ValueAt(win, s, color)
                    twins.getOrNull(k)?.let { s2 -> if (win2 != null) SecondAt(win, s, win2, s2, 16.sp, 13.sp) }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp)) {
            Canvas(Modifier.fillMaxSize().graphicsLayer { }) {
                val g = GUTTER.toPx()
                val (lo0, hi0) = lanes.first().third
                drawScale(lo0, hi0, g)
                inset(left = g, top = 0f, right = 0f, bottom = 0f) {
                    lanes.forEachIndexed { idx, (s, color, range) ->
                        drawSeries(cacheOf(s.key), d.t, s, win.i0, win.i1, win.w0, win.w1, range.first, range.second, color, fill = idx == 0 && win2 == null, grid = idx == 0)
                        // here the colour says which parameter it is, so the second log's line is broken instead
                        twins.getOrNull(idx)?.let { s2 -> if (win2 != null) drawSecond(cacheOf(SECOND_CACHE + s.key), win2, s2, range, color, dashed = true) }
                    }
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                drawCursor(win, lanes)
                if (win2 != null) drawCursor(win2, lanes.mapIndexedNotNull { k, (_, _, range) -> twins.getOrNull(k)?.let { Triple(it, SECOND, range) } }, second = true)
            }
        }
    }
}

/** «Разгоны: 3»: the full-throttle pulls of the log, one a line; a tap on one shows that piece of the drive. */
@Composable
private fun PullsChip(found: PullFinder.Found, startMs: Long?, short: Boolean = false, onPick: (PullFinder.Pull) -> Unit) {
    var open by remember(found) { mutableStateOf(false) }
    Box {
        Chip(if (short) "${found.pulls.size}" else "Разгоны: ${found.pulls.size}", false, { open = true }, Lucide.Gauge)
        CarDropdownMenu(open, { open = false }) {
            if (found.pulls.isEmpty()) T(PullFinder.nothing(found), 15.sp, C.Sub, modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp))
            found.pulls.forEachIndexed { i, p ->
                Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { open = false; onPick(p) }.padding(horizontal = 18.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart) { T(PullFinder.text(p, i + 1, startMs), 15.sp, C.Text) }
            }
        }
    }
}

/** What is shown of the log around a moment of its review, s. */
private const val REVIEW_BEFORE_S = 20.0
private const val REVIEW_AFTER_S = 40.0

/** «Разбор»: what of the log is as it should be and what is not, the worst first; a line with a moment leads to it. */
@Composable
private fun ReviewDialog(r: LogReview.Review?, startMs: Long?, onClose: () -> Unit, onPick: (LogReview.Line) -> Unit) = CarAlertDialog(
    onDismissRequest = onClose, textScrolls = false,
    title = { T("Разбор лога", 20.sp, weight = FontWeight.SemiBold) },
    text = {
        Column(Modifier.fillMaxWidth().cueScroll(C.Card), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (r == null) { T("Для разбора нужны обороты и хотя бы минута записи.", 15.sp, C.Sub); return@Column }
            r.trip?.let { T(reviewTrip(it), 15.sp, C.Text, weight = FontWeight.Medium) }
            r.lines.forEach { l -> ReviewRow(l, startMs, l.atS?.let { { onPick(l) } }) }
            if (r.missing.isNotEmpty()) T("Не разобрано: ${r.missing.joinToString(", ") { kg.forester.sg.data.tr(it.title).lowercase() }}. Этих данных в логе нет или их мало.", 13.sp, C.Sub)
            T("Это проверка по правилам, а не диагноз: пороги те же, по которым приложение предупреждает на ходу.", 13.sp, C.Sub)
        }
    },
    confirmButton = { androidx.compose.material3.TextButton(onClose) { Text("Закрыть", color = C.Violet) } },
    containerColor = C.Card, titleContentColor = C.Text, textContentColor = C.Text,
)

@Composable
private fun ReviewRow(l: LogReview.Line, startMs: Long?, onClick: (() -> Unit)?) {
    val (icon, colour) = when (l.level) {
        LogReview.Level.GOOD -> Lucide.CircleCheck to C.Green
        LogReview.Level.NOTE -> Lucide.Info to C.Blue
        LogReview.Level.WARN -> Lucide.TriangleAlert to C.Orange
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp)).background(C.CardHi)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Icon(icon, null, tint = colour, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            T(l.topic.title, 15.sp, C.Text, weight = FontWeight.SemiBold)
            T(l.text, 14.sp, C.Sub)
        }
        l.atS?.let { at ->
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                T(clock(at), 15.sp, C.Violet, weight = FontWeight.SemiBold)
                startMs?.let { T(SimpleDateFormat("HH:mm", Locale.US).format(Date(it + (at * 1000).toLong())), 12.sp, C.Sub) }
            }
            Icon(Lucide.ChevronRight, "Показать на графике", tint = C.Sub, modifier = Modifier.padding(start = 4.dp).size(18.dp))
        }
    }
}

/** «149,4 км · 2:29:42 · 14,5 л · 9,7 л/100 км»; the consumption only of a drive long enough to have one. */
private fun reviewTrip(x: LogReview.Trip): String = listOfNotNull(
    kg.forester.sg.data.DistanceUnits.distanceText(x.km, 1).takeIf { x.km >= 0.1 },
    clock(x.seconds),
    x.litres?.let { "%.1f л".format(it) },
    x.litres?.takeIf { x.km >= 3 }?.let { kg.forester.sg.data.DistanceUnits.consumptionText(it / x.km * 100) },
).joinToString(" · ")

/** When the record under the cursor was made (the one the values below are from), by the drive's clock and the wall's. */
@Composable
private fun MomentText(win: LogWindow, first: LogSeries?, size: androidx.compose.ui.unit.TextUnit, wall: Boolean) {
    val t = win.d.t[first?.let(win::nearest) ?: win.row]
    val hour = win.d.startMs?.takeIf { wall }?.let { "  ·  " + SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(it + (t * 1000).toLong())) } ?: ""
    T("${clock(t)}$hour", size, C.Text, weight = FontWeight.Medium, maxLines = 1)
}

/** What [s] was under the cursor, with its unit. */
@Composable
private fun ValueAt(win: LogWindow, s: LogSeries, color: Color, size: androidx.compose.ui.unit.TextUnit = 16.sp) {
    T(win.nearest(s)?.let { num(s.v[it]) } ?: "—", size, color, weight = FontWeight.Bold)
    if (s.unit.isNotEmpty()) { Spacer(Modifier.width(3.dp)); T(s.unit, 11.sp, C.Sub) }
}

/** What the second log has at the same place, and how much more or less that is than the first: «42 · +3». */
@Composable
private fun SecondAt(win: LogWindow, s: LogSeries, win2: LogWindow, s2: LogSeries, size: androidx.compose.ui.unit.TextUnit, small: androidx.compose.ui.unit.TextUnit) {
    val a = win.nearest(s)?.let { s.v[it] }
    val b = win2.near(s2)?.let { s2.v[it] }
    Spacer(Modifier.width(8.dp))
    T(b?.let(::num) ?: "—", size, SECOND, weight = FontWeight.Bold, maxLines = 1)
    if (a == null || b == null) return
    Spacer(Modifier.width(5.dp))
    val by = num(kotlin.math.abs(b - a))
    T(if (by.all { it == '0' || it == '.' }) "=" else (if (b > a) "+" else "-") + by, small, C.Sub, maxLines = 1)
}

/** The line under the bar while two logs are compared: which one is the second, how far it is moved, and what moves it. */
@Composable
private fun SecondBar(
    o: SecondLog, moved: Double, sliding: Boolean, byRpm: Boolean?, times: LogCompare.Common?, narrow: Boolean, fine: androidx.compose.ui.unit.TextUnit, wrong: String?,
    onRpm: () -> Unit, onSlide: () -> Unit, onStep: (Int) -> Unit, onPick: () -> Unit, onClose: () -> Unit,
) = androidx.compose.runtime.CompositionLocalProvider(LocalTextFloor provides null, LocalMinTap provides BAR_TAP) {
    Row(Modifier.fillMaxWidth().clip(Rounded).panelFill().border(1.dp, C.Border, Rounded).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(18.dp).height(3.dp).clip(CircleShape).background(SECOND))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).clickable(onClick = onPick).padding(vertical = 4.dp)) {
            T(if (o.pull == null) logLabel(o.name) else "Разгон ${o.pull + 1} · ${logLabel(o.name)}", fine, weight = FontWeight.SemiBold, maxLines = 1)
            val how = if (byRpm == true) "по одинаковым оборотам" else "сдвиг ${LogCompare.shiftText(moved)}"
            T(when { wrong != null -> wrong; times != null -> LogCompare.commonText(times) + " · " + kg.forester.sg.data.tr(how); else -> how },
                (fine.value - 1f).sp, if (wrong != null) C.Orange else C.Sub, maxLines = if (narrow) 2 else 1)
        }
        // at the same revs instead of the same moment: there is nothing to move then
        if (byRpm != null) {
            if (narrow) IconTap(Lucide.Gauge, "По оборотам", onRpm, tint = if (byRpm) C.Violet else C.Text, side = BAR_TAP)
            else Chip("По оборотам", byRpm, onRpm, Lucide.Gauge)
        }
        if (byRpm != true) {
            IconTap(Lucide.ChevronLeft, "Второй лог раньше", { onStep(-1) }, tint = C.Text, side = BAR_TAP)
            IconTap(Lucide.ChevronRight, "Второй лог позже", { onStep(1) }, tint = C.Text, side = BAR_TAP)
            // what one finger moves: the cursor, or the second log
            if (narrow) IconTap(Lucide.MoveHorizontal, "Двигать второй", onSlide, tint = if (sliding) C.Violet else C.Text, side = BAR_TAP)
            else Chip("Двигать", sliding, onSlide, Lucide.MoveHorizontal)
        }
        IconTap(Lucide.X, "Убрать второй лог", onClose, tint = C.Text, side = BAR_TAP)
    }
}

/**
 * What to lay on the log opened: another pull of the same log, or another log and then one of its pulls. [mine] is the
 * pull on the charts now, the one the second will lie on.
 */
@Composable
private fun CompareDialog(file: File, d: LogData, mine: PullFinder.Pull?, low: Boolean, onClose: () -> Unit, onPick: (SecondLog, PullFinder.Pull?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<File>?>(null) }
    var picked by remember { mutableStateOf<Pair<String, LogData>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    val pulls = d.pulls?.pulls.orEmpty()
    // a pull of this log is to be had only beside another one
    val here = mine != null && pulls.size > 1
    var other by remember { mutableStateOf(!here) }
    LaunchedEffect(Unit) {
        files = withContext(Dispatchers.IO) {
            File(ctx.getExternalFilesDir(null), "logs").listFiles().orEmpty().filter { it.name.endsWith(".csv") && it.absolutePath != file.absolutePath }.sortedByDescending { it.name }
        }
    }
    fun open(f: File) {
        if (busy != null) return
        busy = f.name; failed = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { readLog(f, kg.forester.sg.ssm.RomRaider.load(ctx).associateBy { it.id }) } }
                .onSuccess { o ->
                    if (o.t.isEmpty() || o.series.isEmpty() || o.rate == null) failed = "В файле нет данных."
                    // nothing to choose from: it goes on the charts as it is
                    else if (o.pulls?.pulls.isNullOrEmpty() || mine == null) onPick(SecondLog(f.name, o, null), null)
                    else picked = f.name to o
                }
                .onFailure { kg.forester.sg.ssm.SsmTrace.log("log read: $it"); failed = if (it is OutOfMemoryError) "лог слишком большой для этой магнитолы" else kg.forester.sg.data.Failure.text(it, "файл испорчен") }
            busy = null
        }
    }
    val elsewhere = rememberFilePicker { uri -> if (uri != null) scope.launch { copyCsv(ctx, uri, "compare")?.let(::open) ?: run { failed = "Не удалось открыть файл" } } }
    CarAlertDialog(
        onDismissRequest = onClose, textScrolls = false,
        title = { T("С чем сравнить", 20.sp, weight = FontWeight.SemiBold) },
        text = {
            // each list from its top: the place in the logs' one hid the first pulls of the log picked there
            val scroll = remember(picked, other) { androidx.compose.foundation.ScrollState(0) }
            Column(Modifier.fillMaxWidth().cueScroll(C.Card, scroll), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // on a low screen it took the place of the first rows
                if (mine != null && !low) T("На графиках сейчас разгон ${pulls.indexOf(mine) + 1}, второй ляжет на него по одинаковым оборотам. Потом его можно подвинуть.", 13.sp, C.Sub)
                failed?.let { T(it, 14.sp, C.Orange) }
                val o = picked
                if (o != null) {
                    PullRows(o.first, o.second, null) { i -> onPick(SecondLog(o.first, o.second, i), mine) }
                    CompareRow("Весь лог, без привязки к разгону") { onPick(SecondLog(o.first, o.second, null), null) }
                    CompareRow("Другой лог…") { picked = null }
                } else {
                    if (here) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Разгон этого лога", !other, { other = false }, Lucide.Gauge)
                        Chip("Другой лог", other, { other = true }, Lucide.FileText)
                    }
                    if (!other) { PullRows(null, d, mine) { i -> onPick(SecondLog(file.name, d, i), mine) }; return@Column }
                    CompareRow("Открыть CSV…") { elsewhere.openCsv() }
                    val l = files
                    if (l != null && l.isEmpty()) T("Других логов на магнитоле нет.", 14.sp, C.Sub)
                    l?.take(MOST_FILES)?.forEach { f -> CompareRow(if (busy == f.name) "читаю…" else logLabel(f.name)) { open(f) } }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClose) { Text("Закрыть", color = C.Violet) } },
        containerColor = C.Card, titleContentColor = C.Text, textContentColor = C.Text,
    )
}

/** The pulls of a log, one a line, but the one it is compared with ([but]). */
@Composable
private fun PullRows(name: String?, d: LogData, but: PullFinder.Pull?, onPick: (Int) -> Unit) {
    if (name != null) T(logLabel(name), 14.sp, C.Sub, weight = FontWeight.Medium)
    d.pulls?.pulls.orEmpty().forEachIndexed { i, p -> if (p !== but) CompareRow(PullFinder.text(p, i + 1, d.startMs)) { onPick(i) } }
}

@Composable
private fun CompareRow(text: String, onClick: () -> Unit) =
    Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp)).background(C.CardHi).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart) { T(text, 15.sp, C.Text) }

/** The list of logs to compare with is no archive: the newest of them. */
private const val MOST_FILES = 60

/** «мин 12.4», «макс 14.6»: a tap brings the cursor to it. */
@Composable
private fun MarkChip(name: String, v: Float, size: androidx.compose.ui.unit.TextUnit, low: Boolean, onClick: () -> Unit) = T("$name ${num(v)}", size, C.Text, maxLines = 1,
    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = !v.isNaN(), onClick = onClick).padding(horizontal = 6.dp, vertical = if (low) 0.dp else 4.dp))

/** The cursor's line and a dot on each of [lanes] at the record nearest to it; for the [second] log only its dots. */
private fun DrawScope.drawCursor(win: LogWindow, lanes: List<Triple<LogSeries, Color, Pair<Float, Float>>>, second: Boolean = false) {
    inset(left = GUTTER.toPx(), top = 0f, right = 0f, bottom = 0f) {
        val x = win.cursor.floatValue * size.width
        if (!second) drawLine(C.Text.copy(alpha = 0.7f), Offset(x, 0f), Offset(x, size.height), 1.5f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)))
        lanes.forEach { (s, color, range) ->
            val k = if (second) win.near(s) else win.nearest(s)
            if (k != null && !range.first.isNaN() && win.d.t[k] in win.w0..win.w1) {
                val px = ((win.d.t[k] - win.w0) / (win.w1 - win.w0) * size.width).toFloat()
                val py = size.height - (s.v[k] - range.first) / (range.second - range.first) * size.height
                drawCircle(C.Ink, 6.5f, Offset(px, py))
                drawCircle(color, 4.5f, Offset(px, py))
            }
        }
    }
}

/** The pulls of logs/knock.csv by rpm and load, asked for by a user who reads them in EcuEdit; what to tell the driver. Off the main thread. */
private fun knockByRpm(ctx: Context): String = runCatching {
    val rows = kg.forester.sg.data.KnockFile.byRpm(kg.forester.sg.service.KnockWatch.lines(ctx))
    if (rows.size < 2) return "Откатов ещё не записано"
    val stamp = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm", java.util.Locale.US).format(java.util.Date())
    val out = File(File(ctx.cacheDir, "share").apply { mkdirs() }, "knock_rpm_$stamp.csv")
    out.writeText(rows.joinToString("\n", postfix = "\n"))
    saveLog(ctx, out).also { out.delete() }
}.getOrElse { kg.forester.sg.ssm.SsmTrace.log("knock by rpm: $it"); "Не удалось сохранить: ${kg.forester.sg.data.Failure.text(it)}" }

internal fun CoroutineScope.saveKnockByRpm(ctx: Context) { askMemory(ctx)?.let { say(ctx, it) } ?: fileWork(ctx) { knockByRpm(ctx) } }

/**
 * Saves the rows from [w0] to [w1] s (the zoomed window) as a file of their own with the same header, in
 * «Загрузки/CarPulse»: half a minute of a pull is easier to send than the whole drive. What to tell the driver; off the
 * main thread.
 */
private fun saveWindow(ctx: Context, f: File, d: LogData, w0: Double, w1: Double): String = runCatching {
    val i0 = lowerBound(d.t, w0).coerceIn(0, d.t.size)
    val i1 = (lowerBound(d.t, w1) + 1).coerceIn(i0, d.t.size)
    val a = clock(d.t.getOrElse(i0) { 0.0 }).replace(':', '-'); val b = clock(d.t.getOrElse(i1 - 1) { 0.0 }).replace(':', '-')
    val out = File(File(ctx.cacheDir, "share").apply { mkdirs() }, "${f.nameWithoutExtension}_${a}_$b.csv")
    f.bufferedReader().use { r -> out.bufferedWriter().use { w -> LogReader.cut(r, w, d.sep, i0, i1) } }
    saveLog(ctx, out).also { out.delete() }
}.getOrElse { kg.forester.sg.ssm.SsmTrace.log("log window save: $it"); "Не удалось сохранить: ${kg.forester.sg.data.Failure.text(it)}" }

private val LANE_PAD = 10.dp
private val GUTTER = 40.dp

/**
 * The value range drawn: the samples' min…max with some room above and below (a value that never moved gets ±5 %),
 * widened so the three grid lines fall on round numbers (steps of 1, 2, 2.5 or 5 times a power of ten).
 */
private fun axis(st: FloatArray): Pair<Float, Float> {
    val lo = st[0]; val hi = st[2]
    if (lo.isNaN()) return Float.NaN to Float.NaN
    val pad = if (hi - lo < 1e-6f) maxOf(kotlin.math.abs(hi) * 0.05f, 0.5f) else (hi - lo) * 0.1f
    return niceRange(lo - pad, hi + pad)
}

/** [a]…[b] widened to four equal steps of a round size: the grid at the quarters reads 0, 50, 100… not 13.7. */
internal fun niceRange(a: Float, b: Float): Pair<Float, Float> {
    if (!(b > a) || a.isInfinite() || b.isInfinite()) return a to b
    var step = niceStep((b - a) / 4.0)
    repeat(4) {
        val lo = Math.floor(a / step) * step
        if (lo + 4 * step >= b) return lo.toFloat() to (lo + 4 * step).toFloat()
        step = niceStep(step * 1.01)
    }
    return a to b
}

/** The smallest of 1, 2, 2.5, 5 × 10ⁿ not below [x]. */
internal fun niceStep(x: Double): Double {
    val p = Math.pow(10.0, Math.floor(Math.log10(x)))
    return listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * p >= x * 0.999999 } * p
}

/** The index of the non-empty sample of [v] closest in time to [at] ([from] = the index at or after it). */
private fun nearestRow(v: FloatArray, t: DoubleArray, at: Double, from: Int): Int? {
    var a = from; var b = from - 1
    var best: Int? = null
    var steps = 0
    while ((a < v.size || b >= 0) && steps++ < 20_000) {
        if (a < v.size && !v[a].isNaN()) { best = a; break }
        if (b >= 0 && !v[b].isNaN()) { best = b; break }
        a++; b--
    }
    // the first hit going one way may still be farther than one the other way a step later
    if (best != null) {
        val other = if (best >= from) (best - 1 downTo maxOf(0, best - 2 * (best - from) - 2)).firstOrNull { !v[it].isNaN() }
        else (best + 1 until minOf(v.size, best + 2 * (from - best) + 2)).firstOrNull { !v[it].isNaN() }
        if (other != null && kotlin.math.abs(t[other] - at) < kotlin.math.abs(t[best] - at)) best = other
    }
    return best
}

/** Three values on the left of a lane, at the top, middle and bottom grid lines. */
private fun DrawScope.drawScale(lo: Float, hi: Float, gutter: Float) {
    if (lo.isNaN()) return
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(200, 0x8E, 0x95, 0xAB); textSize = 10.dp.toPx(); textAlign = android.graphics.Paint.Align.RIGHT
    }
    val h = size.height
    val marks = listOf(0.25f to hi - (hi - lo) * 0.25f, 0.5f to (lo + hi) / 2, 0.75f to lo + (hi - lo) * 0.25f)
    // a low lane has room for two of them, the lowest for none
    if (h < 22.dp.toPx()) return
    for ((frac, v) in if (h < 48.dp.toPx()) listOf(marks[0], marks[2]) else marks) {
        val label = num(v).let { s -> if ('.' in s) s.trimEnd('0').trimEnd('.') else s }.let { if (it == "-0") "0" else it }
        drawContext.canvas.nativeCanvas.drawText(label, gutter - 6.dp.toPx(), h * frac + 4.dp.toPx(), paint)
    }
}

/** Times under the charts: clock time when the file has it, else time from the start. */
@Composable
private fun TimeAxis(w0: Double, w1: Double, startMs: Long?) {
    val fmt = SimpleDateFormat(if (w1 - w0 < 600) "HH:mm:ss" else "HH:mm", Locale.US)
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val left = (LANE_PAD + GUTTER).toPx(); val right = LANE_PAD.toPx()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(200, 0x8E, 0x95, 0xAB); textSize = 10.dp.toPx()
        }
        for (k in 0..4) {
            val tt = w0 + (w1 - w0) * k / 4
            val label = startMs?.let { fmt.format(Date(it + (tt * 1000).toLong())) } ?: clock(tt)
            paint.textAlign = when (k) { 0 -> android.graphics.Paint.Align.LEFT; 4 -> android.graphics.Paint.Align.RIGHT; else -> android.graphics.Paint.Align.CENTER }
            drawContext.canvas.nativeCanvas.drawText(kg.forester.sg.data.tr(label), left + (size.width - left - right) * k / 4, size.height - 2.dp.toPx(), paint)
        }
    }
}

/** Where the cursor is in the whole file (0…1): the zoomed-in window is centred there. */
private fun windowAt(centre: Float, zoom: Float, cursor: Float): Float {
    val half = 0.5f / zoom
    val c = centre.coerceIn(half, 1f - half)
    return c - half + cursor * 2 * half
}

private fun lowerBound(t: DoubleArray, x: Double): Int {
    var lo = 0; var hi = t.size
    while (lo < hi) { val m = (lo + hi) ushr 1; if (t[m] < x) lo = m + 1 else hi = m }
    return lo
}

/**
 * The line of a series as drawn: [area] under it when filled; a sparse log has a [trend] and a dot per record instead, a
 * value read now and then a [trend] from read to read under its [line].
 */
private class Curve(val line: Path, val area: Path?, val trend: Path?, val dots: List<Offset>)

/**
 * The last [Curve] of a lane. While the window, the scale and the size stay, a moved cursor draws it again without going
 * through the file: an hour's log has tens of thousands of rows, and five lanes of them on every step of a finger stuttered.
 */
private class CurveCache {
    private var key: List<Any> = emptyList()
    private var curve: Curve? = null
    fun get(k: List<Any>, build: () -> Curve): Curve {
        curve?.let { if (key == k) return it }
        return build().also { curve = it; key = k }
    }
}

private fun DrawScope.drawSeries(
    cache: CurveCache, t: DoubleArray, s: LogSeries, i0: Int, i1: Int, w0: Double, w1: Double,
    min: Float, max: Float, color: Color, fill: Boolean, grid: Boolean = true, dash: PathEffect? = null,
) {
    val w = size.width; val h = size.height
    if (grid) for (k in 1..3) drawLine(C.Border.copy(alpha = 0.5f), Offset(0f, h * k / 4), Offset(w, h * k / 4), 1f)
    if (min.isNaN()) return
    val c = cache.get(listOf(s, i0, i1, w0, w1, min, max, w, h, fill)) { curveOf(t, s, i0, i1, w0, w1, min, max, w, h, fill) }
    c.trend?.let { drawPath(it, color.copy(alpha = 0.45f), style = Stroke(1.5f)) }
    for (p in c.dots) drawCircle(color, 3.5f, p)
    c.area?.let { drawPath(it, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(color.copy(alpha = 0.25f), Color.Transparent))) }
    drawPath(c.line, color, style = Stroke(if (dash != null) 2f else 2.5f, pathEffect = dash))
}

private const val SECOND_CACHE = "2:"

/** The second log's line in the range of the first; cut at the edges, it begins and ends where it will. */
private fun DrawScope.drawSecond(cache: CurveCache, w: LogWindow, s: LogSeries, range: Pair<Float, Float>, color: Color, dashed: Boolean = false) = clipRect {
    drawSeries(cache, w.d.t, s, w.i0, w.i1, w.w0, w.w1, range.first, range.second, color, fill = false, grid = false,
        dash = if (dashed) PathEffect.dashPathEffect(floatArrayOf(7f, 5f)) else null)
}

/**
 * One line per two pixels (the low and high of the samples there), broken where the log has a gap; a record alone between
 * two gaps is a dot.
 */
private fun curveOf(
    t: DoubleArray, s: LogSeries, i0: Int, i1: Int, w0: Double, w1: Double,
    min: Float, max: Float, w: Float, h: Float, fill: Boolean,
): Curve {
    val span = (max - min).takeIf { it > 0f } ?: 1f
    fun y(x: Float) = h - (x - min) / span * h
    val dots = ArrayList<Offset>()
    // sparse samples (the battery journal: minutes apart) would be only gaps: a thin line through the records shows the
    // trend, a dot marks each record
    val n = s.blocks.stats(i0, i1)[3].toInt()
    if (n > 0 && (t[(i1 - 1).coerceAtLeast(i0)] - t[i0]) / n > 5.0) {
        val trend = Path()
        for (i in i0 until i1) {
            if (s.v[i].isNaN()) continue
            val p = Offset(((t[i] - w0) / (w1 - w0) * w).toFloat(), y(s.v[i]))
            if (dots.isEmpty()) trend.moveTo(p.x, p.y) else trend.lineTo(p.x, p.y)
            dots += p
        }
        return Curve(Path(), null, trend, dots)
    }
    val line = Path()
    // each piece closed to the bottom by itself: as one, the fill of all but the last was cut off along a slant
    val area = if (fill) Path() else null
    fun pathOf(p: FloatArray) = Path().apply {
        for (k in p.indices step 3) {
            val x = p[k] * 2f
            // a gear is one or another: a step, no slope from the third to the fourth
            if (k > 0 && s.key == "gear") lineTo(x, y(p[k - 1]))
            if (k == 0) moveTo(x, y(p[1])) else lineTo(x, y(p[k + 1]))
            if (p[k + 2] != p[k + 1]) lineTo(x, y(p[k + 2]))
        }
    }
    fun under(p: FloatArray, path: Path) = Path().apply { addPath(path); lineTo(p[p.size - 3] * 2f, h); lineTo(p[0] * 2f, h); close() }
    val pieces = s.blocks.pieces(t, i0, i1, w0, w1, w / 2f)
    val joined = if (s.nowAndThen) s.blocks.pieces(t, i0, i1, w0, w1, w / 2f, bridge = true) else pieces
    val gaps = joined.size < pieces.size
    // reads this close together are one line; further apart it is thin between them, and each read stands out
    val close = gaps && w / pieces.size <= DOT_EVERY
    val trend = if (gaps && !close) Path() else null
    for (p in joined) { val path = pathOf(p); (trend ?: line).addPath(path); area?.addPath(under(p, path)) }
    if (trend != null) for (p in pieces) if (p.size > 3 || p[1] != p[2]) line.addPath(pathOf(p))
    if (!close) for (p in pieces) if (p.size == 3 && p[1] == p[2]) dots += Offset(p[0] * 2f, y(p[1]))
    return Curve(line, area, trend, dots)
}

/** Reads joined by a line are shown one by one with more than this much room for each, px. */
private const val DOT_EVERY = 14f

/** The colour of a parameter's chart; null while it is not on the charts. */
private fun chartColor(picked: List<String>, key: String): Color? = picked.indexOf(key).let { if (it >= 0) laneColor(it) else null }

/** Every row of the table at once: from twenty rows to three is four taps, not seventeen. */
@Composable
private fun AllRows(all: Boolean, modifier: Modifier = Modifier, onSet: (Boolean) -> Unit) {
    Chip(if (all) "Снять все" else "Отметить все", false, { onSet(!all) }, if (all) Lucide.X else Lucide.ListChecks, modifier = modifier)
}

/** The log's parameters by group, a chip each; a picked one in the [colour] of its chart or of the table. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SeriesGroups(series: List<LogSeries>, colour: (String) -> Color?, onToggle: (String) -> Unit, size: androidx.compose.ui.unit.TextUnit = 13.sp) {
    series.groupBy { it.group }.forEach { (g, list) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(groupIcon(g), null, tint = C.Violet, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            T(g, size, C.Sub, weight = FontWeight.Medium)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            list.forEach { s ->
                SeriesChip(s.title, colour(s.key), size) { onToggle(s.key) }
            }
        }
    }
}

/** All the parameters on the width of the screen, where most logs fit without scrolling. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SeriesDialog(
    series: List<LogSeries>, colour: (String) -> Color?, count: String, full: Boolean, hint: String, onToggle: (String) -> Unit,
    above: (@Composable () -> Unit)? = null, onClose: () -> Unit,
) {
    CarAlertDialog(
        onDismissRequest = onClose, textScrolls = false,
        title = {
            // the count goes under the title where both have no room in a line
            androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Lucide.ChartLine, null, tint = C.Violet, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                    T("Параметры", 20.sp, weight = FontWeight.SemiBold)
                }
                T(count, 13.sp, if (full) C.Orange else C.Sub, modifier = Modifier.align(Alignment.CenterVertically))
            }
        },
        text = {
            Column(Modifier.cueScroll(C.Card), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                T(hint, 13.sp, C.Sub)
                above?.invoke()
                SeriesGroups(series, colour, onToggle)
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClose) { Text("Готово", color = C.Violet) } },
        containerColor = C.Card, titleContentColor = C.Text, textContentColor = C.Text,
    )
}

/** A button over the bottom of a list that has more below: a tap scrolls on. */
@Composable
private fun MoreBelow(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = CircleShape
    Row(
        modifier.padding(bottom = 2.dp).heightIn(min = LocalMinTap.current).clip(shape).background(C.Card)
            .border(1.dp, C.Violet, shape).tapClickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T("ещё ниже", 13.sp, C.Text, FontWeight.Medium)
        Spacer(Modifier.width(6.dp))
        Icon(Lucide.ChevronsDown, null, tint = C.Violet, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun SeriesChip(text: String, color: Color?, size: androidx.compose.ui.unit.TextUnit, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        // a finger's target on a car screen: 48 dp high at least (it was about 30)
        Modifier.heightIn(min = LocalMinTap.current).clip(shape).background(if (color != null) color.copy(alpha = 0.18f) else C.CardHi)
            .border(1.dp, color ?: C.Border, shape).tapClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (color != null) { Box(Modifier.size(8.dp).clip(CircleShape).background(color)); Spacer(Modifier.width(6.dp)) }
        T(text, size, if (color != null) C.Text else C.Sub)
    }
}

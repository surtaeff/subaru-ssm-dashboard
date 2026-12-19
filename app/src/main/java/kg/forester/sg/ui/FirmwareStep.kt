package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.CircleCheck
import com.composables.icons.lucide.Download
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.RotateCw
import com.composables.icons.lucide.TriangleAlert
import com.composables.icons.lucide.X
import kg.forester.sg.data.ScreenModel
import kg.forester.sg.packs.PackFs
import kg.forester.sg.packs.PackManager
import kg.forester.sg.packs.UsbFirmware
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the flasher's first step says, from the images' state and the fetch. Pure, for the test. */
internal object FirmwareStepText {
    enum class Look { READY, WORKING, PROBLEM, TODO }

    data class Line(val look: Look, val sub: String, val action: String?)

    /**
     * [queued]: the fetch waits behind another pack (the speech model, a body); [offline]: no network Android has
     * checked, so the fetch is between its retries. Both said as they are, not as «Скачиваю: 0 %».
     */
    fun of(statuses: List<UsbFirmware.Status>?, percent: Int?, error: String?, queued: Boolean = false, offline: Boolean = false): Line = when {
        percent != null && queued -> Line(Look.WORKING, "Жду очереди: сначала скачивается другой пакет", "Остановить")
        percent != null && offline -> Line(Look.WORKING, if (percent == 0) "Жду сеть: скачаю, когда она появится" else "Жду сеть: скачано $percent %, продолжу, когда она появится", "Остановить")
        percent != null -> Line(Look.WORKING, "Скачиваю: $percent %", "Остановить")
        statuses == null -> Line(Look.WORKING, "Проверяю файл…", null)
        statuses.all { it == UsbFirmware.Status.READY } -> Line(Look.READY, "Скачана и проверена (SHA-256): прошивается без интернета", null)
        error != null -> Line(Look.PROBLEM, error, "Повторить")
        statuses.any { it == UsbFirmware.Status.DAMAGED } -> Line(Look.PROBLEM, "Файл повреждён, прошивать его нельзя: скачайте заново", "Скачать заново")
        // an older app's image: whole, but this version's screens need the new one
        statuses.any { it == UsbFirmware.Status.OUTDATED } -> Line(Look.TODO, "Вышла новая прошивка для этой версии приложения: скачайте её", "Обновить")
        else -> Line(Look.TODO, "Нужна один раз: дальше прошивается без интернета", "Скачать")
    }
}

/**
 * Step 1 of «Прошить экран»: this board's firmware on the unit, checked. Shows its size, the fetch with its progress,
 * the failure with «Повторить», a damaged file with «Скачать заново». True when every image the board needs is
 * there with the catalog's SHA-256: only then the flash button works.
 */
@Composable
fun FirmwareStep(m: ScreenModel): Boolean {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val v by PackFs.version.collectAsState()
    val jobs by PackManager.jobs.collectAsState()
    val ids = UsbFirmware.packIds(m)
    val statuses by produceState<List<UsbFirmware.Status>?>(null, m, v) {
        value = withContext(Dispatchers.IO) { ids.map { UsbFirmware.check(ctx, m, it.endsWith("_pre3")) } }
    }
    val cat = PackManager.catalog(ctx)
    val bytes = ids.sumOf { cat[it]?.size ?: 0L }
    val mine = ids.mapNotNull { jobs[it] }
    val running = mine.filter { it.running }
    val percent = if (running.isEmpty()) null else (running.sumOf { it.done } * 100 / running.sumOf { it.total }.coerceAtLeast(1)).toInt().coerceIn(0, 100)
    // while a fetch is on: is there a network at all (looked at every 2 s, a binder call off the main thread)
    val fetching = percent != null
    val offline by produceState(false, fetching) {
        if (!fetching) { value = false; return@produceState }
        while (true) {
            value = withContext(Dispatchers.IO) { !networkValidated(ctx) }
            kotlinx.coroutines.delay(2000)
        }
    }
    val line = FirmwareStepText.of(statuses, percent, mine.firstOrNull { !it.running && it.error != null }?.error,
        queued = running.isNotEmpty() && running.all { it.queued }, offline = offline)
    val tint = when (line.look) {
        FirmwareStepText.Look.READY -> C.Green
        FirmwareStepText.Look.WORKING -> C.Violet
        FirmwareStepText.Look.PROBLEM -> C.Orange
        FirmwareStepText.Look.TODO -> C.Sub
    }
    val shape = RoundedCornerShape(12.dp)
    // the panel is narrow (360 dp): the action goes under the text, so the title and the line keep their width
    androidx.compose.foundation.layout.Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(shape).background(C.CardHi)
            .border(1.dp, if (line.look == FirmwareStepText.Look.PROBLEM) C.Orange.copy(alpha = 0.5f) else C.Border, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(
                when (line.look) {
                    FirmwareStepText.Look.READY -> Lucide.CircleCheck
                    FirmwareStepText.Look.PROBLEM -> Lucide.TriangleAlert
                    else -> Lucide.Download
                }, null, tint = tint, modifier = Modifier.size(22.dp),
            )
            Column(Modifier.weight(1f)) {
                T((if (ids.size > 1) "Прошивки этой платы" else "Прошивка этой платы") + " · ${(bytes + 1023) / 1024} КБ", 14.sp, weight = FontWeight.SemiBold, maxLines = 2)
                T(line.sub, 12.sp, if (line.look == FirmwareStepText.Look.PROBLEM) C.Orange else C.Sub, maxLines = 3)
                if (percent != null) {
                    Spacer(Modifier.height(6.dp))
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { percent / 100f }, modifier = Modifier.fillMaxWidth().height(6.dp), color = C.Violet, trackColor = C.Border,
                    )
                }
            }
        }
        line.action?.let { a ->
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Chip(a, a != "Остановить", {
                    if (a == "Остановить") ids.forEach { PackManager.cancel(it) }
                    else ctx.applicationContext.let { app -> kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { UsbFirmware.fetch(app, m) } }
                }, if (a == "Остановить") Lucide.X else if (a == "Скачать" || a == "Обновить") Lucide.Download else Lucide.RotateCw)
            }
        }
    }
    return statuses?.all { it == UsbFirmware.Status.READY } == true
}

/** A network Android has checked reaches the internet (true when it can't tell: the fetch's own text then). */
private fun networkValidated(ctx: android.content.Context): Boolean = runCatching {
    val cm = ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return@runCatching false) ?: return@runCatching false
    caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}.getOrDefault(true)

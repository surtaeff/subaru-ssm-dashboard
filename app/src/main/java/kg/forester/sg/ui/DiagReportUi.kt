package kg.forester.sg.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Copy
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Share2
import com.composables.icons.lucide.X
import kg.forester.sg.data.CodeLog
import kg.forester.sg.data.DiagReport
import kg.forester.sg.data.DistanceUnits
import kg.forester.sg.data.FalseCodes
import kg.forester.sg.data.I18n
import kg.forester.sg.data.LinkState
import kg.forester.sg.data.Repo
import kg.forester.sg.data.tr
import kg.forester.sg.service.CodeJournal
import kg.forester.sg.service.Maintenance
import kg.forester.sg.service.RateText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** «Отчёт» on «Ошибки»: what has been read, as text to send (see [DiagReport]). Nothing is asked of the car for it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiagReportSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    // the car by its ECU: a name the driver typed may be the plate or their own, and the report is sent to others
    val (title, sub) = rememberCarHeader(typed = false)
    // as of the moment it was opened: the text that is read is the text that is sent
    val input by produceState<DiagReport.Input?>(null) { value = withContext(Dispatchers.IO) { reportInput(ctx, listOf(title, sub).filter { it.isNotBlank() }.joinToString(" · ")) } }
    var vin by remember { mutableStateOf(false) }
    CarSheet(onClose, 760.dp, 620.dp, head = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Отчёт о диагностике", 20.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconTap(Lucide.X, "Закрыть", onClose)
        }
        val i = input
        if (i != null) {
            val text = remember(i, vin) { DiagReport.text(i.copy(showVin = vin)) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Поделиться", false, { share(ctx, text) }, Lucide.Share2)
                Chip("Скопировать", false, {
                    clip.setText(AnnotatedString(text))
                    android.widget.Toast.makeText(ctx, tr("Скопировано"), android.widget.Toast.LENGTH_SHORT).show()
                }, Lucide.Copy)
                if (i.vin.isNotEmpty()) Chip("Показать VIN", vin, { vin = !vin })
            }
            Spacer(Modifier.height(8.dp))
        }
    }) {
        val i = input ?: return@CarSheet
        if (i.memory != null && i.memory.ms == null && i.engine == null) {
            T("Карта памяти блока ещё не снята. Закройте отчёт, нажмите «Прочитать ошибки» на заглушённом моторе и откройте его снова", 14.sp, C.Orange)
            Spacer(Modifier.height(8.dp))
        } else if (i.memory == null && i.engine == null && i.gearbox == null) {
            T("Ошибки ещё не прочитаны. Закройте отчёт, нажмите «Прочитать ошибки» и откройте его снова: коды попадут сюда", 14.sp, C.Orange)
            Spacer(Modifier.height(8.dp))
        }
        val lines = remember(i, vin) { DiagReport.text(i.copy(showVin = vin)).lines() }
        Column(Modifier.fillMaxWidth()) {
            for (l in lines) if (l.isEmpty()) Spacer(Modifier.height(10.dp)) else T(I18n.raw(l), 14.sp)
        }
    }
}

/** Off the main thread: the journal and the odometer are read from the disk. */
private fun reportInput(ctx: Context, car: String): DiagReport.Input {
    val s = Repo.settings
    val now = System.currentTimeMillis()
    val demo = Repo.demoOn.value || Repo.linkDemo.value
    val id = CodeJournal.car()
    val obd = Repo.obdMode.value
    val connected = Repo.link.value == LinkState.CONNECTED || demo
    // read on this car, and not in the demo for the car's report or the other way round
    fun read(tcu: Boolean): DiagReport.Read? {
        val r = (if (tcu) DtcRepo.lastGearbox else DtcRepo.lastEngine)?.takeIf { it.demo == demo && it.car == id } ?: return null
        return DiagReport.Read(r.ms, r.hits.map { h ->
            DiagReport.Code(h.def.code, I18n.pick(h.def.descRu.ifBlank { h.def.desc }, h.def.desc.ifBlank { h.def.descRu }), h.current, h.memorized,
                h.current && FalseCodes.known(id, tcu, h.def.tmpAddr, h.def.bit))
        }, obd = id.startsWith(CodeLog.OBD), partly = r.partly)
    }
    val diag = DtcRepo.lastEngine?.takeIf { it.demo == demo && it.car == id }?.diag
    val e = Repo.live.value
    val g = Repo.guard.value
    fun num(v: Float?, digits: Int, unit: String): String? = v?.let { fmtF(it, digits) + unit }
    val live = if (!connected) emptyList() else listOfNotNull(
        e.coolantC?.let { "Температура ОЖ" to "$it °C" },
        num(e.batteryV, 1, " " + tr("В"))?.let { "Напряжение" to it },
        e.rpm?.let { "Обороты" to "$it" },
        num(e.afCorrPct, 1, " %")?.let { "Коррекция A/F" to it },
        num(e.afLearnPct, 1, " %")?.let { "Обучение A/F" to it },
        g.iam?.let { "IAM" to "${kg.forester.sg.data.IamScale.text(it)} ${tr(kg.forester.sg.data.IamScale.unit)}".trim() },
        num(g.flkc, 2, "°")?.let { "FLKC" to it },
        num(g.learnedDeg, 1, "°")?.let { "Выученный УОЗ" to it },
        if (demo || e.rpm == null) null else Repo.ecuRate.look(android.os.SystemClock.elapsedRealtime()).let { "Обновление данных" to tr(RateText.rate(it)) },
    )
    // the journal is the car's own: the demo's report has none
    val journal = if (demo) emptyList() else CodeJournal.load().let { st ->
        st.entries.filter { it.car == id }.map { x ->
            "${x.code} · ${tr(codeUnit(x.unit))} · ${tr(CodeLog.came(x))} · ${tr(CodeLog.ended(x, CodeLog.presentNow(st, x, connected, now)))}"
        }
    }
    return DiagReport.Input(
        version = kg.forester.sg.CrashLog.version, nowMs = now, demo = demo, car = car,
        rom = if (demo || id.startsWith(CodeLog.OBD)) "" else id,
        // connected and not read: the VIN kept from before may be another car's
        vin = if (demo) "" else Repo.vin.value.ifEmpty { if (connected) "" else s.lastVin },
        mileage = runCatching { Maintenance.odometer() }.getOrNull()?.takeIf { !demo }?.let { tr(DistanceUnits.distanceText(it)) } ?: "",
        engine = read(false), gearbox = read(true),
        // a unit that runs both gives the gearbox's codes among the engine's
        hasGearbox = s.gearbox != "mt" && !Repo.tcuShared.value && !obd && Repo.ssm1.value == null && !kg.forester.sg.data.CarKind.other.value,
        obd = diag?.let(::obdLines).orEmpty(), live = live, journal = journal,
        memory = Repo.ssm1.value?.takeIf { !demo && (it.rom.dc.isEmpty() || it.rom.seen != null) }?.let { u ->
            val m = DtcRepo.lastSurvey?.takeIf { it.romId == u.romId }
            DiagReport.Memory(m?.ms, m?.lines.orEmpty(), m?.changes?.map { it.text() }, u.rom.seen,
                if (u.rom.seen == null) emptyList() else m?.let { kg.forester.sg.ssm.Ssm1Codes.strange(u.rom, it.bytes) }.orEmpty())
        },
    )
}

private fun obdLines(d: DtcRepo.ObdDiag): List<String> = buildList {
    d.readiness?.let { r ->
        add(tr(if (r.mil) "«Чек» горит" else "«Чек» не горит") + ". " + tr("Готовность систем самодиагностики") + ": " +
            if (r.notReady == 0) tr("все тесты пройдены") else tr("не готово:") + " " + r.monitors.filter { !it.ready }.joinToString(", ") { tr(it.name) })
    }
    d.freeze?.let { f ->
        if (f.dtc != null) {
            add(tr("Стоп-кадр (код ${f.dtc})") + ":")
            for ((n, v) in f.values) add("${tr(n)}: ${tr(v)}")
        }
    }
}

private fun share(ctx: Context, text: String) {
    runCatching {
        ctx.startActivity(
            Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), tr("Отправить отчёт"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

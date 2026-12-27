package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.ChartLine
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.X
import kg.forester.sg.data.CodeLog
import kg.forester.sg.data.DistanceUnits
import kg.forester.sg.data.I18n
import kg.forester.sg.data.LinkState
import kg.forester.sg.data.Repo
import kg.forester.sg.service.CodeJournal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The unit a journal line is about, as it reads after the code. */
internal fun codeUnit(unit: String) = if (unit == CodeLog.GEARBOX) "АКПП" else "двигатель"

/** «Журнал» on «Ошибки»: when each code came and whether it is gone (see [CodeLog]). */
@Composable
internal fun CodeJournalSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val connected = Repo.link.collectAsState().value == LinkState.CONNECTED
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { CodeJournal.load() } }
    val state by CodeJournal.state.collectAsState()
    val s = state
    // the CSV log written while a code came, if it is still there (a week at most)
    val logs by produceState(emptyMap<CodeLog.Entry, File>(), s) {
        value = withContext(Dispatchers.IO) {
            val since = System.currentTimeMillis() - 8L * 24 * 3_600_000L
            s?.entries.orEmpty().filter { it.afterMs != null && it.seenMs > since }
                .mapNotNull { e -> logsOver(ctx, e.afterMs ?: e.seenMs, e.seenMs).lastOrNull()?.let { e to it } }.toMap()
        }
    }
    var viewing by remember { mutableStateOf<File?>(null) }
    CarSheet(onClose, 760.dp, 620.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Журнал кодов", 20.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconTap(Lucide.X, "Закрыть", onClose)
        }
        val how = when {
            Repo.settings.gentlePoll -> "При щадящем обмене коды сами не проверяются. Нажмите «Прочитать ошибки»"
            Repo.ssm1.value != null -> "У старых ЭБУ (SSM1) коды сами не проверяются. Нажмите «Прочитать ошибки»"
            Repo.obdMode.value -> "По OBD-II сама проверяется только лампа и число кодов. Какие это коды, журнал узнаёт после «Прочитать ошибки»"
            else -> null
        }
        if (how != null) { T(how, 13.sp, C.Orange); Spacer(Modifier.height(6.dp)) }
        if (s == null) return@CarSheet
        if (s.entries.isEmpty()) {
            T(if (how != null) "Пока пусто" else "Пока пусто. CarPulse сам проверяет коды примерно раз в 5 минут, на ходу реже, и записывает сюда новые", 15.sp, C.Sub)
            return@CarSheet
        }
        val car = CodeJournal.car()
        val now = System.currentTimeMillis()
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            items(s.entries) { e ->
                val present = CodeLog.presentNow(s, e, connected, now)
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    T("${e.code} · ${codeUnit(e.unit)}", 16.sp, if (present) C.Orange else C.Text, FontWeight.SemiBold)
                    val what = I18n.pick(e.ru.ifBlank { e.en }, e.en.ifBlank { e.ru })
                    if (what.isNotBlank()) T(what, 14.sp)
                    T(CodeLog.came(e) + (e.odoKm?.let { " · " + DistanceUnits.distanceText(it.toDouble()) } ?: ""), 13.sp, C.Sub)
                    T(CodeLog.ended(e, present), 13.sp, if (present) C.Red else if (e.goneMs != null) C.Green else C.Sub)
                    // a copy of the settings from another car, or the unit was changed
                    if (e.car != car && car.isNotEmpty()) T(if (e.car.startsWith(CodeLog.OBD)) "Другая машина" else "Другой ЭБУ, ROM ${e.car}", 12.sp, C.Sub)
                    logs[e]?.let { f -> Spacer(Modifier.height(4.dp)); SmallAction("Открыть лог", Lucide.ChartLine) { viewing = f } }
                }
            }
        }
    }
    viewing?.let { f ->
        CarDialog({ viewing = null }, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(C.Bg).padding(12.dp)) { LogViewer(f, bare = false) { viewing = null } }
        }
    }
}

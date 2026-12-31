package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Bell
import com.composables.icons.lucide.BellOff
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Trash2
import kg.forester.sg.data.CustomAlarm
import kg.forester.sg.data.CustomAlarms
import kg.forester.sg.data.Repo

private fun num(v: Float): String = DialOptions.marksText(listOf(v))

/** «Свои тревоги» in «Мониторинг» → «Предупреждения»: the list with a switch, a pencil and «Добавить». */
@Composable
internal fun CustomAlarmList() {
    val list by Repo.customAlarms.collectAsState()
    val avail by Repo.rrAvailable.collectAsState()
    var editing by remember { mutableStateOf<CustomAlarm?>(null) }
    SettingHint("Любой параметр, свой порог и свой текст: баннер и голос, когда значение держится за порогом секунду")
    list.forEach { kept ->
        val ind = Metrics.of(kept.metric, avail)
        val a = ind?.alarmNow(kept) ?: kept
        val paused = ind != null && ind.unit != a.unit
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(a.text.ifBlank { ind?.title ?: a.metric }, 15.sp, if (a.on) C.Text else C.Sub, maxLines = 2)
                T("${kg.forester.sg.data.tr(ind?.title ?: a.metric)} ${if (a.above) ">" else "<"} ${num(a.limit)} ${kg.forester.sg.data.tr(a.unit)}", 12.sp, C.Sub, maxLines = 2)
                if (paused) T("На паузе: единицы изменились, задайте порог заново", 12.sp, C.Orange, maxLines = 2)
            }
            IconTap(if (a.on) Lucide.Bell else Lucide.BellOff, "Включена", { save(list.map { if (it.id == a.id) a.copy(on = !a.on) else it }) }, tint = if (a.on) C.Violet else C.Sub)
            IconTap(Lucide.Pencil, "Изменить", { editing = a }, tint = C.Violet)
        }
    }
    Spacer(Modifier.height(6.dp))
    if (list.size < CustomAlarms.MAX) SmallAction("Добавить тревогу", Lucide.Plus) {
        editing = CustomAlarm(CustomAlarms.nextId(list), "", true, Float.NaN, Float.NaN, "")
    }
    editing?.let { a ->
        AlarmEditor(a, isNew = list.none { it.id == a.id },
            onSave = { n -> save(if (list.any { it.id == n.id }) list.map { if (it.id == n.id) n else it } else list + n); editing = null },
            onDelete = { save(list.filter { it.id != a.id }); editing = null }, onClose = { editing = null })
    }
}

private fun save(list: List<CustomAlarm>) { Repo.settings.customAlarms = list }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmEditor(a: CustomAlarm, isNew: Boolean, onSave: (CustomAlarm) -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    val avail by Repo.rrAvailable.collectAsState()
    var metric by remember { mutableStateOf(a.metric) }
    var above by remember { mutableStateOf(a.above) }
    var limit by remember { mutableStateOf(if (a.limit.isNaN()) "" else num(a.limit)) }
    var hyst by remember { mutableStateOf(if (a.hyst.isNaN()) "" else num(a.hyst)) }
    var text by remember { mutableStateOf(a.text) }
    var danger by remember { mutableStateOf(a.danger) }
    var running by remember { mutableStateOf(a.running) }
    var picking by remember { mutableStateOf(false) }
    val ind = if (metric.isEmpty()) null else Metrics.of(metric, avail)
    val limitN = CustomAlarms.number(limit)
    val hystN = if (hyst.isBlank()) 0f else CustomAlarms.number(hyst)?.takeIf { it >= 0f }
    val unit = ind?.unit ?: a.unit
    val ready = metric.isNotEmpty() && (ind != null || metric == a.metric) && limitN != null && hystN != null
    if (picking) ValuePicker("За чем следить", metric, onPick = { id ->
        metric = id
        // a start for the way back: two hundredths of the scale, so the line itself doesn't chatter
        Metrics.of(id, avail)?.let { n -> hyst = num(kotlin.math.abs(n.max - n.min) * 0.02f) }
        picking = false
    }, onClose = { picking = false })
    CarSheet(onClose, 640.dp, 640.dp, head = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            T(if (isNew) "Новая тревога" else "Своя тревога", 18.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (!isNew) { IconTap(Lucide.Trash2, "Удалить", onDelete, tint = C.Red); Spacer(Modifier.width(8.dp)) }
            Chip("Отмена", false, onClose)
            Spacer(Modifier.width(8.dp))
            Chip("Сохранить", ready, {
                if (ready) onSave(a.copy(metric = metric, above = above, limit = limitN!!, hyst = hystN!!, text = text.trim().take(CustomAlarms.MAX_TEXT), unit = unit, danger = danger, running = running))
            })
        }
    }) {
        SettingsSection("Параметр")
        Chip(ind?.title ?: metric.ifEmpty { "Выбрать…" }, ind != null, { picking = true }, ind?.icon)
        SettingsSection("Когда")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip("Выше", above, { above = true })
            Chip("Ниже", !above, { above = false })
            FormField(if (unit.isEmpty()) "Порог" else "${kg.forester.sg.data.tr("Порог")}, ${kg.forester.sg.data.tr(unit)}", limit, Modifier.weight(1f), KeyboardType.Text) { limit = it.take(10) }
            FormField("Гистерезис", hyst, Modifier.weight(1f), KeyboardType.Text) { hyst = it.take(10) }
        }
        T("Гистерезис: на сколько значение должно вернуться за порог, чтобы тревога могла сработать снова", 12.sp, C.Sub, modifier = Modifier.padding(top = 4.dp))
        SettingsSection("Что сказать")
        FormField("Текст (пусто: название и значение)", text, Modifier.fillMaxWidth()) { text = it.take(CustomAlarms.MAX_TEXT) }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Предупреждение", !danger, { danger = false })
            Chip("Опасность (красная)", danger, { danger = true })
        }
        SwitchRow("Только на заведённом моторе", "Иначе давление масла сработает при каждом включении зажигания", running) { running = it }
    }
}

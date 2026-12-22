package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.ListChecks
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.X
import kg.forester.sg.data.Repo
import kg.forester.sg.data.TableCfg
import kg.forester.sg.service.EngineGuard

/** «Таблица»: the parameters the driver picked, each with the trip's lowest, the value now and the highest. */
@Composable
internal fun TableCard(info: String, m: Modifier, style: String) {
    val cfg = remember(style) { TableCfg.parse(style) }
    val avail by Repo.rrAvailable.collectAsState()
    val ctx = rememberMetricCtx()
    Panel(m, padding = 10.dp) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // the rows share the height, up to a size past which it is only air; the text goes by the row
            val head = (maxHeight / (cfg.ids.size + 1)).coerceIn(14.dp, 30.dp)
            val row = ((maxHeight - head) / cfg.ids.size).coerceAtMost(64.dp)
            val small = (head.value * 0.62f).coerceIn(10f, 16f).sp
            val text = (row.value * 0.58f).coerceIn(9f, 30f).sp
            Column {
                Row(Modifier.fillMaxWidth().height(head), verticalAlignment = Alignment.CenterVertically) {
                    FitText("Таблица", small, Modifier.weight(NAME), C.Sub, min = 8.sp)
                    for (h in listOf("Мин", "Сейчас", "Макс")) FitText(h, small, Modifier.weight(if (h == "Сейчас") NOW else SIDE), C.Sub, min = 8.sp, textAlign = TextAlign.End)
                }
                cfg.ids.forEachIndexed { i, id ->
                    Box(Modifier.fillMaxWidth().height(1.dp).background(C.Border.copy(alpha = 0.7f)))
                    TableRow(id, Metrics.of(id, avail), ctx, text, Modifier.height(row - 1.dp).then(if (i % 2 == 1) Modifier.background(C.Ink.copy(alpha = 0.04f)) else Modifier))
                }
            }
        }
    }
}

private const val NAME = 1.9f
private const val SIDE = 1f
private const val NOW = 1.2f

@Composable
private fun TableRow(id: String, ind: Indicator?, ctx: State<MetricCtx>, size: androidx.compose.ui.unit.TextUnit, m: Modifier) {
    val v = metricSlot(ctx, id to ind) { ind?.read(it)?.takeIf { x -> !x.isNaN() } }
    val now by rememberDigits { ind?.text(v.value) ?: "—" }
    val range by tableRangeState(id, ind, v)
    Row(m.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val unit = ind?.unit.orEmpty()
        val name = ind?.short ?: id.removePrefix("rr:")
        FitText(if (unit.isEmpty()) name else "${kg.forester.sg.data.tr(name)}, ${kg.forester.sg.data.tr(unit)}", size * 0.8f, Modifier.weight(NAME), C.Text, min = 8.sp)
        FitText(range?.let { ind?.text(it.first) } ?: "—", size * 0.85f, Modifier.weight(SIDE), MinMarkColor, min = 8.sp, textAlign = TextAlign.End)
        FitText(now, size, Modifier.weight(NOW), if (ind?.warn(v.value) == true) C.Warn else C.Ink, FontWeight.Bold, min = 9.sp, textAlign = TextAlign.End)
        FitText(range?.let { ind?.text(it.second) } ?: "—", size * 0.85f, Modifier.weight(SIDE), MaxMarkColor, min = 8.sp, textAlign = TextAlign.End)
    }
}

/** The trip's range of a table's value: the cards' own where they keep one, else what the guard keeps for the tables. */
@Composable
private fun tableRangeState(id: String, ind: Indicator?, v: State<Float?>): State<Pair<Float, Float>?> {
    if (id in EngineGuard.RANGE_KEYS) return tripRangeState(id, v)
    val on = Repo.settings.feature("minmax")
    val all = Repo.tableRange.collectAsState()
    return remember(id, ind, v, on) {
        derivedStateOf { if (!on || ind == null) null else all.value[EngineGuard.tableKey(ind)] }
    }
}

/** What the table shows: its rows in order, a tap takes one out; below, everything there is to add. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TableEditor(style: String, onChange: (String) -> Unit, onClose: () -> Unit) {
    val cfg = remember(style) { TableCfg.parse(style) }
    val avail by Repo.rrAvailable.collectAsState()
    CarSheet(onClose, 820.dp, 640.dp, head = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            T("Таблица: строки ${cfg.ids.size} из ${TableCfg.MAX}", 18.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Chip("Как было", false, { onChange("") })
            Spacer(Modifier.width(8.dp))
            Chip("Готово", true, onClose)
        }
        Spacer(Modifier.height(8.dp))
    }) {
        T("В таблице (нажмите, чтобы убрать)", 12.sp, C.Sub)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            cfg.ids.forEach { id ->
                Chip(Metrics.of(id, avail)?.title ?: id.removePrefix("rr:"), true, { if (cfg.ids.size > 1) onChange(TableCfg(cfg.ids - id).format()) }, Lucide.X)
            }
        }
        Metrics.all(avail, Repo.settings.watchIds).filter { it.id !in cfg.ids }.groupBy { it.group }.forEach { (group, list) ->
            T(group, 12.sp, C.Sub, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                list.forEach { ind -> Chip(ind.title, false, { if (cfg.ids.size < TableCfg.MAX) onChange(TableCfg(cfg.ids + ind.id).format()) }, ind.icon) }
            }
        }
        T("Другие параметры ЭБУ появятся здесь, если отметить их на экране «Датчики»", 12.sp, C.Sub, modifier = Modifier.padding(top = 10.dp))
    }
}

internal val TableIcon get() = Lucide.ListChecks

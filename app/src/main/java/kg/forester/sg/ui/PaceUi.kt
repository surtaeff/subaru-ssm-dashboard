package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Minus
import com.composables.icons.lucide.Plus
import kg.forester.sg.data.CanEcu
import kg.forester.sg.data.CarKind
import kg.forester.sg.data.Pace
import kg.forester.sg.data.PollPace
import kg.forester.sg.data.PollRate
import kg.forester.sg.data.PollRates
import kg.forester.sg.data.Repo
import kg.forester.sg.data.RrAge
import kg.forester.sg.data.TableCfg
import kg.forester.sg.data.TileCfg

/** The values a card shows, as metric ids: one for most, all of a «Таблица» and a «Спорт-дисплей»; none for the map, the music and the like. */
internal fun cardValues(cfg: TileCfg, slot: (Int) -> String = { Repo.settings.slot(it) }): List<String> = when (cfg.id) {
    TableCfg.CARD -> TableCfg.parse(cfg.style).ids
    "defi" -> SportCfg.parse(cfg.style).let { it.arc + it.table }.distinct()
    "turbo" -> listOf("boost", "targetBoost", "wgdc")
    "tach" -> listOf("rpm")
    "speedo" -> listOf("speed")
    else -> cardMetric(cfg.id, slot).let { id -> if (id.isNotEmpty() && Metrics.of(id, Repo.rrAvailable.value) != null) listOf(id) else emptyList() }
}

internal fun paceColor(p: Pace): Color = when (p) { Pace.EVERY -> C.Green; Pace.TURNS -> C.Yellow; Pace.RARE -> C.Red }

internal fun paceText(p: Pace): String = when (p) {
    Pace.EVERY -> "в каждом запросе"
    Pace.TURNS -> "по очереди, раз в 1–3 секунды"
    Pace.RARE -> "раз в 10 секунд"
}

/** Values asked by address, SSM: elsewhere (OBD-II, a sports ECU, another make) there is no choice and no plan to show. */
@Composable
private fun asked(): Boolean = !(Repo.obdMode.collectAsState().value || CanEcu.active || CarKind.other.collectAsState().value)

/** The fast poll brings everything in every frame (an ELM327 has no stream: its values are asked in turns whatever the switch says). */
private fun streaming(): Boolean = Repo.settings.streamOn && RrAge.turnMs == 0L

private fun params(): Map<String, IntArray> = Repo.rrAvailable.value.filter { it.id in Repo.settings.watchIds }.associate { it.id to it.addresses }

/** How fast [cfg]'s value is read, null when it is none of the engine unit's: its dot in the edit mode. */
@Composable
internal fun cardPace(cfg: TileCfg): Pace? {
    if (!asked()) return null
    val plan = PollPace.plan.collectAsState().value
    val rates = PollRates.chosen.collectAsState().value
    return PollPace.ofAll(cardValues(cfg), plan, rates, streaming(), params())
}

/** The dots in words, for the edit bar: only where there are dots. */
@Composable
internal fun PaceLegend() {
    if (!asked()) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        T("Опрос:", 13.sp, C.Sub, maxLines = 1)
        for ((p, name) in listOf(Pace.EVERY to "быстро", Pace.TURNS to "по очереди", Pace.RARE to "редко")) Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(11.dp).clip(CircleShape).background(paceColor(p)))
            Spacer(Modifier.width(4.dp))
            T(name, 13.sp, C.Sub, maxLines = 1)
        }
    }
}

/**
 * «Опрос» in the card's menu: each value of the card more or less often than the rest. One that is in every request anyway
 * and one that isn't the engine unit's say so: with no line at all it looked forgotten (Alexander, 2026-12-28).
 */
@Composable
internal fun PollRateRows(cfg: TileCfg) {
    val ids = cardValues(cfg)
    if (ids.isEmpty() || !asked()) return
    val plan = PollPace.plan.collectAsState().value
    val rates = PollRates.chosen.collectAsState().value
    val stream = streaming()
    val params = params()
    val one = ids.size == 1
    fun pace(id: String) = PollPace.of(id, plan, rates, stream, params)
    fun name(id: String) = Metrics.of(id, Repo.rrAvailable.value)?.name ?: id
    val can = ids.filter { PollRates.offered(it).isNotEmpty() && pace(it) != null }
    if (!one && can.isNotEmpty()) T("Опрос", 14.sp, C.Sub, FontWeight.SemiBold, maxLines = 1,
        modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 2.dp))
    for (id in can) {
        val offered = PollRates.offered(id)
        val now = rates[id] ?: PollRate.USUAL
        val at = offered.indexOf(now).coerceAtLeast(0)
        fun set(i: Int) { offered.getOrNull(i)?.let { Repo.settings.pollRates = PollRates.with(PollRates.chosen.value, id, it) } }
        MenuStepper(if (one) "Опрос" else name(id), now.title, Lucide.Minus, at < offered.lastIndex, { set(at + 1) }, Lucide.Plus, at > 0) { set(at - 1) }
        if (one) PaceLine(pace(id), if (stream && pace(id) == Pace.EVERY) "быстрый опрос и так присылает всё сразу" else if (stream) "в быстрый опрос не поместилось, читается отдельно" else pace(id)?.let(::paceText).orEmpty())
    }
    val fixed = ids.filter { it in PollPace.ALWAYS }
    if (one && can.isEmpty()) {
        if (fixed.isNotEmpty()) PaceLine(Pace.EVERY, "Опрос: в каждом запросе. По этому значению идут расход, замеры и предупреждения, поэтому реже нельзя")
        else PaceLine(null, "Опрос: значение не из ЭБУ двигателя, его опрос не замедляет")
    } else if (!one && fixed.isNotEmpty()) PaceLine(Pace.EVERY, "Всегда в каждом запросе: " + fixed.joinToString(", ") { name(it) })
}

@Composable
private fun PaceLine(p: Pace?, text: String) {
    Row(Modifier.widthIn(max = 340.dp).fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (p != null) {
            Box(Modifier.size(11.dp).clip(CircleShape).background(paceColor(p)))
            Spacer(Modifier.width(8.dp))
        }
        T(text, 12.sp, C.Sub, maxLines = 4)
    }
}

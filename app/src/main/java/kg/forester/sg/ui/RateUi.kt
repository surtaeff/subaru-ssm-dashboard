package kg.forester.sg.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kg.forester.sg.data.Repo
import kg.forester.sg.service.RateLook
import kg.forester.sg.service.RateText
import kotlinx.coroutines.delay

/**
 * How often the units really answer and how long they were silent in the last minute (see [kg.forester.sg.service.RateMeter]),
 * asked once a second while it is on the screen. Beside the link's state, and under the switches that change it.
 */
@Composable
internal fun RateRows() {
    val demo = Repo.demoOn.collectAsState().value || Repo.linkDemo.collectAsState().value
    var ecu by remember { mutableStateOf(RateLook()) }
    var tcu by remember { mutableStateOf(RateLook()) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = android.os.SystemClock.elapsedRealtime()
            ecu = Repo.ecuRate.look(now)
            tcu = Repo.tcuRate.look(now)
            delay(1000)
        }
    }
    InfoRow("Обновление данных", if (demo) "демо" else RateText.rate(ecu))
    if (!demo) {
        InfoRow("Паузы за минуту", RateText.pauses(ecu))
        if (tcu.ageMs != null) InfoRow("Данные АКПП", RateText.gearbox(tcu))
    }
    SettingHint("Считается по ответам ЭБУ. Стрелки между ответами движутся плавно, поэтому на глаз частоту не определить. " +
        "Без быстрого опроса так часто приходят обороты, газ и наддув, остальное реже, по очереди")
}

/** The values the driver made faster or rarer in the cards' menus (data/PollRates), and the way back to the app's own pace. */
@Composable
internal fun ValueRates() {
    val chosen = kg.forester.sg.data.PollRates.chosen.collectAsState().value
    fun names(rate: kg.forester.sg.data.PollRate) = chosen.filterValues { it == rate }.keys.map { Metrics.of(it, Repo.rrAvailable.value)?.title ?: it }.sorted().joinToString(", ")
    Spacer(Modifier.height(6.dp))
    SettingHint("Читать чаще или реже можно в меню «⋯» карточки. Кнопки «⋯» появляются, если удерживать палец на экране с карточками, нужная строка называется «Опрос». Цветная точка на карточке: " +
        "зелёная — значение в каждом запросе, жёлтая — по очереди, раз в 1–3 секунды, красная — раз в 10 секунд. Действует без быстрого опроса")
    if (chosen.isEmpty()) return
    names(kg.forester.sg.data.PollRate.FAST).let { if (it.isNotEmpty()) InfoRow("Чаще", it) }
    names(kg.forester.sg.data.PollRate.RARE).let { if (it.isNotEmpty()) InfoRow("Реже", it) }
    Spacer(Modifier.height(4.dp))
    Chip("вернуть обычный опрос", false, { Repo.settings.pollRates = emptyMap() })
}

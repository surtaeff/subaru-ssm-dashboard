package kg.forester.sg.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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

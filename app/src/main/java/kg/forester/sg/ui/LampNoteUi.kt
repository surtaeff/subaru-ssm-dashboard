package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kg.forester.sg.data.Repo
import kg.forester.sg.service.Alerts
import kg.forester.sg.service.LampLog
import kg.forester.sg.ssm.SsmTrace

/**
 * Once on a car whose ABS and DCCD lamps have lit with the stream (see service.LampCare): why the fast poll is off and
 * what to do about lit lamps. A window over Home, so only at a standstill and with no alert to cover.
 */
@Composable
fun LampNote() {
    val due by Repo.lampNote.collectAsState()
    if (!due) return
    val live = Repo.live.collectAsState()
    val gps = Repo.gps.collectAsState()
    val alert = Alerts.current.collectAsState()
    val shows by remember { derivedStateOf { diagonalPromptShows(true, live.value.speedKmh, gps.value?.speedKmh, alert.value != null) } }
    if (!shows) return
    fun close() { Repo.settings.lampNote = false }
    CarAlertDialog(
        onDismissRequest = ::close,
        confirmButton = { Chip("Понятно", true, ::close) },
        title = { T("Быстрый опрос выключен", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column {
                T("На Impreza STI с таким же ЭБУ во время быстрого опроса загорались лампы ABS и DCCD. Пока они горят, ABS может не " +
                    "работать, поэтому на этой машине быстрый опрос теперь выключен", 14.sp)
                Spacer(Modifier.height(8.dp))
                T("Если лампы горят: остановитесь, выключите зажигание и запустите двигатель снова", 14.sp)
                Spacer(Modifier.height(8.dp))
                T("Обороты, газ и наддув обновляются около 5 раз в секунду и без него. Включить обратно: Настройки → Функции → " +
                    "«Быстрый опрос»", 14.sp, C.Sub)
            }
        },
    )
}

/**
 * «Лампы ABS/DCCD: горят / не горят» under the fast poll's switch, for the cars it matters on (LampCare.marksShown): a
 * press writes the moment into the journal with the engine's and the stream's times ([LampLog]).
 */
@Composable
fun LampMarks() {
    var told by remember { mutableStateOf("") }
    fun mark(lit: Boolean) {
        SsmTrace.log(LampLog.state.line(lit), keep = true)
        told = if (lit) "Записано: лампы горят. Отправьте журнал разработчику" else "Записано: лампы не горят"
    }
    Column {
        SettingHint("Лампы ABS и DCCD сейчас. Отметьте после каждого запуска двигателя: в журнал попадёт время от запуска, по нему ищем причину")
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Лампы ABS/DCCD горят", false, { mark(true) })
            Chip("не горят", false, { mark(false) })
        }
        if (told.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            T(told, 12.sp, C.Sub)
        }
    }
}

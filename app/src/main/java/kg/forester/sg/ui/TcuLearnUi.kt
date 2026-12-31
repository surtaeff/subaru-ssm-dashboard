package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kg.forester.sg.data.LinkState
import kg.forester.sg.data.Repo
import kg.forester.sg.service.EcuLink
import kg.forester.sg.ssm.SsmClient
import kg.forester.sg.ssm.SsmTrace
import kg.forester.sg.ssm.TcuLearn
import kg.forester.sg.ssm.TcuLearn.Step
import kg.forester.sg.ssm.TcuParams
import kg.forester.sg.ssm.TcuReset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The walk going on and its window: they outlive the screen, a head unit may rebuild it when the ignition comes back. */
internal object LearnWalk {
    var now: TcuLearn? by mutableStateOf(null)
    var open by mutableStateOf(false)
}

/** Whether the helper can be opened: a transmission unit of its own that knows Clear Memory 2, or a walk going on. */
internal fun learnOffered(line: TcuReset.Line, going: Boolean): Boolean =
    going || (TcuReset.lineBlock(line) == null && !line.inEngine && TcuReset.supported(line.tcu))

/** What the car shows at the moment, with the place in the walk. */
private class LearnView(val step: Step, val note: TcuLearn.Note?, val left: Int?, val floored: Boolean, val atf: Int?, val range: String?, val rpm: Int?, val gas: Float?)

private const val LEARN_EVERY_MS = 250L
/** The engine's values older than this are of before the ignition went off. */
private const val LEARN_FRESH_MS = 3_000L

/** The helper through the learning of a 4EAT after the reset ([TcuLearn]): it reads and counts, nothing is written. */
@Composable
internal fun TcuLearnDialog(onClose: () -> Unit) {
    val walk = remember { LearnWalk.now ?: TcuLearn().also { LearnWalk.now = it } }
    var atf by remember { mutableStateOf<Int?>(null) }
    var range by remember { mutableStateOf<String?>(null) }

    fun view(): LearnView {
        val live = Repo.live.value.takeIf { System.currentTimeMillis() - it.timeMs < LEARN_FRESH_MS }
        return LearnView(walk.step, walk.note, walk.leftS(System.currentTimeMillis()), walk.gasFloored, atf, range, live?.rpm, live?.pedalPct ?: live?.throttlePct)
    }
    var v by remember { mutableStateOf(view()) }

    LaunchedEffect(walk) {
        var side: SsmClient? = null
        var told: Step? = null
        try {
            while (true) {
                val client = EcuLink.client?.takeIf { Repo.link.value == LinkState.CONNECTED }
                // the poll by plain requests meanwhile: each of ours would stop the stream (EcuLink.sideReads)
                if (client != null && EcuLink.sideReads !== client) { EcuLink.sideReads = client; side = client }
                val unit = Repo.tcuInit.value
                val got = if (client == null || unit == null) null else withContext(Dispatchers.IO) {
                    val addrs = TcuLearn.addresses(unit)
                    EcuLink.use { it.read(addrs, SsmClient.TCU) }?.let { TcuParams.decode(addrs, it, System.currentTimeMillis(), unit) }
                }
                atf = got?.atfC ?: atf.takeIf { client != null }
                range = got?.range
                val live = view()
                // an answer missed on a line that is up says nothing about the lever
                if (client == null || got != null || walk.step !in LEVER_STEPS) walk.see(TcuLearn.Seen(client != null, range, live.rpm, live.gas), System.currentTimeMillis())
                if (walk.step != told) {
                    told = walk.step
                    SsmTrace.log("AT learning: ${walk.step}, note ${walk.note}, lever $range, ATF $atf, rpm ${live.rpm}, gas ${live.gas}", keep = true)
                }
                v = view()
                delay(LEARN_EVERY_MS)
            }
        } finally {
            if (side != null && EcuLink.sideReads === side) EcuLink.sideReads = null
        }
    }

    fun next() { walk.next(); v = view() }
    fun leave() { LearnWalk.now = null; onClose() }

    CarAlertDialog(
        // a tap past the window must not lose the place in the walk
        onDismissRequest = {},
        containerColor = C.CardHi,
        title = { T("Обучение АКПП: шаг ${v.step.ordinal + 1} из ${Step.entries.size}", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column {
                v.note?.let {
                    T(learnNote(it), 15.sp, C.Orange, FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                }
                T(learnText(v.step, v.floored), 17.sp, weight = FontWeight.SemiBold)
                if (v.step in LEVER_STEPS) {
                    Spacer(Modifier.height(12.dp))
                    LeverRow(v.step)
                }
                learnReading(v)?.let { (text, good) ->
                    Spacer(Modifier.height(12.dp))
                    T(text, 20.sp, if (good) C.Green else C.Orange, FontWeight.SemiBold)
                }
                learnHint(v.step)?.let {
                    Spacer(Modifier.height(12.dp))
                    T(it, 14.sp, C.Sub)
                }
                if (v.step == Step.WARM && (Repo.checkEngine.value?.gearbox ?: 0) > 0) {
                    Spacer(Modifier.height(10.dp))
                    T("В блоке АКПП есть коды ошибок: сначала разберитесь с ними, инструкция требует, чтобы их не было.", 14.sp, C.Orange)
                }
            }
        },
        confirmButton = {
            when (v.step) {
                Step.WARM -> (v.atf == null || v.atf in TcuLearn.ATF_C).let { ok -> TextButton({ next() }, enabled = ok) { T("Дальше", 16.sp, if (ok) C.Violet else C.Sub) } }
                Step.REVERSE -> (v.range == null || v.range == "R").let { ok -> TextButton({ next() }, enabled = ok) { T("Дальше", 16.sp, if (ok) C.Violet else C.Sub) } }
                Step.LEARNING -> TextButton({ next() }) { T("Мигание прекратилось", 16.sp, C.Violet) }
                Step.FINISH -> TextButton({ leave() }) { T("Готово", 16.sp, C.Violet) }
                else -> TextButton({ next() }) { T("Пропустить шаг", 16.sp, C.Sub) }
            }
        },
        dismissButton = { if (v.step != Step.FINISH) TextButton({ leave() }) { T("Прервать", 16.sp, C.Text) } },
    )
}

private val LEVER_STEPS = listOf(Step.P, Step.R, Step.N, Step.D, Step.N2)

/** P, R, N, D, N: what is done, what is now. */
@Composable
private fun LeverRow(at: Step) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
    LEVER_STEPS.forEach { s ->
        T(s.name.take(1), if (s == at) 30.sp else 20.sp, if (s < at) C.Green else if (s == at) C.activeText(C.Violet) else C.Sub, FontWeight.Bold)
    }
}

private fun learnNote(n: TcuLearn.Note): String = when (n) {
    TcuLearn.Note.EARLY -> "Зажигание включили раньше чем через 30 секунд. Выключите его ещё раз."
    TcuLearn.Note.ORDER -> "Селектор оказался не в том положении. Начните снова с P."
    TcuLearn.Note.ENGINE -> "Двигатель завели раньше времени. Выключите зажигание и повторите."
}

private fun learnText(s: Step, floored: Boolean): String = when (s) {
    Step.WARM -> "Поставьте машину на подъёмник, чтобы все четыре колеса были в воздухе. Селектор в P, стояночный тормоз затянут. Заведите двигатель и прогрейте АКПП до 60–90 °C."
    Step.REVERSE -> "Нажмите тормоз и переведите селектор в R. Выключите фары, кондиционер, подогрев сидений, обогрев стекла и всё остальное."
    Step.OFF -> "Выключите зажигание, селектор оставьте в R. Нажмите педаль тормоза до упора и не отпускайте до конца обучения."
    Step.ON -> "Тормоз нажат до упора. Включите зажигание, двигатель не заводите."
    Step.P -> "Переведите селектор в P и подождите."
    Step.R -> "Переведите селектор в R и подождите."
    Step.N, Step.N2 -> "Переведите селектор в N и подождите."
    Step.D -> "Переведите селектор в D и подождите."
    Step.GAS -> if (floored) "Теперь медленно и полностью отпустите газ." else "Тормоз держите. Медленно нажмите газ до упора."
    Step.START -> "Заведите двигатель, пусть работает на холостых. Тормоз не отпускайте."
    Step.DRIVE -> "Переведите селектор в D. Тормоз держите, газ не трогайте."
    Step.LEARNING -> "Смотрите на лампу AT OIL TEMP (на Legacy это SPORT). Мигает 2 раза в секунду: обучение идёт, держите тормоз и ничего не трогайте."
    Step.FINISH -> "Обучение закончено. Селектор в N, выключите зажигание, затем селектор в P."
}

private fun learnHint(s: Step): String? = when (s) {
    Step.WARM -> "Сначала сделайте сброс адаптаций АКПП: обучение идёт после него. Порядок взят из инструкции Subaru на 4EAT, у 5EAT он может отличаться. Приложение только читает данные и считает секунды, в блок ничего не пишет."
    Step.OFF -> "Магнитола может погаснуть вместе с зажиганием, время всё равно посчитается. Если окно закроется, откройте его снова: шаг сохранится, пока приложение не закрыто."
    Step.LEARNING -> "Мигание прекратилось: обучение закончено. Лампа не мигает или мигает 4 раза в секунду: прервите, выключите зажигание и начните заново со сброса."
    else -> null
}

/** What is read for the step, and whether it is as wanted; null where there is nothing to show. */
private fun learnReading(v: LearnView): Pair<String, Boolean>? = when (v.step) {
    Step.WARM -> v.atf?.let { "ATF $it °C" to (it in TcuLearn.ATF_C) }
    Step.REVERSE -> v.range?.let { "Селектор: $it" to (it == "R") }
    Step.OFF -> (v.left?.let { "Осталось $it с" } ?: "Жду, пока выключится зажигание") to (v.left != null)
    Step.ON -> "Жду ответа блока АКПП" to false
    Step.P, Step.R, Step.N, Step.D, Step.N2 -> v.left?.let { "Держите ещё $it с" to true } ?: ("Селектор: ${v.range ?: "—"}" to false)
    Step.GAS -> v.gas?.let { "Газ ${it.toInt()} %" to v.floored }
    Step.START -> v.rpm?.let { "$it об/мин" to (it > TcuLearn.RUNNING_RPM) }
    Step.DRIVE -> v.range?.let { "Селектор: $it" to (it == "D") }
    Step.LEARNING, Step.FINISH -> null
}

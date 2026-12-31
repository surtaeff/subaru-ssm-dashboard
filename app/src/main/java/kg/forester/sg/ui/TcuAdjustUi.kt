package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Minus
import com.composables.icons.lucide.Plus
import kg.forester.sg.data.Repo
import kg.forester.sg.data.tr
import kg.forester.sg.service.EcuLink
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.SsmTrace
import kg.forester.sg.ssm.TcuAdjust
import kg.forester.sg.ssm.TcuReset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The unit that holds the gearbox's adjustments, and why it can't be asked now. */
private class Holder(val unit: EcuInit?, val inEngine: Boolean, val block: String?) {
    val list = unit?.let { TcuReset.adjustments(it) }.orEmpty()
}

private fun holder(): Holder {
    val line = resetLine()
    val unit = TcuAdjust.unit(line, Repo.ecuInit.value)
    return Holder(unit, line.inEngine, TcuAdjust.block(line, unit))
}

/** «Поправки АКПП» under the transmission's codes, on a unit that lists them; greyed out with the reason while it can't be asked. */
@Composable
fun TcuAdjustSection() {
    val now by produceState<Holder?>(null) {
        while (true) {
            value = holder()
            delay(500)
        }
    }
    var open by remember { mutableStateOf(false) }
    val h = now
    if (open) TcuAdjustDialog { open = false }
    if (h == null || h.list.isEmpty()) return
    Spacer(Modifier.height(18.dp))
    T("Поправки АКПП", 13.sp, C.Sub, FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    ActionButton("Линейное давление и другие", h.block == null) { open = true }
    h.block?.let {
        Spacer(Modifier.height(4.dp))
        T(it, 12.sp, C.Sub)
    }
}

private enum class AdjustStage { READING, EDIT, CONFIRM, WRITING, DONE, FAILED }

@Composable
private fun TcuAdjustDialog(onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf(AdjustStage.READING) }
    var error by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf<Holder?>(null) }
    /** What the unit holds, and what it is to hold. */
    var old by remember { mutableStateOf(IntArray(0)) }
    var to by remember { mutableStateOf(IntArray(0)) }

    fun fail(text: String) { error = text; stage = AdjustStage.FAILED }

    LaunchedEffect(Unit) {
        val h = holder()
        h.block?.let { fail(it); return@LaunchedEffect }
        SsmTrace.log("TCU adjustments: SSM ID ${h.unit?.ssmId}, ROM ID ${h.unit?.romId}, ${h.list.size} of them" + if (h.inEngine) ", in the engine unit" else "", keep = true)
        val v = withContext(Dispatchers.IO) { EcuLink.use { TcuReset.readAdjustments(it, h.list, "read", TcuAdjust.dest(h.inEngine)) } }
        when {
            v == null -> fail("Блок не ответил: поправки не прочитаны")
            !TcuAdjust.sane(h.list, v) -> fail("По адресам поправок блок вернул значения вне допустимых пределов. Похоже, у него там что-то другое, поэтому приложение ничего туда не пишет.")
            else -> { unit = h; old = v; to = v.copyOf(); stage = AdjustStage.EDIT }
        }
    }

    fun write() {
        val h = unit ?: return
        stage = AdjustStage.WRITING
        scope.launch {
            val again = holder()
            // the ignition may have been on and off meanwhile: the same unit, the car still standing
            val why = again.block ?: if (again.unit?.romId != h.unit?.romId || again.inEngine != h.inEngine) "Ответил другой блок: откройте поправки заново" else null
            if (why != null) { fail(why); return@launch }
            val out = withContext(Dispatchers.IO) { EcuLink.use { TcuAdjust.write(it, h.list, old, to, TcuAdjust.dest(h.inEngine)) } }
            when {
                out == null -> fail("Нет связи с адаптером: ничего не записано")
                out.now == null -> fail("Блок перестал отвечать, что он записал, неизвестно. Выключите зажигание на 10 секунд, включите и прочитайте поправки снова.")
                out.done(to) -> { old = out.now; stage = AdjustStage.DONE }
                else -> {
                    old = out.now
                    fail("Блок принял не всё. Сейчас в нём: " + h.list.indices.joinToString("; ") { tr(TcuAdjust.name(h.list[it])) + " " + tr(TcuAdjust.shown(h.list[it], out.now[it])) })
                }
            }
        }
    }

    val list = unit?.list.orEmpty()
    val changed = list.indices.filter { to[it] != old[it] }
    val busy = stage == AdjustStage.READING || stage == AdjustStage.WRITING
    CarAlertDialog(
        // a tap past the dialog closes it only where nothing is half done
        onDismissRequest = { if (stage == AdjustStage.DONE || stage == AdjustStage.FAILED || stage == AdjustStage.EDIT && changed.isEmpty()) onClose() },
        containerColor = C.CardHi,
        title = {
            T(
                when (stage) {
                    AdjustStage.READING, AdjustStage.EDIT -> "Поправки АКПП"
                    AdjustStage.CONFIRM -> "Записать поправки в блок?"
                    AdjustStage.WRITING -> "Запись…"
                    AdjustStage.DONE -> "Поправки записаны"
                    AdjustStage.FAILED -> "Не получилось"
                },
                18.sp, weight = FontWeight.SemiBold,
            )
        },
        text = {
            Column {
                when (stage) {
                    AdjustStage.READING -> T("Читаю поправки из блока…", 15.sp)
                    AdjustStage.EDIT -> {
                        T("Сдвиг от заводских значений, как в FreeSSM. Меняйте понемногу.", 13.sp, C.Sub)
                        Spacer(Modifier.height(6.dp))
                        list.forEachIndexed { i, a ->
                            AdjustRow(a, to[i], to[i] != old[i]) { by -> to = to.copyOf().also { it[i] = TcuAdjust.moved(a, it[i], by) } }
                        }
                        if (list.indices.any { !list[it].inRange(to[it]) }) {
                            Spacer(Modifier.height(6.dp))
                            T("Оранжевым отмечено то, что вне пределов FreeSSM: такое могла записать другая программа. «Заводские» вернут всё на место.", 13.sp, C.Orange)
                        }
                    }
                    AdjustStage.CONFIRM -> {
                        changed.forEach { i ->
                            T(tr(TcuAdjust.name(list[i])) + ": " + tr(TcuAdjust.shown(list[i], old[i])) + " → " + tr(TcuAdjust.shown(list[i], to[i])), 15.sp, weight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(10.dp))
                        T("Больше давления: переключения жёстче, насосу и фрикционам тяжелее. Меньше давления: фрикционы могут " +
                            "проскальзывать и подгорать, это опаснее. Если коробка пинается или буксует, поправка только скроет неисправность.", 14.sp)
                        Spacer(Modifier.height(10.dp))
                        T("Запись экспериментальная: адреса и пределы взяты из FreeSSM, на машине с коробкой её ещё не проверяли. " +
                            "Зажигание включено, двигатель заглушен, селектор в P.", 14.sp, C.Orange)
                    }
                    AdjustStage.WRITING -> T("Не выключайте зажигание…", 15.sp)
                    AdjustStage.DONE -> {
                        T("Блок принял значения, и при повторном чтении они те же.", 15.sp, C.Green)
                        Spacer(Modifier.height(10.dp))
                        T("Выключите зажигание на 10 секунд, включите и откройте поправки снова: они должны остаться. Сброс ошибок АКПП " +
                            "возвращает заводские, после снятия клеммы АКБ их тоже стоит проверить.", 14.sp)
                    }
                    AdjustStage.FAILED -> T(error, 15.sp, C.Orange)
                }
            }
        },
        confirmButton = {
            when (stage) {
                AdjustStage.EDIT -> TextButton({ stage = AdjustStage.CONFIRM }, enabled = changed.isNotEmpty()) { T("Записать", 16.sp, if (changed.isEmpty()) C.Sub else C.Violet) }
                AdjustStage.CONFIRM -> TextButton({ write() }) { T("Записать", 16.sp, C.Red) }
                else -> TextButton(onClose, enabled = !busy) { T(if (busy) "Подождите" else "Готово", 16.sp, if (busy) C.Sub else C.Violet) }
            }
        },
        dismissButton = {
            when (stage) {
                AdjustStage.EDIT -> Row {
                    if (list.indices.any { to[it] != list[it].rawDefault })
                        TextButton({ to = IntArray(list.size) { list[it].rawDefault } }) { T("Заводские", 16.sp, C.Text) }
                    TextButton(onClose) { T("Закрыть", 16.sp, C.Text) }
                }
                AdjustStage.CONFIRM -> TextButton({ stage = AdjustStage.EDIT }) { T("Назад", 16.sp, C.Text) }
                else -> kotlin.Unit
            }
        },
    )
}

/** One adjustment: its name, a step down, the value ([touched]: not what the unit holds), a step up. */
@Composable
private fun AdjustRow(a: TcuReset.Adjustment, raw: Int, touched: Boolean, step: (Int) -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        T(TcuAdjust.name(a), 14.sp, modifier = Modifier.weight(1f), maxLines = 2)
        IconTap(Lucide.Minus, "Меньше", { step(-1) })
        T(TcuAdjust.shown(a, raw), 15.sp, if (!a.inRange(raw)) C.Orange else if (touched) C.activeText(C.Violet) else C.Text, FontWeight.SemiBold,
            Modifier.widthIn(min = roomFor(96.dp, 15f)), maxLines = 1, textAlign = TextAlign.Center)
        IconTap(Lucide.Plus, "Больше", { step(1) })
    }

package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kg.forester.sg.data.RearWb
import kg.forester.sg.data.Repo

/**
 * «ШДК на входе второй лямбды» ([RearWb]): the switch, what the gauge gives at 0 V and at 5 V, and the voltage with its AFR
 * of now, so the driver can hold it against the gauge itself.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RearWidebandSetting() {
    val s = Repo.settings
    var on by remember { mutableStateOf(s.rearWb) }
    var at0 by remember { mutableStateOf(num(s.rearWb0)) }
    var at5 by remember { mutableStateOf(num(s.rearWb5)) }
    fun keep() {
        val a = at0.toAfr() ?: return
        val b = at5.toAfr() ?: return
        if (a != b) { s.rearWb0 = a; s.rearWb5 = b }
    }
    SwitchRow("ШДК на входе второй лямбды", "Для ШДК (AEM и других), чей выход 0–5 В заведён в ЭБУ вместо задней лямбды. AFR с него появится рядом " +
        "со штатным: карточка «AFR внешнего ШДК», панели, таблица и лог. Предупреждения о смеси по-прежнему идут по штатному датчику", on) {
        on = it; s.rearWb = it
    }
    if (!on) return
    Spacer(Modifier.height(4.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((name, a, b) in RearWb.KNOWN) Chip(name, at0.toAfr() == a && at5.toAfr() == b, { at0 = num(a); at5 = num(b); keep() })
    }
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { Field("AFR при 0 В", at0) { at0 = it; keep() } }
        Box(Modifier.weight(1f)) { Field("AFR при 5 В", at5) { at5 = it; keep() } }
    }
    Spacer(Modifier.height(4.dp))
    val g by Repo.guard.collectAsState()
    val connected = Repo.ecuInit.collectAsState().value != null
    val given = Repo.rrAvailable.collectAsState().value.any { it.id == RearWb.PARAM }
    val v = g.rearO2V
    when {
        v != null -> T("Сейчас %.2f В".format(v) + (g.afrExt?.let { ", AFR %.1f".format(it) } ?: ", сигнала нет"), 13.sp, C.Text)
        connected && !given -> T("Этот ЭБУ не отдаёт вход второй лямбды", 12.sp, C.Orange)
    }
    T("Сравните с самим прибором на холостых и под нагрузкой. Если цифры расходятся, поправьте значения при 0 и 5 В по его инструкции. " +
        "Если бедная смесь упирается в одно число, ЭБУ не видит на этом входе всего напряжения", 12.sp, C.Sub)
}

private fun num(v: Float): String = "%.4f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.')

private fun String.toAfr(): Float? = trim().replace(',', '.').toFloatOrNull()?.takeIf { it in 5f..30f }

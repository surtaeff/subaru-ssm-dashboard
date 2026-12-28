package kg.forester.sg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kg.forester.sg.data.IdleOwn
import kg.forester.sg.data.Repo
import kg.forester.sg.service.IdleRef

/** The driver's own norm for one row of the idle table ([IdleOwn]): from and to, or the factory's again. [now]: the value measured. */
@Composable
internal fun IdleOwnDialog(table: IdleRef.Table, row: IdleRef.Row, now: Float?, onClose: () -> Unit) {
    fun text(v: Float) = "%.2f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.')
    var lo by remember { mutableStateOf(text(row.lo)) }
    var hi by remember { mutableStateOf(text(row.hi)) }
    val key = IdleOwn.key(table.key, row.key)
    val typed = IdleOwn.read(lo, hi)
    CarAlertDialog(
        onDismissRequest = onClose, containerColor = C.CardHi,
        title = { T("${row.title}: своя норма", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column {
                T("Для машины с доработками. Значение в этих границах будет считаться нормой вместо заводского.", 13.sp, C.Sub)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { FormField("От, ${row.unit}", lo, Modifier.fillMaxWidth(), androidx.compose.ui.text.input.KeyboardType.Text) { lo = it.take(8) } }
                    Box(Modifier.weight(1f)) { FormField("До, ${row.unit}", hi, Modifier.fillMaxWidth(), androidx.compose.ui.text.input.KeyboardType.Text) { hi = it.take(8) } }
                }
                Spacer(Modifier.height(8.dp))
                T("Завод: ${row.stock ?: row.norm}", 13.sp, C.Sub)
                if (now != null) T("У вас сейчас: %.${row.decimals}f ${row.unit}".format(now), 13.sp)
                if (typed == null) T("Впишите два числа", 13.sp, C.Orange)
            }
        },
        confirmButton = {
            TextButton({ typed?.let { Repo.settings.idleOwn = IdleOwn.chosen.value + (key to it); onClose() } }, enabled = typed != null) { Text("Сохранить") }
        },
        dismissButton = {
            if (row.stock != null) TextButton({ Repo.settings.idleOwn = IdleOwn.chosen.value - key; onClose() }) { Text("Вернуть заводскую") }
            else TextButton(onClose) { Text("Отмена") }
        },
    )
}

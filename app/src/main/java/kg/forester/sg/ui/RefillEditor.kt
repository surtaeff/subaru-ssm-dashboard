package kg.forester.sg.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.X
import kg.forester.sg.data.Refill
import kg.forester.sg.data.Repo
import kg.forester.sg.service.FuelInput
import kg.forester.sg.service.RefillBook
import kg.forester.sg.service.RefillDate
import java.util.Calendar

/**
 * A date and time set with ▲/▼ under each part (day, month, year, hours, minutes by 5): big targets a finger hits in
 * a moving car, where a phone's date picker is small or missing on a head unit. Never later than now.
 */
@Composable
fun DateTimeStepper(ms: Long, onChange: (Long) -> Unit, modifier: Modifier = Modifier) {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    @Composable
    fun part(text: String, field: Int, step: Int = 1) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconTap(Lucide.ChevronUp, "Больше", { onChange(RefillDate.shift(ms, field, step, System.currentTimeMillis())) }, tint = C.Violet)
        T(text, 20.sp, weight = FontWeight.Bold, maxLines = 1)
        IconTap(Lucide.ChevronDown, "Меньше", { onChange(RefillDate.shift(ms, field, -step, System.currentTimeMillis())) }, tint = C.Violet)
    }
    @Composable
    fun sep(text: String) = T(text, 20.sp, C.Sub, FontWeight.Bold, maxLines = 1)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        part("%02d".format(c.get(Calendar.DAY_OF_MONTH)), Calendar.DAY_OF_MONTH)
        sep(".")
        part("%02d".format(c.get(Calendar.MONTH) + 1), Calendar.MONTH)
        sep(".")
        part("%02d".format(c.get(Calendar.YEAR) % 100), Calendar.YEAR)
        Spacer(Modifier.width(10.dp))
        part("%02d".format(c.get(Calendar.HOUR_OF_DAY)), Calendar.HOUR_OF_DAY)
        sep(":")
        part("%02d".format(c.get(Calendar.MINUTE)), Calendar.MINUTE, 5)
    }
}

/**
 * A refill of the journal opened by a tap: its date and time, litres, price, «до полного», the fuel (with the gas
 * system on) and delete. What it does to the tank's level and the next calibration is in [RefillBook.afterChange];
 * the coefficient changes only by the driver's «Применить».
 */
@Composable
fun RefillEditDialog(r: Refill, onClose: () -> Unit, onDone: (String) -> Unit) {
    val s = Repo.settings
    val lpgOn by Repo.lpgOn.collectAsState()
    var time by remember { mutableStateOf(r.timeMs) }
    var liters by remember { mutableStateOf(fmt(r.liters, 2)) }
    var price by remember { mutableStateOf(fmt(r.pricePerL, 2)) }
    var full by remember { mutableStateOf(r.full) }
    var gas by remember { mutableStateOf(r.gas) }
    var error by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    var applied by remember { mutableStateOf("") }
    val version by Repo.dataVersion.collectAsState()
    val journal = rememberQuery(version to r.gas) { Repo.db.refills(r.gas) }.value
    val methane = r.gas && s.lpgMethane
    val u = if (gas && s.lpgMethane) "м³" else "л"
    CarSheet(onClose, 640.dp, head = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(if (r.gas) "Заправка газа" else "Заправка", 20.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconTap(Lucide.X, "Закрыть", onClose)
        }
    }) {
        T("Дата и время", 13.sp, C.Sub)
        DateTimeStepper(time, { time = it })
        Spacer(Modifier.height(8.dp))
        if (lpgOn || r.gas) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Бензин", !gas, { gas = false })
                Chip("Газ", gas, { gas = true })
            }
            Spacer(Modifier.height(8.dp))
        }
        NumField(if (gas) "Сколько залил, $u" else "Сколько залил, литров", liters) { liters = it }
        Spacer(Modifier.height(8.dp))
        NumField("Цена за ${if (u == "м³") "м³" else "литр"}, ${s.currency}", price) { price = it }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { full = !full }) {
            Checkbox(full, { full = it }, colors = CheckboxDefaults.colors(checkedColor = C.Purple))
            T(if (gas) "До отсечки (полный баллон)" else "До полного бака", 15.sp)
        }
        // what this full refill said of the coefficient: the driver may take it with a tap
        val kNow = if (r.gas) s.lpgK else s.fuelK
        val hint = journal?.let { RefillBook.suggestion(r, it, kNow, RefillBook.range(r.gas), RefillBook.minComputed(r.gas)) }
        // kept once applied: k then equals the hint, and the block would vanish before its «применён» could show
        if (hint != null && (applied.isNotEmpty() || kotlin.math.abs(hint.k - kNow) >= 0.005)) {
            Spacer(Modifier.height(6.dp))
            val unit = if (methane) "м³" else "л"
            T(
                "По этой заправке: залито ${fmt(hint.actual)} $unit, по расчёту ${fmt(hint.computed)} $unit → " +
                    "коэффициент ${fmt(hint.k, 3)} (сейчас ${fmt(kNow, 3)})", 13.sp, C.Sub,
            )
            if (applied.isEmpty()) {
                Spacer(Modifier.height(4.dp))
                SmallAction("Применить ${fmt(hint.k, 3)}", null) {
                    RefillBook.applyK(r.gas, hint.k)
                    applied = "Коэффициент ${fmt(hint.k, 3)} применён"
                }
            } else T(applied, 13.sp, C.Green)
        }
        Spacer(Modifier.height(6.dp))
        T("Коэффициент при изменении не пересчитывается. Остаток поправится на разницу литров, если заправка после последней полной", 12.sp, C.Sub)
        if (error.isNotEmpty()) T(error, 13.sp, C.Red)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) {
                ActionButton("Сохранить", true) {
                    val l = FuelInput.field(liters, "Литры", 0.01..1000.0, 2, blankError = true)
                    val p = FuelInput.field(price, "Цена", FuelInput.PRICE_RANGE, 2)
                    val bad = listOfNotNull(l.error, p.error)
                    if (bad.isNotEmpty() || l.value == null) { error = bad.joinToString("\n"); return@ActionButton }
                    val typeChanged = gas != r.gas
                    val now = r.copy(
                        timeMs = time, liters = l.value, pricePerL = p.value ?: 0.0, full = full, gas = gas,
                        // counted for the other fuel: meaningless for this one
                        odoComputedL = if (typeChanged) 0.0 else r.odoComputedL, kBefore = if (typeChanged) 0.0 else r.kBefore,
                    )
                    val notes = RefillBook.edit(now)
                    onDone((listOf("Заправка изменена") + notes).joinToString(". "))
                }
            }
            Box(Modifier.weight(1f)) { ActionButton("Удалить", true, danger = true) { deleting = true } }
        }
    }
    if (deleting) ConfirmDialog(
        "Удалить заправку?", "Запись пропадёт из журнала. Коэффициент не изменится", "Удалить",
        onConfirm = { onDone((listOf("Заправка удалена") + RefillBook.delete(r)).joinToString(". ")) },
        onDismiss = { deleting = false },
    )
}

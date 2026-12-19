package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.*
import kg.forester.sg.addons.AddonNeeds
import kg.forester.sg.addons.AddonOps
import kg.forester.sg.addons.Addons
import kg.forester.sg.data.tr
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A preset whose cards belong to add-ons that are off (spec 11): the mark on its card and the question before it goes
 * on. The preset window (its design is another branch's) only calls [AddonNeedsBadge] and [applyWithAddons].
 */
object AddonPresetGate {
    class Ask(val cards: List<String>, val off: Set<String>, val apply: () -> Unit)

    val ask = MutableStateFlow<Ask?>(null)
}

/** Puts [apply] through: at once when the preset's add-ons are on, else after the question. */
fun applyWithAddons(cards: List<String>, apply: () -> Unit) {
    val off = AddonNeeds.missing(Addons.reg, cards, Addons.on)
    if (off.isEmpty()) apply() else AddonPresetGate.ask.value = AddonPresetGate.Ask(cards, off, apply)
}

/** «Нужно: Медиа, Карты» over a preset's card while those add-ons are off. */
@Composable
fun AddonNeedsBadge(cards: List<String>, content: @Composable () -> Unit) {
    val on = Addons.state.collectAsState().value.on
    val off = AddonNeeds.missing(Addons.reg, cards, on)
    if (off.isEmpty()) { content(); return }
    Box {
        content()
        Row(
            Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(8.dp)).background(C.Sheet.copy(alpha = 0.92f))
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Lucide.Puzzle, null, tint = C.Warn, modifier = Modifier.size(14.dp))
            androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 4.dp))
            T("Нужно: " + Addons.reg.all.filter { it.id in off }.joinToString(", ") { tr(it.title) }, 11.sp, C.Warn, maxLines = 1)
        }
    }
}

/** The question itself; one host in the activity's root. */
@Composable
fun AddonGateHost() {
    val a by AddonPresetGate.ask.collectAsState()
    val ask = a ?: return
    val close = { AddonPresetGate.ask.value = null }
    val parts = AddonNeeds.describe(Addons.reg, ask.cards, ask.off, AddonImpact::cardTitle)
        .joinToString(", ") { (t, cards) -> tr(t) + if (cards.isEmpty()) "" else " (" + cards.joinToString(", ") { tr(it) } + ")" }
    CarAlertDialog(
        onDismissRequest = close,
        containerColor = C.CardHi,
        title = { T("Нужны дополнения", 18.sp, weight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                T("Этому пресету нужны дополнения: $parts", 15.sp)
                T("Без них эти карточки сохранятся в раскладке, но будут скрыты, пока дополнения выключены", 13.sp, C.Sub)
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton({
                close()
                Addons.controller.apply(AddonOps.enable(Addons.reg, Addons.on, ask.off), "on ${ask.off.joinToString(",")} (preset)")
                ask.apply()
            }) { T("Включить и применить", 16.sp, C.Violet) }
        },
        dismissButton = {
            Row {
                androidx.compose.material3.TextButton(close) { T("Отмена", 16.sp, C.Text) }
                androidx.compose.material3.TextButton({ close(); ask.apply() }) { T("Применить без них", 16.sp, C.Text) }
            }
        },
    )
}

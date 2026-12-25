package kg.forester.sg.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** A single number a card can show either in its normal look or as a needle gauge. */
data class CardValue(
    val icon: ImageVector,
    val title: String,
    val value: Float?,
    val min: Float,
    val max: Float,
    val unit: String,
    val format: String,
    /** Info text key for the "i" button. */
    val info: String,
    /** Start of the red zone on the gauge, if the value has a "too high". */
    val redFrom: Float? = null,
    /** The value as a State, for a caller that does not recompose with each reading; then [value] is not used. */
    val live: androidx.compose.runtime.State<Float?>? = null,
    /** All the lines the value warns by; [redFrom] is only the top one, drawn on the dial. */
    val warnRule: WarnRule = WarnRule(above = redFrom),
    /** A line of words with the value («впуск Л 30° П 29°»), as under the plain card's number. */
    val note: String? = null,
)

/** Round scale bounds and a major step giving 5–8 numbered ticks. */
internal fun niceScale(min: Float, max: Float): Triple<Float, Float, Float> {
    val raw = (max - min) / 6f
    val mag = 10f.pow(floor(log10(raw)))
    val step = listOf(1f, 2f, 2.5f, 5f, 10f).map { it * mag }.first { it >= raw }
    return Triple(floor(min / step) * step, ceil(max / step) * step, step)
}

/** [m] as a needle gauge in [style], as large as the card allows, with the card title and "i" on top; no card frame. */
@Composable
fun NeedleCard(m: CardValue, style: DialStyle, modifier: Modifier) {
    val (lo, hi, step) = niceScale(m.min, m.max)
    val div = if (hi >= 1000f) 1000f else 1f // rpm: numbers in thousands like the tachometer
    val value = m.live ?: androidx.compose.runtime.rememberUpdatedState(m.value)
    // the plain card's lines, all three: from the reading itself, as it comes
    val id = m.info.substringAfter('.')
    val gear = if ((style.lens || style.lumen != null) && id == "speed") rememberLensGear() else null
    val warn by remember(m.warnRule, value) { androidx.compose.runtime.derivedStateOf { m.warnRule.hits(value.value) } }
    // a design with built-in indicators lays itself out on the whole card; the other dials are a square
    val whole = style.design != null && style.image == null
    // the wide night instruments keep their own shape in the card
    val aspect = if (style.image == null) style.lumen?.aspect ?: 1f else 1f
    val inside = nameInside() && !whole
    androidx.compose.foundation.layout.Column(
        // a round dial shows the warning as a ring round itself (Dial, warnRing); only a whole-card design keeps the frame
        modifier.then(if (warn && whole) Modifier.border(3.dp, C.Warn, Rounded) else Modifier).padding(4.dp),
    ) {
        if (!inside) CardTitle(m.icon, m.title, m.info, warn = warn)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.padding(2.dp).then(if (whole) Modifier.fillMaxSize() else Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = maxHeight * aspect < maxWidth))) {
                val range = tripRangeState(id, value)
                Dial(value, hi, step, div, m.unit, if (div > 1f) "x1000" else null, m.redFrom, Modifier.fillMaxSize(), style, min = lo,
                    format = m.format, range = { range.value }, name = m.title, warn = m.warnRule, gear = gear, nameOn = inside)
            }
            // the corner a round face leaves free
            if (inside) InfoButton(m.title, m.info, Modifier.align(Alignment.TopEnd))
        }
        // both sides of the AVCS were left out of a dial, and the card looked like one side only (4QGQ9K3N, 2026-12-25)
        m.note?.let { FitText(it, LocalCar.current.secondary, Modifier.fillMaxWidth(), C.Sub, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
    }
}

/** [plain] unless the card was switched to a gauge design ([style] = its id). */
@Composable
fun ValueCard(m: CardValue, style: String, modifier: Modifier, plain: @Composable () -> Unit) {
    if (style.isEmpty()) plain() else NeedleCard(m, dialStyle(style), modifier)
}

package kg.forester.sg.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import kg.forester.sg.data.Repo
import kg.forester.sg.data.TileCfg

/** The size the names of the cards in one row share (see [RowNames]); unset, a name goes by the label size alone. */
private val LocalNameSize = compositionLocalOf { TextUnit.Unspecified }

/** The most a card's name takes: its row's common size, else the label size. */
@Composable
internal fun nameSize(): TextUnit = LocalNameSize.current.let { if (it.isSpecified) it else LocalCar.current.label }

/** The same for a small tile, whose name goes by the secondary size. */
@Composable
internal fun tileNameSize(): TextUnit = minOf(nameSize().value, LocalCar.current.secondary.value).sp

/** What of a card's width its name doesn't get: the paddings, the icon with its gap and the «i». */
private val NameSides = 82.dp

/** A share of its row by [spans] (out of [columns], the empty cells too), less [taken]: the room for each card's name. */
internal fun nameRooms(spans: List<Int>, columns: Int, width: Float, gap: Float, taken: Float): List<Float> {
    val used = spans.sum()
    val all = maxOf(columns, used)
    val parts = spans.size + if (used < all) 1 else 0
    val free = width - gap * (parts - 1)
    return spans.map { free * it / all - taken }
}

/**
 * One size for names [widths] wide at [label] in their [rooms]: what the tightest needs, never under [least] (a name still
 * too long there shrinks further by itself, and does not pull the others down with it).
 */
internal fun rowNameSp(widths: List<Float>, rooms: List<Float>, label: Float, least: Float): Float {
    // FitText wants 3 % to spare before it leaves a size alone
    val by = widths.zip(rooms).minOfOrNull { (w, room) -> if (w <= 0f) 1f else room / (w * 1.035f) } ?: 1f
    return (label * by.coerceIn(0f, 1f)).coerceAtLeast(minOf(least, label))
}

/** The name a card of the board writes in its title row, or null for one that has no such row (a map, a dial, the car). */
private fun rowName(t: TileCfg, names: CardNames): String? = when {
    t.id in Nameless || t.id in GaugePanelCards || t.id.startsWith("outw_") || t.id.startsWith("chart") -> null
    // «Датчик k» goes by the name of what it shows
    t.id.length == 2 && t.id[0] == 's' && t.id[1].isDigit() ->
        Repo.settings.slot(t.id[1] - '0').takeIf { it.isNotEmpty() }?.let { Metrics.of(it, Repo.rrAvailable.value)?.title } ?: names[t.id]?.first
    else -> names[t.id]?.first?.let { kg.forester.sg.data.DistanceUnits.label(it) }
}

private val Nameless = setOf(
    "car3d", "minimap", "tach", "speedo", "defi", "navcluster", "navmap", "player", "gearsel",
    kg.forester.sg.data.HomeLayout.ROAD, kg.forester.sg.data.LPG_CARD, kg.forester.sg.data.TableCfg.CARD,
)

/**
 * The cards of one [row], their names all of one size: the largest that fits the longest of them. Each fitted its own, and
 * four cards side by side had names of four sizes. Measured once for these names and this [width].
 */
@Composable
internal fun RowNames(row: List<TileCfg>, names: CardNames, columns: Int, width: Dp, gap: Dp = 12.dp, content: @Composable () -> Unit) {
    val look = C.palette
    val car = LocalCar.current
    val density = LocalDensity.current
    val pxPerSp = density.density * density.fontScale
    val shown = row.map { t -> rowName(t, names)?.let { look.cased(kg.forester.sg.data.tr(it)) } }
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val sp = remember(shown, row, columns, width, gap, car.label, car.secondary, pxPerSp, look, measurer) {
        val rooms = with(density) { nameRooms(row.map { it.span }, columns, width.toPx(), gap.toPx(), NameSides.toPx()) }
        val label = car.label.value
        val named = shown.zip(rooms).filter { it.first != null && it.second > 0f }
        val widths = named.map { (name, room) ->
            // plainly fitting, which most are: not laid out for nothing
            val rough = name!!.length * look.charEm * label * pxPerSp
            if (rough * 1.035f <= room) rough
            else measurer.measure(name, look.textStyle(TextStyle(fontSize = car.label), name), maxLines = 1, softWrap = false).size.width.toFloat()
        }
        rowNameSp(widths, named.map { it.second }, label, car.secondary.value * 0.85f)
    }
    CompositionLocalProvider(LocalNameSize provides sp.sp, content = content)
}

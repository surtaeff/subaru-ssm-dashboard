package kg.forester.sg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.TriangleAlert
import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.BoardLooks
import kg.forester.sg.data.Repo
import kg.forester.sg.data.TileScale
import kg.forester.sg.data.TileStyle

/**
 * The look of the widget screen being drawn ([BoardLook]): its number cards read it here, so the cards of every other
 * screen (and of a dialog, see CarDialog) stay as they were.
 */
val LocalBoardLook = compositionLocalOf { BoardLook() }

/** How solid the panels are drawn: less than 1 over a screen's own background, so it shows through (see [Panel]). */
val LocalCardAlpha = compositionLocalOf { 1f }

/**
 * [board]'s look for all that is drawn in [content]. [overBackground] false where the screen's background isn't drawn
 * (the narrow window beside a navigator, see MainActivity.NarrowScreen): the cards stay solid there, a see-through dark
 * plate over the bare theme (a light one most of all) would leave its white numbers on grey.
 */
@Composable
fun ProvideLook(board: String, overBackground: Boolean = true, content: @Composable () -> Unit) {
    val looks by BoardLooks.flow().collectAsState()
    val look = looks[board] ?: BoardLook()
    CompositionLocalProvider(LocalBoardLook provides look, LocalCardAlpha provides if (overBackground) look.cardAlpha else 1f, content = content)
}

/**
 * A styled card's plate is dark in every theme, its text light. Over a background in a light theme the picture is washed
 * out towards white (ScreenWallpaper), so a see-through plate turns grey and its names and min/max fall to about 2:1:
 * there the plate keeps at least [LIGHT_PLATE_MIN] (5:1 and more for the palest text over a white picture).
 */
internal const val LIGHT_PLATE_MIN = 0.75f

internal fun plateAlpha(cardAlpha: Float, lightTheme: Boolean): Float = if (lightTheme) maxOf(cardAlpha, LIGHT_PLATE_MIN) else cardAlpha

/** Room round a styled card's frame for its glow: the glow stays inside the card's own cell. */
private val GLOW_PAD = 6.dp

/** A warning flashes 2.5 times a second (the rulings' limit): on 200 ms, off 200 ms, every card in step. */
const val LOOK_FLASH_MS = 200L

/** Colours and measures of a [TileStyle]: dark plates in every theme, like the gauge designs, and text read on them. */
@Immutable
internal class LookSpec(
    val plateTop: Color, val plateBottom: Color,
    val frame: Color, val frameEnd: Color,
    /** The frame's soft light; null = none. */
    val glow: Color?,
    val label: Color, val value: Color, val sub: Color, val icon: Color,
    /** The lit scale from its start to its end. */
    val lit: List<Color>,
    val unlit: Color,
    /** The warning zone of the scale, lit and not. */
    val zone: Color, val zoneUnlit: Color,
    val tick: Color,
    val corner: Dp, val chamfer: Dp = 0.dp, val frameW: Dp = 1.5.dp,
    val glowStrength: Float = 1f,
)

/** The trip's lowest and highest on the dark plates: light enough on every one of them (4.5:1 and more). */
internal val LookMin = Color(0xFF8CCBFF)
internal val LookMax = Color(0xFFFFC266)
private val Amber = Color(0xFFFFC83D)

internal fun specOf(style: TileStyle): LookSpec = when (style) {
    TileStyle.ICE -> LookSpec(
        Color(0xFF0B2131), Color(0xFF04111B), Color(0xFF22D3EE), Color(0xFF7DD3FC), Color(0xFF0EA5E9),
        label = Color(0xFFBDEFFF), value = Color.White, sub = Color(0xFFA9D8EA), icon = Color(0xFF67E8F9),
        lit = listOf(Color(0xFF0284C7), Color(0xFF22D3EE), Color(0xFFB5F5FF)), unlit = Color(0xFF113247),
        zone = Color(0xFFFF4D6D), zoneUnlit = Color(0xFF421B2C), tick = Color(0xFF9EE7FF), corner = 14.dp,
    )
    TileStyle.RED -> LookSpec(
        Color(0xFF200608), Color(0xFF0C0203), Color(0xFFFF2A2A), Color(0xFFFF5A36), Color(0xFFFF1A1A),
        label = Color(0xFFFFC7C7), value = Color.White, sub = Color(0xFFF2B5B5), icon = Color(0xFFFF6B6B),
        lit = listOf(Color(0xFFB91C1C), Color(0xFFFF2A2A), Color(0xFFFF8A4C)), unlit = Color(0xFF3D0D10),
        zone = Amber, zoneUnlit = Color(0xFF4A3A10), tick = Color(0xFFFF9A9A), corner = 12.dp, frameW = 2.dp, glowStrength = 1.4f,
    )
    TileStyle.LED -> LookSpec(
        Color(0xFF0C1C38), Color(0xFF071226), Color(0xFF2E6BD6), Color(0xFF3B82F6), Color(0xFF2563EB),
        label = Color(0xFFA5CCFF), value = Color(0xFFF2F8FF), sub = Color(0xFFADC8EA), icon = Color(0xFF60A5FA),
        lit = listOf(Color(0xFF1D4ED8), Color(0xFF0EA5E9), Color(0xFF67E8F9)), unlit = Color(0xFF14294D),
        zone = Color(0xFFFF4D6D), zoneUnlit = Color(0xFF3A1A2E), tick = Color(0xFF7FB2F0), corner = 6.dp, frameW = 1.dp, glowStrength = 0.5f,
    )
    TileStyle.NIGHT -> LookSpec(
        Color(0xF20B1424), Color(0xF2050A14), Color(0xFF24344F), Color(0xFF16233A), Color(0xFF1D4ED8),
        label = Color(0xFFC3D0E4), value = Color.White, sub = Color(0xFF9FB2CF), icon = Color(0xFF3D9BFF),
        lit = listOf(Color(0xFF1E6BFF), Color(0xFF2FA8FF)), unlit = Color(0xFF14233F),
        zone = Color(0xFFFF4D6D), zoneUnlit = Color(0xFF3A1A2E), tick = Color(0xFF7FB2F0), corner = 14.dp, frameW = 1.dp, glowStrength = 0.35f,
    )
    TileStyle.COCKPIT -> LookSpec(
        Color(0xFF0D1C34), Color(0xFF060F1E), Color(0xFF2F80FF), Color(0xFF22D3EE), Color(0xFF1E5BFF),
        label = Color(0xFFA5CCFF), value = Color.White, sub = Color(0xFFADC8EA), icon = Color(0xFF60A5FA),
        lit = listOf(Color(0xFF2563EB), Color(0xFF22D3EE), Color(0xFFFACC15), Color(0xFFEF4444)), unlit = Color(0xFF16263F),
        zone = Color(0xFFEF4444), zoneUnlit = Color(0xFF3A1A24), tick = Color(0xFF7FB2F0), corner = 4.dp, chamfer = 16.dp,
    )
    // «Неон», and what a newer version's style falls back to
    else -> LookSpec(
        Color(0xFF1E0B22), Color(0xFF0E0512), Color(0xFFFF3DB0), Color(0xFFFF7AD0), Color(0xFFFF2DA0),
        label = Color(0xFFFFC9EA), value = Color.White, sub = Color(0xFFEAB8D7), icon = Color(0xFFFF7AD0),
        lit = listOf(Color(0xFFE0127A), Color(0xFFFF4FB0), Color(0xFFFFA8DC)), unlit = Color(0xFF3D1636),
        zone = Color(0xFFFF4040), zoneUnlit = Color(0xFF4C1420), tick = Color(0xFFFFB3DF), corner = 14.dp,
    )
}

/** A colour [t] of the way along [stops]. */
private fun along(stops: List<Color>, t: Float): Color {
    if (stops.size == 1) return stops[0]
    val x = t.coerceIn(0f, 1f) * (stops.size - 1)
    val i = x.toInt().coerceAtMost(stops.size - 2)
    return lerp(stops[i], stops[i + 1], x - i)
}

/** The plate's outline: rounded, or with two corners cut («Кокпит»). */
private fun lookPath(r: Rect, corner: Float, chamfer: Float): Path = Path().apply {
    if (chamfer > 0f) {
        val c = minOf(chamfer, r.height / 3f, r.width / 4f)
        moveTo(r.left + c, r.top); lineTo(r.right, r.top); lineTo(r.right, r.bottom - c)
        lineTo(r.right - c, r.bottom); lineTo(r.left, r.bottom); lineTo(r.left, r.top + c); close()
    } else addRoundRect(RoundRect(r, CornerRadius(corner)))
}

/**
 * The plate and its frame, all made once per size: a glow is three wide faint outlines under the crisp one (no blur), none
 * on a weak unit. Over the line the frame goes thick in the warning colour and flashes with [flash]; both are read only
 * while drawing, so a flash redraws the frame and recomposes nothing.
 */
private fun Modifier.lookFrame(
    spec: LookSpec, flat: Boolean, alpha: Float, warn: State<Boolean>, flash: State<Boolean>, warnColor: Color,
): Modifier = drawWithCache {
    val inset = (if (flat) 1.dp else GLOW_PAD).toPx()
    val r = Rect(inset, inset, size.width - inset, size.height - inset)
    val path = lookPath(r, spec.corner.toPx(), spec.chamfer.toPx())
    val plate = Brush.verticalGradient(listOf(spec.plateTop, spec.plateBottom), r.top, r.bottom)
    val frame = Brush.linearGradient(listOf(spec.frame, spec.frameEnd), r.topLeft, r.bottomRight)
    val fw = spec.frameW.toPx()
    val crisp = Stroke(fw)
    // thicker over the line: a sign that isn't only a colour
    val thick = Stroke(maxOf(fw * 2f, 3.dp.toPx()))
    val k = spec.glowStrength
    val glows = if (flat || spec.glow == null) emptyList()
    else listOf(Stroke(fw * 6f) to 0.06f * k, Stroke(fw * 3.5f) to 0.12f * k, Stroke(fw * 2f) to 0.24f * k)
    onDrawBehind {
        drawPath(path, plate, alpha = alpha)
        val over = warn.value
        val on = over && flash.value
        if (!over) {
            spec.glow?.let { g -> for ((s, a) in glows) drawPath(path, g, alpha = a.coerceAtMost(1f), style = s) }
            drawPath(path, frame, style = crisp)
        } else {
            if (on) for ((s, a) in glows) drawPath(path, warnColor, alpha = a.coerceAtMost(1f), style = s)
            drawPath(path, if (on) warnColor else warnColor.copy(alpha = 0.4f), style = thick)
        }
    }
}

/** On and off every [LOOK_FLASH_MS] while [on]; on when not. All cards flash in step, from the clock. */
@Composable
private fun rememberFlash(on: Boolean): State<Boolean> {
    val s = remember { mutableStateOf(true) }
    LaunchedEffect(on) {
        s.value = true
        while (on) {
            val now = System.currentTimeMillis()
            kotlinx.coroutines.delay(LOOK_FLASH_MS - now % LOOK_FLASH_MS)
            s.value = (System.currentTimeMillis() / LOOK_FLASH_MS) % 2L == 0L
        }
    }
    return s
}

private val NoBadge: State<Boolean> = mutableStateOf(false)

/**
 * «ПРОГРЕВ» on the coolant card while the engine is cold (the guard's own call, see WarmLatch), on the oil card as long
 * as the oil is under [kg.forester.sg.service.Warmup.OIL_REAL_WARM_C] too: the oil warms up after the coolant. Only
 * while the engine runs: the guard's state outlives a lost link (GuardState.afterLinkLoss keeps «cold»), and a card
 * with «—» for its number says nothing about a warm-up.
 */
@Composable
private fun warmBadge(key: String): State<Boolean> {
    if (key != "coolant" && key != "oil") return NoBadge
    val guard = guardState()
    val live = liveState()
    return remember(key) {
        derivedStateOf { warmBadgeOn(key, (live.value.rpm ?: 0) >= 400, guard.value.cold, guard.value.oilC) }
    }
}

/** The «ПРОГРЕВ» call for the card [key]: [cold] is the guard's, [oilC] its oil, read or estimated. */
internal fun warmBadgeOn(key: String, running: Boolean, cold: Boolean, oilC: Float?): Boolean = running && when (key) {
    "coolant" -> cold
    "oil" -> cold || oilC?.let { it < kg.forester.sg.service.Warmup.OIL_REAL_WARM_C } == true
    else -> false
}

/**
 * The trip's average of a card value (EngineGuard keeps it with the min and max), in the unit shown; null if off or none
 * yet. Kept in metric and in AFR like the min and max ([tripRangeState]): the mixture as λ when «Смесь: λ» is chosen.
 */
@Composable
fun tripAvgState(key: String): State<Float?> {
    val on = Repo.settings.feature("minmax")
    val all = Repo.tripAvg.collectAsState()
    return remember(key, on) {
        derivedStateOf {
            if (!on) null else all.value[key]?.let { a ->
                kg.forester.sg.data.DistanceUnits.kindOfMetric(key)?.let { kg.forester.sg.data.DistanceUnits.shown(it, a) }
                    ?: if (key == "afr" || key == "afrExt") kg.forester.sg.data.Mixture.shown(a) else if (key == "iamV") kg.forester.sg.data.IamScale.shown(a) else a
            }
        }
    }
}

/**
 * A card with one number in the screen's [BoardLook] style: the name, the number as big as fits, the scale and the
 * trip's lowest, average and highest under it, as much of it as the card has room for. [statKey] is the value's id for
 * the trip figures and the «ПРОГРЕВ» badge.
 */
@Composable
fun LookCard(
    look: BoardLook, statKey: String, icon: ImageVector, title: String, value: State<Float?>,
    min: Float, max: Float, unit: String, format: String, modifier: Modifier,
    info: String = title, rule: WarnRule = WarnRule(), sub: String? = null, empty: String = "—",
) {
    val style = look.tile
    val spec = remember(style) { specOf(style) }
    val flat = C.flat
    val warn = remember(value, rule) { derivedStateOf { rule.hits(value.value) } }
    val flash = rememberFlash(warn.value)
    val warnColor = C.Warn
    // the widest number of the scale sets the size, so «99 → 100» doesn't make it jump
    val widest = remember(format, min, max) { listOf(format.format(min), format.format(max)).maxBy { it.length } }
    // read by LookNumber alone: a new number recomposes the number, not the card
    val text = rememberDigits { value.value?.let { shown(format, it) } ?: empty }
    val noUnit by remember(value, empty) { derivedStateOf { value.value == null && empty != "—" } }
    val frac = remember(value, min, max) { derivedStateOf { value.value?.let { ((it - min) / (max - min)).coerceIn(0f, 1f) } } }
    val reading = remember(frac) { derivedStateOf { frac.value ?: 0f } }
    val smooth = rememberSmooth(reading, 1f) { frac.value != null }
    val known = remember(frac) { derivedStateOf { frac.value != null } }
    // the trip's figures only for a value the guard keeps them for (EngineGuard.rangeSample), with the feature on: a row of
    // dashes that never fills would read as a fault
    val tracked = statKey in kg.forester.sg.service.EngineGuard.RANGE_KEYS && Repo.settings.feature("minmax")
    val badge by warmBadge(statKey)
    val car = LocalCar.current
    val density = LocalDensity.current
    // one frame modifier while these stay: a new one (a card recomposed for its sub line, a «Динамика» card for every
    // reading) would throw the frame's cache away and make its path and brushes again
    val alpha = plateAlpha(LocalCardAlpha.current, C.palette.bg.luminance() > 0.5f)
    val frame = remember(spec, flat, alpha, warn, flash, warnColor) {
        Modifier.lookFrame(spec, flat, alpha, warn, flash, warnColor)
    }
    BoxWithConstraints(modifier.fillMaxHeight().then(frame)) {
        val inset = if (flat) 1.dp else GLOW_PAD
        val inner = maxHeight - inset * 2
        val tight = inner < 96.dp
        val pad = if (tight) 6.dp else 10.dp
        val room = inner - pad * 2
        val titleH = minOf(car.label.lineDp(), maxOf(16.dp, room * 0.26f))
        val statSp = minOf(car.secondary.value, with(density) { (room * 0.16f).toSp().value }).coerceAtLeast(9f)
        val statH = with(density) { (statSp * 1.25f).sp.toDp() }
        val tickSp = (statSp * 0.82f).coerceAtLeast(9f)
        val tickH = with(density) { (tickSp * 1.2f).sp.toDp() } + 8.dp
        val valueMin = 30.dp
        val barH = when (style) { TileStyle.RED -> 4.dp; TileStyle.COCKPIT -> 9.dp; else -> 10.dp }
        val wantStats = look.stats && tracked
        val vert = style == TileStyle.LED
        val showBar = vert || room >= titleH + valueMin + barH + 6.dp
        val showStats = wantStats && room >= titleH + valueMin + (if (vert) 0.dp else barH + 6.dp) + statH
        // the scale's numbers only where the value keeps a size read from the seat; a dense grid keeps the bigger number
        val showTicks = (style == TileStyle.NEON || style == TileStyle.ICE) && showBar &&
            room >= titleH + 48.dp + barH + 6.dp + tickH + (if (showStats) statH else 0.dp)
        val showSub = sub != null && room >= titleH + valueMin + statH + (if (showBar && !vert) barH + 6.dp else 0.dp) + (if (showStats) statH else 0.dp)
        val tall = ((room - titleH - valueMin - 90.dp) / 80.dp).coerceIn(0f, 1f)
        val valueColor = if (warn.value) warnColor else spec.value
        val unitShown = if (noUnit) "" else unit
        val valueAlign = when (style) {
            TileStyle.LED -> Alignment.CenterStart
            TileStyle.COCKPIT -> Alignment.CenterEnd
            else -> Alignment.Center
        }
        val wide = maxWidth > maxHeight * 3.2f

        @Composable
        fun Title() = LookTitle(spec, icon, title, info, titleH, warn.value, badge, warnColor)

        // a local composable isn't a scope of its own: the figures and the number are read in LookStats / LookNumber, so
        // a new min or max (every reading while a value climbs), the average and the digits recompose only them
        @Composable
        fun Stats(modifier: Modifier) = LookStats(statKey, value, format, statSp, statH, spec, modifier)

        @Composable
        fun Bar(modifier: Modifier) = when (style) {
            TileStyle.NEON, TileStyle.ICE -> SegmentScale(spec, flat, smooth, known, min, max, rule, showTicks, tickSp, barH, modifier)
            TileStyle.COCKPIT -> SlantBar(spec, smooth, known, min, max, barH, modifier)
            else -> GlowLine(spec, flat, smooth, known, min, max, barH, modifier)
        }

        if (style == TileStyle.NIGHT) {
            NightBody(statKey, value, min, max, format, rule, spec, flat, wantStats, room - titleH, statSp, warn.value, warnColor,
                Modifier.fillMaxSize().padding(inset).padding(pad), title = { Title() },
                sub = if (sub != null && room >= titleH + valueMin + statH + 24.dp) ({ FitText(sub, car.secondary, Modifier.fillMaxWidth(), spec.sub) }) else null) { m ->
                LookNumber(text, unitShown, car.value.value + 10f * tall, m, valueColor, widest, Alignment.CenterStart, everyMs = 0L, unitColor = spec.sub)
            }
            return@BoxWithConstraints
        }
        Box(Modifier.fillMaxSize().padding(inset).padding(pad)) {
            when {
                vert -> Row(Modifier.fillMaxSize()) {
                    LevelBar(spec, flat, smooth, known, min, max, rule, Modifier.width(7.dp).fillMaxHeight())
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Title()
                        LookNumber(text, unitShown, car.value.value + 8f * tall, Modifier.weight(1f).fillMaxWidth(), valueColor, widest,
                            valueAlign, everyMs = 0L, unitColor = spec.sub)
                        if (showSub) FitText(sub!!, car.secondary, Modifier.fillMaxWidth(), spec.sub)
                        if (showStats) Stats(Modifier.fillMaxWidth())
                    }
                }
                wide -> Column(Modifier.fillMaxSize()) {
                    // a wide low card: the number takes the height under the name, the figures and the scale go beside it
                    Title()
                    Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        LookNumber(text, unitShown, 60f, Modifier.weight(1.2f).fillMaxHeight(), valueColor, widest, valueAlign,
                            everyMs = 0L, unitColor = spec.sub)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                            if (wantStats) Stats(Modifier.fillMaxWidth())
                            Spacer(Modifier.height(4.dp))
                            Bar(Modifier.fillMaxWidth())
                        }
                    }
                }
                else -> Column(Modifier.fillMaxSize()) {
                    Title()
                    LookNumber(text, unitShown, car.value.value + 10f * tall, Modifier.weight(1f).fillMaxWidth(), valueColor, widest,
                        valueAlign, everyMs = 0L, unitColor = spec.sub)
                    if (showSub) FitText(sub!!, car.secondary, Modifier.fillMaxWidth(), spec.sub,
                        textAlign = if (valueAlign == Alignment.Center) TextAlign.Center else null)
                    if (showBar) { Spacer(Modifier.height(6.dp)); Bar(Modifier.fillMaxWidth()) }
                    if (showStats) { Spacer(Modifier.height(4.dp)); Stats(Modifier.fillMaxWidth()) }
                }
            }
        }
    }
}

/** [v] in [format], without the «-» of a value that rounds to zero (an average of −0.04 reads «0.0», not «-0.0»). */
internal fun shown(format: String, v: Float): String {
    val t = format.format(v)
    return if (t.startsWith("-") && t.none { it in '1'..'9' }) t.substring(1) else t
}

/** A styled card's number: [text] is read here, so a new number recomposes this and not the card round it. */
@Composable
private fun LookNumber(
    text: State<String>, unit: String, maxSp: Float, modifier: Modifier, color: Color, widest: String, align: Alignment,
    everyMs: Long, unitColor: Color,
) = FitValue(text.value, unit, maxSp, modifier, color, widest, align, everyMs = everyMs, unitColor = unitColor)

/**
 * The trip's lowest, average and highest of [key] under a styled card's number, as text: the row recomposes only when
 * what it shows changes (not with every reading that moves the average by a hair), and nothing round it does.
 */
@Composable
private fun LookStats(key: String, value: State<Float?>, format: String, sp: Float, height: Dp, spec: LookSpec, modifier: Modifier) {
    val range = tripRangeState(key, value)
    val avg = tripAvgState(key)
    val lo by remember(range, format) { derivedStateOf { "↓" + (range.value?.let { shown(format, it.first) } ?: "—") } }
    val mid by remember(avg, format) { derivedStateOf { "Ø" + (avg.value?.let { shown(format, it) } ?: "—") } }
    val hi by remember(range, format) { derivedStateOf { "↑" + (range.value?.let { shown(format, it.second) } ?: "—") } }
    Row(modifier.height(height), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FitText(lo, sp.sp, Modifier.weight(1f), LookMin, FontWeight.SemiBold)
        FitText(mid, sp.sp, Modifier.weight(1f), spec.sub, FontWeight.SemiBold, textAlign = TextAlign.Center)
        FitText(hi, sp.sp, Modifier.weight(1f), LookMax, FontWeight.SemiBold, textAlign = TextAlign.End)
    }
}

/** The card's name row: the icon, the name, «ПРОГРЕВ» while cold, a triangle over the line, the «i». */
@Composable
private fun LookTitle(
    spec: LookSpec, icon: ImageVector, title: String, info: String, height: Dp, warn: Boolean, badge: Boolean, warnColor: Color,
) {
    Row(Modifier.fillMaxWidth().height(height), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = spec.icon, modifier = Modifier.size(minOf(height * 0.8f, 22.dp)))
        Spacer(Modifier.width(6.dp))
        FitText(title, nameSize(), Modifier.weight(1f), spec.label)
        if (badge) { Spacer(Modifier.width(4.dp)); WarmPill(height) }
        if (warn) Icon(Lucide.TriangleAlert, "Выше нормы", tint = warnColor, modifier = Modifier.size(minOf(height * 0.8f, 22.dp)))
        InfoButton(title, info, tint = spec.sub.copy(alpha = 0.8f))
    }
}

/** «ПРОГРЕВ» with a warning sign: amber on its own dark pill, read on any plate. */
@Composable
private fun WarmPill(height: Dp) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(50)
    val h = minOf(height, 26.dp)
    val sp = with(LocalDensity.current) { (h * 0.5f).toSp() }
    Row(
        Modifier.height(h).clip(shape).background(Color(0xCC1A1405)).border(1.dp, Amber, shape).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lucide.TriangleAlert, null, tint = Amber, modifier = Modifier.size(h * 0.62f))
        Spacer(Modifier.width(3.dp))
        T("ПРОГРЕВ", sp, Amber, FontWeight.Bold, maxLines = 1)
    }
}

/**
 * The scale of «Неон» and «Лёд»: segments lit up to the value, the warning zone in its own colour, ticks on the edges
 * between segments with their numbers under them where they fit. The segments, the ticks and the numbers are worked out
 * once for the width; a frame of the value only picks the colours of the segments.
 */
@Composable
private fun SegmentScale(
    spec: LookSpec, flat: Boolean, smooth: Smooth, known: State<Boolean>, min: Float, max: Float, rule: WarnRule,
    ticks: Boolean, tickSp: Float, barH: Dp, modifier: Modifier,
) {
    val density = LocalDensity.current
    val labelPx = with(density) { tickSp.sp.toPx() }
    val tickRoom = if (ticks) with(density) { (labelPx * 1.2f).toDp() } + 8.dp else 0.dp
    Box(
        // a layer of its own: the value's frames redraw the scale, not the card's frame and text
        modifier.height(barH + tickRoom).graphicsLayer().drawWithCache {
            val w = size.width
            val segH = barH.toPx()
            val gap = 2.dp.toPx()
            val list = if (ticks) TileScale.ticks(min, max, (w / 64.dp.toPx()).toInt().coerceIn(2, 6)) else emptyList()
            val n = TileScale.alignedSegments(w, 7.dp.toPx(), list.filter { it.major }.map { it.frac })
            val segW = (w - gap * (n - 1)) / n
            // lit, a segment takes the zone's colour only past an upper line: a low zone (a battery under 12 V) is crossed
            // by every normal value and would read as an alarm all the time; unlit, both zones show in their dark colour
            val litCols = Array(n) { i ->
                if (TileScale.inZone(i, n, min, max, rule.above, null, rule.abs)) spec.zone else along(spec.lit, (i + 0.5f) / n)
            }
            val offCols = Array(n) { i ->
                if (TileScale.inZone(i, n, min, max, rule.above, rule.below, rule.abs)) spec.zoneUnlit else spec.unlit
            }
            val step = TileScale.step(min, max, (w / 64.dp.toPx()).toInt().coerceIn(2, 6))
            // a tick stands on the edge between two segments, the nearest to its value
            fun edge(k: Int) = when (k) { 0 -> 0f; n -> w; else -> k * (segW + gap) - gap / 2f }
            val tickX = list.map { edge(Math.round(it.frac * n)) }
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = spec.sub.toArgb(); textSize = labelPx; typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            val majors = list.indices.filter { list[it].major }
            val texts = majors.map { TileScale.label(list[it].value, step) }
            val widths = texts.map { paint.measureText(it) }
            val lefts = TileScale.fitLabels(majors.map { tickX[it] }, widths, w, 6.dp.toPx())
            val tickW = 1.dp.toPx()
            val majorH = 5.dp.toPx()
            val minorH = 2.5.dp.toPx()
            val tickTop = segH + 2.dp.toPx()
            val textBase = tickTop + majorH + 2.dp.toPx() + labelPx * 0.95f
            val glow = spec.lit.last().copy(alpha = 0.2f)
            val pad = 2.dp.toPx()
            val from = TileScale.lit(TileScale.origin(min, max), n)
            onDrawBehind {
                smooth.quantum = 0.25f / n
                val lit = if (known.value) TileScale.lit(smooth.value.floatValue, n) else from
                if (!flat && lit != from) {
                    val a = minOf(lit, from) * (segW + gap)
                    val b = maxOf(lit, from) * (segW + gap) - gap
                    drawRoundRect(glow, Offset(a - pad, -pad), Size(b - a + pad * 2, segH + pad * 2), CornerRadius(pad * 2))
                }
                var x = 0f
                for (i in 0 until n) {
                    drawRect(if (TileScale.isLit(i, lit, from)) litCols[i] else offCols[i], Offset(x, 0f), Size(segW, segH))
                    x += segW + gap
                }
                if (ticks) {
                    for (i in list.indices) {
                        val tx = tickX[i].coerceIn(tickW / 2f, w - tickW / 2f)
                        drawLine(spec.tick, Offset(tx, tickTop), Offset(tx, tickTop + if (list[i].major) majorH else minorH), tickW)
                    }
                    val canvas = drawContext.canvas.nativeCanvas
                    for (j in texts.indices) lefts[j]?.let { canvas.drawText(texts[j], it, textBase, paint) }
                }
            }
        },
    )
}

/** «Кокпит»'s bar: a slanted strip, blue to yellow to red along the scale, lit up to the value, with a white mark on it. */
@Composable
private fun SlantBar(spec: LookSpec, smooth: Smooth, known: State<Boolean>, min: Float, max: Float, barH: Dp, modifier: Modifier) {
    val origin = TileScale.origin(min, max)
    Box(
        modifier.height(barH + 4.dp).graphicsLayer().drawWithCache {
            val h = barH.toPx()
            val top = 2.dp.toPx()
            val lean = h * 0.8f
            val path = Path().apply {
                moveTo(lean, top); lineTo(size.width, top); lineTo(size.width - lean, top + h); lineTo(0f, top + h); close()
            }
            val brush = Brush.horizontalGradient(spec.lit, 0f, size.width)
            val markW = 2.dp.toPx()
            onDrawBehind {
                smooth.quantum = 0.5f / size.width.coerceAtLeast(1f)
                drawPath(path, brush, alpha = 0.22f)
                if (known.value) {
                    val x = smooth.value.floatValue.coerceIn(0f, 1f) * size.width
                    val o = origin * size.width
                    clipRect(minOf(o, x), 0f, maxOf(o, x), size.height) { drawPath(path, brush) }
                    drawLine(Color.White, Offset(x.coerceIn(markW, size.width - markW), 0f), Offset(x.coerceIn(markW, size.width - markW) - lean * 0.4f, size.height), markW)
                }
            }
        },
    )
}

/** «Красный неон»'s thin glowing line under the number. */
@Composable
private fun GlowLine(
    spec: LookSpec, flat: Boolean, smooth: Smooth, known: State<Boolean>, min: Float, max: Float, barH: Dp, modifier: Modifier,
) {
    val origin = TileScale.origin(min, max)
    Box(
        modifier.height(barH + 6.dp).graphicsLayer().drawWithCache {
            val h = barH.toPx()
            val top = (size.height - h) / 2f
            val r = CornerRadius(h / 2f)
            val brush = Brush.horizontalGradient(spec.lit, 0f, size.width)
            val halo = 3.dp.toPx()
            onDrawBehind {
                smooth.quantum = 0.5f / size.width.coerceAtLeast(1f)
                drawRoundRect(spec.unlit, Offset(0f, top), Size(size.width, h), r)
                if (known.value) {
                    // from zero where the scale has it, at least a dot's length so a value on the origin still shows
                    val o = origin * size.width
                    val v = smooth.value.floatValue.coerceIn(0f, 1f) * size.width
                    val a = minOf(o, v).coerceAtMost(size.width - h)
                    val b = maxOf(maxOf(o, v), a + h)
                    if (!flat) drawRoundRect(spec.glow ?: spec.frame, Offset(a - halo / 2f, top - halo), Size(b - a + halo, h + halo * 2), CornerRadius(h), alpha = 0.22f)
                    drawRoundRect(brush, Offset(a, top), Size(b - a, h), r)
                }
            }
        },
    )
}

/** «Синий LED»'s level: a column of short bars on the card's left, lit from the bottom, the warning zone in its colour. */
@Composable
private fun LevelBar(
    spec: LookSpec, flat: Boolean, smooth: Smooth, known: State<Boolean>, min: Float, max: Float, rule: WarnRule, modifier: Modifier,
) {
    Box(
        modifier.graphicsLayer().drawWithCache {
            val gap = 2.dp.toPx()
            val n = TileScale.segments(size.height, 6.dp.toPx(), 6, 40)
            val segH = (size.height - gap * (n - 1)) / n
            val on = Array(n) { i ->
                if (TileScale.inZone(i, n, min, max, rule.above, null, rule.abs)) spec.zone else along(spec.lit, (i + 0.5f) / n)
            }
            val off = Array(n) { i ->
                if (TileScale.inZone(i, n, min, max, rule.above, rule.below, rule.abs)) spec.zoneUnlit else spec.unlit
            }
            val r = CornerRadius(1.5.dp.toPx())
            val glow = spec.lit.last().copy(alpha = 0.18f)
            val halo = 2.dp.toPx()
            val from = TileScale.lit(TileScale.origin(min, max), n)
            onDrawBehind {
                smooth.quantum = 0.25f / n
                val lit = if (known.value) TileScale.lit(smooth.value.floatValue, n) else from
                if (!flat && lit != from) {
                    val lo = size.height - minOf(lit, from) * (segH + gap)
                    val hi = size.height - maxOf(lit, from) * (segH + gap) + gap
                    drawRoundRect(glow, Offset(-halo, hi - halo), Size(size.width + halo * 2, lo - hi + halo * 2), CornerRadius(halo * 2))
                }
                for (i in 0 until n) {
                    // segment 0 at the bottom
                    val y = size.height - (i + 1) * segH - i * gap
                    drawRoundRect(if (TileScale.isLit(i, lit, from)) on[i] else off[i], Offset(0f, y), Size(size.width, segH), r)
                }
            }
        },
    )
}

/** A short preview of a style for the chooser: its plate, frame and a lit scale, no numbers to read. */
@Composable
internal fun LookSwatch(style: TileStyle, modifier: Modifier) {
    val spec = remember(style) { specOf(style) }
    val flat = C.flat
    Box(
        modifier.drawWithCache {
            val inset = 4.dp.toPx()
            val r = Rect(inset, inset, size.width - inset, size.height - inset)
            val classic = style == TileStyle.CLASSIC
            val path = lookPath(r, if (classic) 10.dp.toPx() else spec.corner.toPx(), if (classic) 0f else spec.chamfer.toPx())
            val plate = if (classic) null else Brush.verticalGradient(listOf(spec.plateTop, spec.plateBottom), r.top, r.bottom)
            val frame = Brush.linearGradient(listOf(spec.frame, spec.frameEnd), r.topLeft, r.bottomRight)
            val n = 12
            val bx = r.left + r.width * 0.12f
            val bw = r.width * 0.76f
            val by = r.top + r.height * 0.68f
            val bh = r.height * 0.1f
            val gap = 2.dp.toPx()
            val segW = (bw - gap * (n - 1)) / n
            onDrawBehind {
                if (plate != null) {
                    drawPath(path, plate)
                    if (!flat && spec.glow != null) {
                        drawPath(path, spec.glow, alpha = 0.1f, style = Stroke(spec.frameW.toPx() * 5f))
                        drawPath(path, spec.glow, alpha = 0.22f, style = Stroke(spec.frameW.toPx() * 2.5f))
                    }
                    drawPath(path, frame, style = Stroke(spec.frameW.toPx()))
                } else {
                    drawPath(path, C.Card)
                    drawPath(path, C.Border, style = Stroke(1.dp.toPx()))
                }
                // a big number's place
                val numCol = if (classic) C.Text else spec.value
                drawRoundRect(numCol, Offset(r.left + r.width * 0.3f, r.top + r.height * 0.3f), Size(r.width * 0.4f, r.height * 0.22f), CornerRadius(3.dp.toPx()))
                when (style) {
                    TileStyle.LED -> for (i in 0 until 6) {
                        val y = r.bottom - r.height * 0.14f - (i + 1) * r.height * 0.11f
                        drawRect(if (i < 4) along(spec.lit, i / 5f) else spec.unlit, Offset(r.left + r.width * 0.07f, y), Size(r.width * 0.05f, r.height * 0.08f))
                    }
                    TileStyle.NIGHT -> {
                        val line = Path().apply {
                            moveTo(bx, by + bh)
                            listOf(0.9f, 1f, 0.55f, 0.7f, 0.1f, 0.3f, -0.3f).forEachIndexed { i, k -> lineTo(bx + bw * (i + 1) / 7f, by + bh * k) }
                        }
                        drawPath(line, spec.lit.last(), style = Stroke(2.dp.toPx()))
                    }
                    TileStyle.COCKPIT -> drawRect(Brush.horizontalGradient(spec.lit, bx, bx + bw), Offset(bx, by), Size(bw, bh))
                    TileStyle.RED -> drawRoundRect(Brush.horizontalGradient(spec.lit, bx, bx + bw * 0.7f), Offset(bx, by + bh * 0.3f), Size(bw * 0.7f, bh * 0.4f), CornerRadius(bh))
                    TileStyle.CLASSIC -> {
                        drawRoundRect(C.Border, Offset(bx, by), Size(bw, bh * 0.7f), CornerRadius(bh))
                        drawRoundRect(C.Accent, Offset(bx, by), Size(bw * 0.6f, bh * 0.7f), CornerRadius(bh))
                    }
                    else -> for (i in 0 until n) drawRect(if (i < 8) along(spec.lit, i / (n - 1f)) else spec.unlit, Offset(bx + i * (segW + gap), by), Size(segW, bh))
                }
            }
        },
    )
}

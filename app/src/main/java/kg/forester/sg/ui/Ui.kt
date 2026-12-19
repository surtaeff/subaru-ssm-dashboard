package kg.forester.sg.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The scales of the «Приборная панель» look (specs/design-v2.md, A2): the chrome stays calm, the boards may be loud.
 * Colours stay roles of [Palette] read through [C]; these are the steps everything is cut from, so that a dialog, a card and
 * a chip don't each pick their own corner, gap or speed. The type roles come from [CarTokens], which sizes text by real
 * millimetres: the numbers below are the sizes at 10.1" 1280×720, where 1 dp is about 0.19 mm.
 */
object Ui {
    // ---- corners: three steps, nested ones never rounder than what holds them
    /** Chips, inputs, small buttons. */
    val rS: Dp = 8.dp
    /** Cards, previews, buttons. */
    val rM: Dp = 14.dp
    /** Sheets, pages, dialogs. */
    val rL: Dp = 22.dp

    // ---- spacing: a 4 dp base on an 8 dp rhythm
    val s1: Dp = 4.dp
    val s2: Dp = 8.dp
    val s3: Dp = 12.dp
    val s4: Dp = 16.dp
    val s6: Dp = 24.dp
    val s8: Dp = 32.dp

    /** A dialog's or a sheet's inner margin. */
    val sheetPad: Dp = 24.dp

    /** A settings row read parked: a title and up to two lines of hint. */
    val rowMin: Dp = 72.dp

    /** The top bar of a full-screen tool (Конструктор темы, Пресеты). */
    val pageBar: Dp = 84.dp

    // ---- hairlines: the elevation is the surface's tone, a line only parts two of the same
    /** On a card. */
    const val HAIR_ON_CARD = 0.07f
    /** On a sheet and above. */
    const val HAIR_ON_SHEET = 0.12f

    fun hair(onSheet: Boolean = false): Color = C.Hair.copy(alpha = if (onSheet) HAIR_ON_SHEET else HAIR_ON_CARD)

    // ---- type, from the car's tokens
    /** Dialog and page titles: about 28 sp. */
    fun title(car: CarTokens): TextUnit = (car.label.value * 1.17f).sp
    /** List rows, descriptions: about 20 sp. */
    fun body(car: CarTokens): TextUnit = (car.secondary.value * 1.11f).sp

    // ---- the side menu of the calm themes
    /** How much of the next item shows under the end of a menu that scrolls: its icon, not its name. */
    const val RAIL_PEEK = 0.45f

    /**
     * The height of a calm menu's items, [count] of them [natural] tall, [gap] apart, with [extra] more below them, in a
     * list [room] tall. Their own height when everything fits. When the list scrolls, a little taller (never shorter: the
     * tap token stays), so that the last item seen is cut across its icon (the top [RAIL_PEEK] of it showing under the
     * fade) and never across its name: a half-shown icon reads as «more below», a name cut in two reads as broken.
     */
    fun railPeekHeight(room: Dp, count: Int, natural: Dp, gap: Dp, extra: Dp = 0.dp): Dp {
        val slot = natural + gap
        if (room <= 0.dp || count <= 0 || slot * count + extra <= room) return natural
        val whole = maxOf(1, kotlin.math.floor(room / slot - RAIL_PEEK).toInt())
        return maxOf(natural, room / (whole + RAIL_PEEK) - gap)
    }

    // ---- motion: sparingly, never decorative on what is read while driving
    const val STATE_MS = 160
    const val ENTER_MS = 220
    const val EXIT_MS = 160

    /** Material's standard and emphasized curves. */
    val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val decelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val accelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** A selection or a toggle; at once on a weak unit ([C.flat]). */
    fun <T> state(): FiniteAnimationSpec<T> = if (C.flat) snap() else tween(STATE_MS, easing = standard)
    fun <T> enter(): FiniteAnimationSpec<T> = if (C.flat) snap() else tween(ENTER_MS, easing = decelerate)
    fun <T> exit(): FiniteAnimationSpec<T> = if (C.flat) snap() else tween(EXIT_MS, easing = accelerate)
}

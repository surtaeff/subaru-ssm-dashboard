package kg.forester.sg.ui

import androidx.compose.ui.graphics.Color

/**
 * The cells of the log's table, from green through yellow to red ([kg.forester.sg.data.LogGrid.heat]). They are the table's
 * own and not the theme's: what is red must be red on any of them. The soft ones let the theme through, which on a light one
 * left them pale (ecutunr, 2026-12-28: «на светлой теме цвета не яркие», used to EcuEdit); the bright ones cover it, their
 * numbers are dark on every theme.
 */
internal object HeatColours {
    private const val STEPS = 32
    private fun scale(saturation: Float, value: Float, alpha: Float) =
        Array(STEPS + 1) { i -> Color.hsv(120f * (1f - i / STEPS.toFloat()), saturation, value, alpha) }

    private val SOFT = scale(0.85f, 0.85f, 0.4f)
    private val BRIGHT = scale(0.72f, 0.96f, 1f)

    /** The numbers on the bright cells. */
    val BRIGHT_TEXT = Color(0xFF101418)

    /** [heat] from 0 (green) to 1 (red). */
    fun cell(heat: Float, bright: Boolean): Color = (if (bright) BRIGHT else SOFT)[(heat * STEPS).toInt().coerceIn(0, STEPS)]

    /** What the driver [picked] in the table's menu; not picked yet (null): bright on a light theme. */
    fun bright(picked: Boolean?, darkTheme: Boolean): Boolean = picked ?: !darkTheme
}

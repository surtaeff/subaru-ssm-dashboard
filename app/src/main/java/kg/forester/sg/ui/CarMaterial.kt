package kg.forester.sg.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb

/** [c] as it looks over [ground]: Material wants its surfaces solid, some themes' cards are see-through. */
private fun solid(c: Color, ground: Color): Color = if (c.alpha >= 1f) c else c.compositeOver(ground)

/** White on [fill] where it reads (4.5:1), otherwise black: one of the two always does. */
internal fun onFill(fill: Color): Color = if (contrast(0xFFFFFF, fill.toArgb() and 0xFFFFFF) >= 4.5f) Color.White else Color.Black

/**
 * The app's theme as Material's colours. Until beta28 there was none, so what Material draws by itself came in its own
 * light scheme on every theme: dialogs' words in a dim violet (2.6:1 on Графит's sheet), a pale track under a switch that
 * is off, a white menu. [accent] is what is written and drawn in the accent, [text] the text of the moment (night half).
 */
internal fun carScheme(p: Palette, accent: UiTheme, text: Color = p.text): ColorScheme {
    val dark = p.hair == Color.White
    val card = solid(p.card, p.bg)
    val high = solid(p.cardHi, card)
    val sheet = solid(p.sheet, p.bg)
    val chosen = solid(accent.deep.copy(alpha = 0.28f), card)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent.main, onPrimary = onFill(accent.main),
        primaryContainer = chosen, onPrimaryContainer = text, inversePrimary = accent.deep,
        secondary = accent.main, onSecondary = onFill(accent.main),
        // the empty part of a progress line and of a slider
        secondaryContainer = solid(p.hair.copy(alpha = 0.12f), card), onSecondaryContainer = text,
        tertiary = p.blue, onTertiary = onFill(p.blue),
        tertiaryContainer = high, onTertiaryContainer = text,
        background = p.bg, onBackground = text,
        surface = card, onSurface = text, surfaceVariant = high, onSurfaceVariant = p.sub, surfaceTint = accent.main,
        inverseSurface = text, inverseOnSurface = p.bg,
        error = p.red, onError = onFill(p.red), errorContainer = solid(p.red.copy(alpha = 0.22f), card), onErrorContainer = text,
        // a switch that is off and a field's frame: the captions' colour, 3:1 and more on a card
        outline = p.sub, outlineVariant = solid(p.border, card), scrim = Color.Black,
        surfaceBright = high, surfaceDim = p.bg,
        surfaceContainerLowest = p.bg, surfaceContainerLow = card, surfaceContainer = sheet,
        surfaceContainerHigh = sheet, surfaceContainerHighest = high,
    )
}

/**
 * Material once, at the root, in the app's own colours. It changes with the theme and with the night half only. The text
 * style stays the one from outside: Material would put its own line height and spacing on every plain Text.
 */
@Composable
fun CarMaterial(content: @Composable () -> Unit) {
    val palette = C.palette
    val accent = C.theme
    val text = C.Text
    val scheme = remember(palette, accent, text) { carScheme(palette, accent, text) }
    val style = LocalTextStyle.current
    MaterialTheme(colorScheme = scheme) {
        // what has no colour of its own (an icon, a press' ripple) was black, unseen on a dark theme
        CompositionLocalProvider(LocalTextStyle provides style, LocalContentColor provides text, content = content)
    }
}

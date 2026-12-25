package kg.forester.sg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kg.forester.sg.ui.AccentTheme
import kg.forester.sg.ui.Palette
import kg.forester.sg.ui.carScheme
import kg.forester.sg.ui.contrast
import kg.forester.sg.ui.onFill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta28, ui-visual.md 3: what Material draws by itself is in the app's own colours, on every theme and accent. */
class Beta28VisualColoursTest {
    private fun ratio(a: Color, b: Color) = contrast(a.toArgb() and 0xFFFFFF, b.toArgb() and 0xFFFFFF)

    private fun each(check: (String, Palette, androidx.compose.material3.ColorScheme) -> Unit) {
        for (p in Palette.all) for (a in AccentTheme.entries) check("${p.id}/${a.id}", p, carScheme(p, p.accentFor(a.theme)))
    }

    @Test fun theAccentIsTheThemesOwn() = each { name, p, s ->
        val accent = AccentTheme.entries.first { name.endsWith("/${it.id}") }
        assertEquals(name, p.accentFor(accent.theme).main, s.primary)
    }

    @Test fun nothingOfMaterialsVioletIsLeft() = each { name, _, s ->
        val material = listOf(0xFF6650A4, 0xFFD0BCFF, 0xFFE6E0E9, 0xFFFEF7FF, 0xFFF3EDF7, 0xFFECE6F0, 0xFF79747E, 0xFF49454F).map { Color(it) }
        for (c in listOf(s.primary, s.surface, s.surfaceVariant, s.surfaceContainer, s.surfaceContainerHigh, s.surfaceContainerHighest, s.outline, s.onSurface, s.onSurfaceVariant, s.background))
            assertTrue(name, c !in material)
    }

    @Test fun surfacesAreSolid() = each { name, _, s ->
        // a menu or a dialog of a see-through card let the screen under it through
        for (c in listOf(s.surface, s.surfaceContainer, s.surfaceContainerHigh, s.surfaceContainerHighest, s.background, s.secondaryContainer, s.outlineVariant))
            assertEquals(name, 1f, c.alpha, 0f)
    }

    @Test fun wordsReadOnADialogAndOnAMenu() = each { name, _, s ->
        for (under in listOf(s.surface, s.surfaceContainer)) assertTrue("$name text", ratio(s.onSurface, under) >= 7f)
        assertTrue("$name captions", ratio(s.onSurfaceVariant, s.surface) >= 4.5f)
        assertTrue("$name frame of a field", ratio(s.outline, s.surface) >= 3f)
    }

    @Test fun wordsOnAFilledColourAlwaysRead() {
        for (v in 0..255 step 5) for (fill in listOf(Color(v, v, v), Color(v, 0, 255 - v), Color(0, v, v), Color(255 - v, v, 0)))
            assertTrue("$fill", ratio(onFill(fill), fill) >= 4.5f)
        each { name, _, s ->
            assertTrue("$name on the accent", ratio(s.onPrimary, s.primary) >= 4.5f)
            assertTrue("$name on red", ratio(s.onError, s.error) >= 4.5f)
        }
    }
}

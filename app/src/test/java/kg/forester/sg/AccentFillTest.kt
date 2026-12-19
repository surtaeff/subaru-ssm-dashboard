package kg.forester.sg

import kg.forester.sg.ui.AccentTheme
import kg.forester.sg.ui.Palette
import kg.forester.sg.ui.contrast
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The review of wip/d2-theme: the drivers who don't pick «Графит» keep the bars they had (the gradient to the accent's
 * main shade); the new pages' filled buttons get a fill their words read on.
 */
class AccentFillTest {
    private val components = File("src/main/java/kg/forester/sg/ui/Components.kt").readText()

    @Test fun theOldThemesBarsEndInTheMainShadeAsBefore() {
        val accent = components.substringAfter("val Accent: Brush get()").substringBefore("\n    /**")
        assertTrue(accent, accent.contains("Brush.horizontalGradient(listOf(theme.second, theme.main))"))
        assertFalse("the fill shade belongs to the calm themes and the new buttons", accent.contains("hueFollows"))
    }

    @Test fun theEditorsFilledButtonsUseTheFillAndPickTheirWords() {
        val editor = File("src/main/java/kg/forester/sg/ui/ThemeEditor.kt").readText()
        assertTrue(editor.contains("Modifier.background(C.AccentFill)"))
        assertFalse(editor.contains("Modifier.background(C.Accent)"))
        assertTrue(editor.contains("kind == ButtonKind.FILLED -> onFill()"))
    }

    @Test fun theFillCarriesWhiteInEveryHueAndEveryHueFollowingTheme() {
        fun rgb(c: androidx.compose.ui.graphics.Color) = (((c.red * 255 + 0.5f).toInt()) shl 16) or (((c.green * 255 + 0.5f).toInt()) shl 8) or (c.blue * 255 + 0.5f).toInt()
        for (p in Palette.all.filter { it.hueFollows && it.accentFill == null }) for (t in AccentTheme.entries) {
            val fill = p.accentFor(t.theme).fill
            assertTrue("${p.id}/${t.id}", contrast(0xFFFFFF, rgb(fill)) >= 4.5f)
        }
    }
}

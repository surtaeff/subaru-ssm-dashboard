package kg.forester.sg

import kg.forester.sg.ui.AccentTheme
import kg.forester.sg.ui.Palette
import kg.forester.sg.ui.contrast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The review of wip/d2-theme: the drivers who don't pick «Графит» keep the bars they had (the gradient to the accent's
 * main shade); the new pages' filled buttons get a fill their words read on.
 */
class AccentFillTest {
    private fun rgb(c: androidx.compose.ui.graphics.Color) = (((c.red * 255 + 0.5f).toInt()) shl 16) or (((c.green * 255 + 0.5f).toInt()) shl 8) or (c.blue * 255 + 0.5f).toInt()
    private val components = File("src/main/java/kg/forester/sg/ui/Components.kt").readText()

    @Test fun theOldThemesBarsEndInTheMainShadeAsBefore() {
        val accent = components.substringAfter("val Accent: Brush get()").substringBefore("\n    /**")
        assertTrue(accent, accent.contains("Brush.horizontalGradient(listOf(theme.second, theme.main))"))
        assertFalse("the fill shade belongs to the calm themes and the new buttons", accent.contains("hueFollows"))
    }

    @Test fun graphitesBarsAreItsLavenderAndItsButtonsTheFill() {
        // coordinator's decision: Графит's bars in the accent #A898FF (spec mockup 01-home-v2.png), the fill under words only
        val accent = components.substringAfter("val Accent: Brush get()").substringBefore("\n    /**")
        assertTrue(accent, accent.contains("if (palette.solidAccent) androidx.compose.ui.graphics.SolidColor(theme.main)"))
        val button = components.substringAfter("val AccentButton: Brush get()").substringBefore("\n")
        assertTrue(button, button.contains("if (palette.solidAccent && palette.accentFill == null) androidx.compose.ui.graphics.SolidColor(theme.fill) else Accent"))
        assertTrue(Palette.GRAPHITE.solidAccent && Palette.GRAPHITE.accentFill == null)
        assertEquals(0xA898FF, rgb(Palette.GRAPHITE.accentFor(AccentTheme.VIOLET.theme).main))
        assertEquals(0x6F57F2, rgb(Palette.GRAPHITE.accentFor(AccentTheme.VIOLET.theme).fill))
        // a filled thing with OnAccent words is a button: the fill; the bars and progress lines keep C.Accent
        val ui = "src/main/java/kg/forester/sg/ui/"
        fun src(f: String) = File(ui + f).readText()
        assertTrue(src("Components.kt").contains("C.Red.copy(alpha = 0.8f)) else C.AccentButton"))
        assertTrue(src("MediaScreen.kt").contains(".background(if (sel) C.AccentButton else"))
        assertTrue(src("MediaScreen.kt").contains(".background(if (primary) C.AccentButton else"))
        assertTrue(src("VideoScreen.kt").contains(".background(C.AccentButton)"))
        for (f in listOf("HomeScreen.kt", "FuelScreen.kt", "DriveScreen.kt", "CompactScreen.kt", "BottomStatusBar.kt", "TileLooks.kt")) {
            assertFalse(f, src(f).contains("C.AccentButton"))
        }
    }

    @Test fun theOldThemesButtonsAreTheirBarsAsBefore() {
        // in every look from before beta20 nothing is solid: AccentButton is Accent, the beta19 gradient
        for (p in Palette.all.filter { it.id != Palette.GRAPHITE.id }) assertFalse(p.id, p.solidAccent)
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

package kg.forester.sg

import androidx.compose.ui.graphics.Color
import kg.forester.sg.ui.NIGHT_TEXT
import kg.forester.sg.ui.dimmed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** design-v2 A2: at night (the pair's night half) text is at 92 % of its brightness. */
class NightTextTest {
    @Test fun textAtNightIs92PercentOfItsBrightness() {
        assertEquals(0.92f, NIGHT_TEXT)
        val white = dimmed(Color.White, NIGHT_TEXT)
        assertEquals(0.92f, white.red, 0.005f)
        assertEquals(0.92f, white.green, 0.005f)
        assertEquals(0.92f, white.blue, 0.005f)
        assertEquals(1f, white.alpha)
        val see = dimmed(Color(0.8f, 0.6f, 0.4f, 0.5f), NIGHT_TEXT)
        assertEquals(0.5f, see.alpha, 0.005f)
        assertEquals(0.8f * 0.92f, see.red, 0.005f)
    }

    @Test fun onlyTheNightHalfOfThePairDimsAndOnlyLightText() {
        val c = File("src/main/java/kg/forester/sg/ui/Components.kt").readText()
        assertTrue(c.contains("val Text: Color get() = night(palette.text)"))
        assertTrue(c.contains("val Ink: Color get() = night(palette.ink)"))
        assertTrue(c.contains("if (nightDim && c.luminance() > 0.5f) dimmed(c, NIGHT_TEXT) else c"))
        val dn = File("src/main/java/kg/forester/sg/ui/DayNightUi.kt").readText()
        assertTrue(dn.contains("C.nightDim = cfg.on && DayNightLive.phase == DayNight.Phase.NIGHT"))
    }
}

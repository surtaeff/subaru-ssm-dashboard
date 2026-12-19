package kg.forester.sg

import androidx.compose.ui.graphics.Color
import kg.forester.sg.data.ThemeDefaults
import kg.forester.sg.ui.AccentTheme
import kg.forester.sg.ui.Palette
import kg.forester.sg.ui.UiTheme
import kg.forester.sg.ui.contrast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** «Графит», the beta20 look (specs/design-v2.md A1/A2), the retuned violet and who starts in which look. */
class GraphiteTest {
    private fun rgb(c: Color) = (((c.red * 255 + 0.5f).toInt()) shl 16) or (((c.green * 255 + 0.5f).toInt()) shl 8) or (c.blue * 255 + 0.5f).toInt()
    private fun ratio(a: Color, b: Color) = contrast(rgb(a), rgb(b))
    private val p = Palette.GRAPHITE

    @Test fun theTokensOfTheSpec() {
        assertEquals(Color(0xFF0A0C10), p.bg)
        assertEquals(Color(0xFF12151C), p.card)
        assertEquals(Color(0xFF191D26), p.sheet)
        assertEquals(Color(0xFF222734), p.cardHi)
        assertEquals(Color(0xFFECEFF4), p.text)
        assertEquals(Color(0xFFA0A8B8), p.sub)
        assertEquals(Color.White, p.hair)
        assertTrue(p.hueFollows)
        assertTrue(p.solidAccent && p.calm)
        assertNull("no glow in the chrome", p.activeGlow)
        assertNull(p.cardGradient)
        assertEquals(Palette.Backdrop.PLAIN, p.backdrop)
        assertEquals(p, Palette.byId("graphite"))
    }

    @Test fun valuesReadAtAGlanceAndCaptionsComfortably() {
        for (s in listOf(p.bg, p.card, p.sheet, p.cardHi)) {
            assertTrue("text on $s: ${ratio(p.text, s)}", ratio(p.text, s) >= 7f)
            assertTrue("value on $s", ratio(p.ink, s) >= 7f)
            assertTrue("caption on $s: ${ratio(p.sub, s)}", ratio(p.sub, s) >= 4.5f)
        }
        assertTrue("the faint grey is for ticks, 3:1", ratio(p.gray, p.card) >= 3f)
        assertTrue("and not for text", ratio(p.gray, p.card) < 4.5f)
    }

    @Test fun everyHueReadsAsTextAndCarriesWhiteWhenFilled() {
        for (t in AccentTheme.entries) {
            val a = p.accentFor(t.theme)
            assertTrue("${t.id} main on a card ${ratio(a.main, p.card)}", ratio(a.main, p.card) >= 4.5f)
            assertTrue("${t.id} white on the fill ${ratio(Color.White, a.fill)}", ratio(Color.White, a.fill) >= 4.5f)
            assertTrue("${t.id} the fill shows on the card as a bar", ratio(a.fill, p.card) >= 1.8f)
        }
    }

    @Test fun theVioletIsRetunedOffTheStockPurple() {
        // coordinator's decision after the review: the retuned violet is Графит's alone; «Фиолетовый» itself stays as in
        // beta19, so every look from before shows exactly what it showed (this test asserted the retune on AccentTheme)
        val stock = AccentTheme.VIOLET
        assertEquals(Color(0xFFA855F7), stock.main)
        assertEquals(Color(0xFF8B5CF6), stock.deep)
        assertEquals(Color(0xFF3B82F6), stock.second)
        assertEquals("the ids stay, saved settings keep working", "violet", stock.id)
        val v = p.accentFor(stock.theme)
        assertEquals(Color(0xFFA898FF), v.main)
        assertEquals(Color(0xFF6F57F2), v.deep)
        assertEquals(Color(0xFF4E7CFF), v.second)
        assertTrue("8:1 as text", ratio(v.main, p.card) >= 7f)
        assertEquals("already 4.86:1 under white: the fill is the deep shade itself", v.deep, v.fill)
        // a hue of one's own that happens to be close keeps being itself
        assertEquals(UiTheme.of(0xA855F7), p.accentFor(UiTheme.of(0xA855F7)))
    }

    @Test fun aFillIsOnlyAsDarkAsItMustBe() {
        val green = AccentTheme.GREEN.theme
        assertTrue(ratio(Color.White, green.deep) < 4.5f)
        val f = green.fill
        assertTrue(ratio(Color.White, f) >= 4.5f)
        // one step lighter would not do: it stopped at the first shade that reads
        assertTrue(ratio(Color.White, f) < 5.2f)
        assertEquals(0x6F57F2, UiTheme.fillFor(0x6F57F2))
    }

    @Test fun aNewInstallStartsInGraphiteAndAnUpdateKeepsItsLook() {
        // review: the first argument is now «nothing stored at all» (it was «no uiTheme stored»), so a restored driver keeps Неон
        assertEquals("graphite", ThemeDefaults.firstTheme(empty = true, firstInstall = 1000L, lastUpdate = 1000L))
        assertNull("updated: it keeps Неон, the old default", ThemeDefaults.firstTheme(true, 1000L, 2000L))
        assertNull("a look already chosen stays", ThemeDefaults.firstTheme(false, 1000L, 1000L))
        assertNull("times unknown: nothing changes", ThemeDefaults.firstTheme(true, 0L, 0L))
        assertEquals("graphite", Palette.byId(ThemeDefaults.NEW_INSTALL).id)
    }

    @Test fun aDriverRestoredIntoAFreshInstallKeepsTheirLook() {
        // Настройки → Резервная копия into a new install: settings.xml comes back without «uiTheme» (never changed in
        // beta19), the app starts over, and the install times are still equal. That driver had Неон.
        assertNull(ThemeDefaults.firstTheme(empty = false, firstInstall = 5000L, lastUpdate = 5000L))
        // the very first start of a new install: nothing stored
        assertEquals("graphite", ThemeDefaults.firstTheme(empty = true, firstInstall = 5000L, lastUpdate = 5000L))
    }

    @Test fun theSettingsAskForTheDefaultOnceAtTheStart() {
        val repo = File("src/main/java/kg/forester/sg/data/Repo.kt").readText()
        val init = repo.substring(repo.indexOf("class Settings private constructor("), repo.indexOf("var tankL"))
        // review: asked with «nothing stored at all», read before the init's own writes
        assertTrue(init.contains("ThemeDefaults.firstTheme(empty,"))
        assertTrue(init.indexOf("val empty = p.all.isEmpty()") in 0 until init.indexOf("p.edit()"))
        assertTrue("the stored default is still Неон", repo.contains("p.getString(\"uiTheme\", kg.forester.sg.ui.Palette.NEON.id)"))
    }

    @Test fun theThemeButtonIsQuiet() {
        val picker = File("src/main/java/kg/forester/sg/ui/ThemePicker.kt").readText()
        assertFalse(picker.contains("\"Тема и цвет\", { open = true }, tint = C.Violet"))
    }
}

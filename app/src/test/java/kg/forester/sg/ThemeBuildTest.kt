package kg.forester.sg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kg.forester.sg.data.ContrastFix
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.ui.Palette
import kg.forester.sg.ui.ThemeBuild
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeBuildTest {
    private fun rgb(c: Color) = c.toArgb() and 0xFFFFFF
    private fun ratio(a: Color, b: Color) = ContrastFix.ratio(rgb(a), rgb(b))

    @Test fun aThemeWithNothingChangedIsItsBase() {
        for (b in Palette.all) {
            val p = ThemeBuild.build(ThemeSpec("t-same", "Копия", b.id))
            assertEquals(b.id, b.bg, p.bg)
            assertEquals(b.id, b.card, p.card)
            assertEquals(b.id, b.text, p.text)
            assertEquals(b.id, b.sub, p.sub)
            assertEquals(b.id, b.backdrop, p.backdrop)
            assertEquals(b.id, b.race, p.race)
            assertEquals(b.id, b.font, p.font)
            assertEquals(b.id, b.hueFollows, p.hueFollows)
            assertEquals("t-same", p.id)
        }
    }

    @Test fun anAccentPickedIsTheThemesOwnAndReads() {
        val p = ThemeBuild.build(ThemeSpec("t-a", "Бирюза", "graphite", accent = 0x46D9C8))
        assertFalse("the driver's hue chooser steps aside", p.hueFollows)
        val a = p.accentFor(kg.forester.sg.ui.AccentTheme.RED.theme)
        assertTrue(ratio(a.main, p.card) >= 4.5f)
        val fill = p.accentFill!!.last()
        assertTrue("on a filled button ${ratio(p.onAccent, fill)}", ratio(p.onAccent, fill) >= 4.5f)
    }

    @Test fun aSurfaceSetGivesTheRaisedCardAndTheSheet() {
        val p = ThemeBuild.build(ThemeSpec("t-s", "Своя", "neon", surface = 0x0D1C20, bg = 0x071114))
        assertEquals(Color(0xFF0D1C20), p.card)
        assertTrue("raised is lighter on a dark theme", p.cardHi.luminanceOf() > p.card.luminanceOf())
        assertTrue(p.sheet.luminanceOf() > p.card.luminanceOf())
        assertEquals(1f, p.sheet.alpha)
        assertNull("own flat card, no gradient", p.cardGradient)
        assertEquals(Palette.Backdrop.PLAIN, p.backdrop)
    }

    @Test fun aLightThemeRaisesDownwards() {
        val p = ThemeBuild.build(ThemeSpec("t-l", "Днём", "light", surface = 0xFFFFFF, bg = 0xEEF1F5))
        assertTrue(p.cardHi.luminanceOf() < p.card.luminanceOf())
        assertTrue(p.hair != Color.White)
    }

    @Test fun whatIsBuiltAlwaysReads() {
        // the editor's own example: captions far too faint on a dark teal
        val p = ThemeBuild.build(ThemeSpec("t-bad", "Плохая", "lagoon", bg = 0x071114, surface = 0x0D1C20, sub = 0x2A3A39, text = 0x40504F))
        assertTrue(ratio(p.text, p.card) >= 7f)
        assertTrue(ratio(p.sub, p.card) >= 4.5f && ratio(p.sub, p.bg) >= 4.5f)
        val fixes = ArrayList<ContrastFix.Fix>()
        ThemeBuild.build(ThemeSpec("t-bad", "Плохая", "lagoon", bg = 0x071114, surface = 0x0D1C20, sub = 0x2A3A39), fixes)
        assertTrue(fixes.any { it.role == ContrastFix.Role.SUB })
    }

    @Test fun theChromeOptionsReachThePalette() {
        val t = ThemeSpec("t-c", "Узкое меню", "neon",
            rail = ThemeSpec.RailSpec(labels = false, style = ThemeSpec.RailStyle.PILL), header = ThemeSpec.HeaderSpec(compact = true, values = false),
            corner = 0, chamfer = true, weight = 1, caps = true, font = "jura", glow = 1)
        val p = ThemeBuild.build(t)
        assertFalse(p.railLabels)
        assertTrue(p.calm)
        assertTrue(p.headerCompact && !p.headerValues)
        assertEquals(0f, p.corner.value, 0f)
        assertEquals(0f, p.cornerCap!!.value, 0f)
        assertTrue(p.race && p.boldText)
        assertEquals(Palette.TitleCase.UPPER, p.titleCase)
        assertEquals(kg.forester.sg.ui.ThemeFonts.jura, p.font)
        assertTrue(p.activeGlow != null)
        val frame = ThemeBuild.build(ThemeSpec("t-f", "Рамка", "graphite", rail = ThemeSpec.RailSpec(style = ThemeSpec.RailStyle.FRAME)))
        assertFalse(frame.calm)
        assertTrue(ThemeBuild.build(ThemeSpec("t-g", "Как было", "graphite")).calm)
    }

    @Test fun aSolidActiveThemeFollowsTheAccentPicked() {
        val p = ThemeBuild.build(ThemeSpec("t-p", "Погоня бирюза", "pursuit", accent = 0x39E6D2))
        assertEquals(p.accentFill!!.last(), p.activeFill)
        assertTrue(ratio(p.activeText!!, p.activeFill!!) >= 4.5f)
    }

    @Test fun anUnknownStoredIdIsNeonAndABuiltInIsItself() {
        assertEquals(Palette.NEON, ThemeBuild.palette("nope"))
        assertEquals(Palette.GRAPHITE, ThemeBuild.palette("graphite"))
        assertEquals(Palette.NEON, ThemeBuild.palette(null))
    }

    private fun Color.luminanceOf() = 0.2126f * red + 0.7152f * green + 0.0722f * blue
}

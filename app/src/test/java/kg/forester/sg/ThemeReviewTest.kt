package kg.forester.sg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kg.forester.sg.data.ContrastFix
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.ui.Palette
import kg.forester.sg.ui.ThemeBuild
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The review of wip/d2-theme (docs/handoff/d2-theme-review-state.md): what a driver can do in «Конструктор темы» must
 * still give a theme that reads, and the parts around it must not lose what the driver made.
 */
class ThemeReviewTest {
    private fun rgb(c: Color) = c.toArgb() and 0xFFFFFF

    private fun colours(p: Palette) = ContrastFix.Colours(
        rgb(p.bg), p.card.toArgb(), p.cardHi.toArgb(), p.sheet.toArgb(), rgb(p.text), rgb(p.sub), rgb(p.gray),
        rgb(p.accentFor(kg.forester.sg.ui.AccentTheme.VIOLET.theme).main),
        rgb(p.accentFill?.last() ?: p.accentFor(kg.forester.sg.ui.AccentTheme.VIOLET.theme).fill), rgb(p.onAccent),
        rgb(p.green), rgb(p.orange), rgb(p.red), rgb(p.blue),
    )

    private fun assertReads(what: String, c: ContrastFix.Colours, button: Boolean = true) {
        val bad = ContrastFix.check(c).filter { !it.ok && (button || it.role != ContrastFix.Role.ON_FILL) }
        assertTrue("$what: " + bad.joinToString { "${it.role} %.2f < %.1f".format(it.ratio, it.min) }, bad.isEmpty())
    }

    @Test fun lightCardsOnADarkThemeStillRead() {
        // «Карточки» picked light grey on Графит: the white text can't read on it, so one of them has to give
        assertReads("light grey cards", ContrastFix.fix(colours(Palette.GRAPHITE).copy(card = 0xFFC0C0C0.toInt(), cardHi = 0xFFC8C8C8.toInt(), sheet = 0xD0D0D0)).colours)
    }

    @Test fun aWhiteCardUnderADarkGroundTurnsDark() {
        // Мята has pure white cards; a driver who darkens only its ground gets light words, and the cards must leave them
        val t = ThemeSpec("t-w", "Тёмная мята", "mint", bg = 0x7C0036, text = 0x89BF91)
        assertReads("white cards", colours(ThemeBuild.build(t)), button = false)
    }

    @Test fun aGreyCardOnALightThemeKeepsTheAccentReadable() {
        // the raised card one step darker than a mid grey: no shade of the hue reads on it, near-black (#111) neither
        val t = ThemeSpec("t-g", "Серая", "light", surface = 0x7E8EA8, text = 0x820050, sub = 0x7E7758)
        assertReads("grey cards", colours(ThemeBuild.build(t)), button = false)
    }

    @Test fun aFixedCardsRowShowsTheColourPicked() {
        // the card's fix comes with its alpha (r06-editor-own-light-cards.png showed «#FF…» cut off): the row prints six digits
        val fix = ContrastFix.fix(colours(Palette.GRAPHITE).copy(card = 0xFFC0C0C0.toInt())).fixes.first { it.role == ContrastFix.Role.CARD }
        assertTrue(fix.from ushr 24 != 0)
        val tabs = java.io.File("src/main/java/kg/forester/sg/ui/ThemeEditorTabs.kt").readText()
        assertTrue(tabs.contains("\"#%06X\".format(fix!!.from and 0xFFFFFF)"))
    }

    @Test fun darkTextOnADarkThemeIsTurnedLight() {
        assertReads("black text", ContrastFix.fix(colours(Palette.GRAPHITE).copy(text = 0x000000)).colours)
        assertReads("navy captions", ContrastFix.fix(colours(Palette.GRAPHITE).copy(sub = 0x0A1030)).colours)
        assertReads("near-black accent", ContrastFix.fix(colours(Palette.GRAPHITE).copy(accent = 0x101018)).colours)
    }

    @Test fun whiteTextOnALightThemeIsTurnedDark() {
        assertReads("white text on Светлая", ContrastFix.fix(colours(Palette.LIGHT).copy(text = 0xFFFFFF, sub = 0xF0F0F0)).colours)
    }

    @Test fun whatTheEditorBuildsAlwaysReads() {
        // any colours a driver may pick for the four roles of the editor, over every base: the theme put on reads
        val rnd = java.util.Random(20)
        val failed = ArrayList<String>()
        repeat(2000) { i ->
            val base = Palette.all[i % Palette.all.size].id
            fun maybe() = if (rnd.nextInt(3) == 0) null else rnd.nextInt(0x1000000)
            val t = ThemeSpec("t-r$i", "Случайная", base, accent = maybe(), bg = maybe(), surface = maybe(), text = maybe(), sub = maybe())
            val p = ThemeBuild.build(t)
            // a button's words are measured where its fill is one colour, the theme's own accent; a base's gradient isn't
            val bad = ContrastFix.check(colours(p)).filter { !it.ok && (t.accent != null || it.role != ContrastFix.Role.ON_FILL) }
            if (bad.isNotEmpty()) failed += "$t: " + bad.joinToString { "${it.role} %.2f < %.1f".format(it.ratio, it.min) }
        }
        assertTrue("${failed.size} unreadable:\n" + failed.take(12).joinToString("\n"), failed.isEmpty())
    }

    @Test fun everyBuiltInLookIsOnTheSideTheFixerTakesForIt() {
        // the fixer reads the words' side off the ground, the palette off its hairline colour: they must agree
        for (p in Palette.all) org.junit.Assert.assertEquals(p.id, p.hair == Color.White, ContrastFix.lightText(rgb(p.bg)))
    }

    @Test fun theDriversHueReadsOnOwnCards() {
        // a mid-dark card of one's own, the hue from «Цвет интерфейса»: the violet is lifted, the hue stays violet
        val p = ThemeBuild.build(ThemeSpec("t-h", "Серая", "graphite", surface = 0x505868))
        for (t in kg.forester.sg.ui.AccentTheme.entries) {
            val main = rgb(p.accentFor(t.theme).main)
            assertTrue("${t.id} %.2f".format(ContrastFix.ratio(main, rgb(p.card))), ContrastFix.ratio(main, rgb(p.card)) >= 4.5f)
        }
        // the built-in looks are left as they were measured: Графит shows «Фиолетовый» as its own lavender
        org.junit.Assert.assertEquals(Palette.GRAPHITE_VIOLET, Palette.GRAPHITE.accentFor(kg.forester.sg.ui.AccentTheme.VIOLET.theme))
    }

    @Test fun aCopyKeepsTheWordsOnItsBasesButtons() {
        // the base's buttons are its own fill (a gradient in most): its words stay unless the theme fills in an accent of its own
        for (b in Palette.all) org.junit.Assert.assertEquals(b.id, b.onAccent, ThemeBuild.build(ThemeSpec("t-c", "Копия", b.id, surface = 0x101418)).onAccent)
    }
}

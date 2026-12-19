package kg.forester.sg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kg.forester.sg.data.ContrastFix
import kg.forester.sg.data.Oklch
import kg.forester.sg.ui.Palette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastFixTest {
    private fun rgb(c: Color) = c.toArgb() and 0xFFFFFF

    private fun colours(p: Palette) = ContrastFix.Colours(
        rgb(p.bg), p.card.toArgb(), p.cardHi.toArgb(), p.sheet.toArgb(), rgb(p.text), rgb(p.sub), rgb(p.gray),
        rgb(p.accentFor(kg.forester.sg.ui.AccentTheme.VIOLET.theme).main),
        rgb(p.accentFill?.last() ?: p.accentFor(kg.forester.sg.ui.AccentTheme.VIOLET.theme).fill), rgb(p.onAccent),
        rgb(p.green), rgb(p.orange), rgb(p.red), rgb(p.blue),
    )

    @Test fun toneReachesTheTargetAndKeepsTheHue() {
        val rnd = java.util.Random(7)
        repeat(200) {
            val fg = rnd.nextInt(0x1000000)
            val bg = rnd.nextInt(0x1000000)
            val min = listOf(3f, 4.5f, 7f)[it % 3]
            val out = ContrastFix.tone(fg, bg, min)
            val endOk = out == 0xFFFFFF || out == 0x000000
            assertTrue("%06X on %06X → %06X: %.2f".format(fg, bg, out, ContrastFix.ratio(out, bg)), ContrastFix.ratio(out, bg) >= min || endOk)
            val a = Oklch.of(fg)
            val b = Oklch.of(out)
            // the hue only means something while there is colour on both sides
            if (a.c > 0.04 && b.c > 0.04) assertTrue("hue %06X → %06X: %.1f°".format(fg, out, Oklch.hueDistance(a.h, b.h)), Oklch.hueDistance(a.h, b.h) <= 2.0)
        }
    }

    @Test fun aColourThatReadsIsLeftAlone() {
        assertEquals(0xECEFF4, ContrastFix.tone(0xECEFF4, 0x12151C, 7f))
    }

    @Test fun aDarkBlueOnADarkCardIsLiftedNotSwapped() {
        val out = ContrastFix.tone(0x1E3A8A, 0x12151C, 4.5f)
        assertTrue(ContrastFix.ratio(out, 0x12151C) >= 4.5f)
        assertTrue("still blue", Oklch.hueDistance(Oklch.of(out).h, Oklch.of(0x1E3A8A).h) < 3)
        assertTrue("only as far as needed", ContrastFix.ratio(out, 0x12151C) < 5.2f)
    }

    @Test fun everyBuiltInLookPassesWithItsTextAndCaptionsUntouched() {
        for (p in Palette.all) {
            val r = ContrastFix.fix(colours(p))
            val touched = r.fixes.filter { it.role == ContrastFix.Role.TEXT || it.role == ContrastFix.Role.SUB || it.role == ContrastFix.Role.CARD }
            assertEquals("${p.id}: ${touched.map { "${it.role} %.2f".format(it.before) }}", emptyList<ContrastFix.Fix>(), touched)
        }
    }

    @Test fun theStatusColoursKeepTheirHue() {
        // a pale card: the red and the green have to go darker, and stay red and green
        val c = ContrastFix.Colours(0xF4F4F4, 0xFFFFFF, 0xF2F2F2, 0xFFFFFF, 0x111111, 0x555555, 0x8A8A8A,
            0x7C3AED, 0x7C3AED, 0xFFFFFF, 0x3DD68C, 0xFFB224, 0xFF5A5F, 0x56B6FF)
        val r = ContrastFix.fix(c).colours
        for ((from, to) in listOf(c.green to r.green, c.orange to r.orange, c.red to r.red, c.blue to r.blue)) {
            assertTrue("%06X on white".format(to), ContrastFix.ratio(to, 0xFFFFFF) >= 4.5f)
            assertTrue("%06X → %06X".format(from, to), Oklch.hueDistance(Oklch.of(from).h, Oklch.of(to).h) < 3)
        }
    }

    @Test fun unreadableTextIsFixedAndSaidSo() {
        val c = colours(Palette.GRAPHITE).copy(text = 0x3A4050, sub = 0x4F6966)
        val r = ContrastFix.fix(c)
        assertTrue(ContrastFix.ratio(r.colours.text, 0x12151C) >= 7f)
        assertTrue(ContrastFix.ratio(r.colours.sub, 0x0A0C10) >= 4.5f)
        val roles = r.fixes.map { it.role }.toSet()
        assertTrue(ContrastFix.Role.TEXT in roles && ContrastFix.Role.SUB in roles)
        for (f in r.fixes) assertTrue(f.after >= f.before)
        assertTrue(ContrastFix.check(r.colours).all { it.ok })
    }

    @Test fun aButtonGetsTheTextThatReadsOnIt() {
        // a pale mint fill: white won't read on it, near-black does
        val c = colours(Palette.GRAPHITE).copy(fill = 0x8BF0D0, onFill = 0xFFFFFF)
        val r = ContrastFix.fix(c).colours
        assertTrue(ContrastFix.ratio(r.onFill, r.fill) >= 4.5f)
        assertEquals(0x111111, r.onFill)
        // a mid fill neither reads on: the fill itself moves
        val mid = ContrastFix.fix(colours(Palette.GRAPHITE).copy(fill = 0x808080, onFill = 0xFFFFFF)).colours
        assertTrue(ContrastFix.ratio(mid.onFill, mid.fill) >= 4.5f)
    }

    @Test fun aMidGreyCardMovesAwayFromItsText() {
        val c = colours(Palette.GRAPHITE).copy(card = 0x777777, cardHi = 0x7A7A7A)
        val r = ContrastFix.fix(c)
        assertTrue(r.fixes.any { it.role == ContrastFix.Role.CARD })
        assertTrue(ContrastFix.ratio(r.colours.text, r.colours.card and 0xFFFFFF) >= 7f)
    }

    @Test fun aSeeThroughCardIsMeasuredOverTheGround() {
        // white at 10 % over black is near black: white text reads, though the card's own colour is white
        assertEquals(0x1A1A1A, ContrastFix.over(0x1AFFFFFF, 0x000000))
        val p = Palette.STUDIO
        assertTrue(ContrastFix.fix(colours(p)).fixes.none { it.role == ContrastFix.Role.TEXT })
    }

    @Test fun warningsAreToldNotChanged() {
        val red = colours(Palette.GRAPHITE).copy(accent = 0xFF4D5E)
        assertTrue(ContrastFix.Warn.ACCENT_LIKE_ALARM in ContrastFix.warnings(red))
        assertTrue(ContrastFix.warnings(colours(Palette.GRAPHITE)).isEmpty())
        assertTrue(ContrastFix.Warn.LIGHT_AT_NIGHT in ContrastFix.warnings(colours(Palette.LIGHT)))
        assertTrue(ContrastFix.Warn.PICTURE_UNDER_TEXT in ContrastFix.warnings(colours(Palette.GRAPHITE), pictureBehind = true, dim = 10, cardOpacity = 50))
        assertTrue(ContrastFix.warnings(colours(Palette.GRAPHITE), pictureBehind = true, dim = 40, cardOpacity = 50).isEmpty())
    }
}

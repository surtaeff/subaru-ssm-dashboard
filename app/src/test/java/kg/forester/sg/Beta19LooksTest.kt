package kg.forester.sg

import androidx.compose.ui.graphics.Color
import kg.forester.sg.ui.AccentTheme
import kg.forester.sg.ui.Palette
import kg.forester.sg.ui.UiTheme
import kg.forester.sg.ui.contrast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The coordinator's rule after the d2-theme review: a driver who doesn't pick the new look sees exactly beta19 — the
 * hues of «Цвет интерфейса» and every look's accent for them, byte for byte. The retuned violet is Графит's alone.
 */
class Beta19LooksTest {
    private val beta19 = listOf("neon", "light", "studio", "midnight", "nightrace", "mint", "noir", "lagoon", "showroom", "pursuit", "canyon", "rally", "wanted")

    @Test fun theHuesAreBeta19s() {
        val was = mapOf(
            "violet" to listOf(0xFFA855F7, 0xFF8B5CF6, 0xFF3B82F6), "green" to listOf(0xFF4ADE80, 0xFF16A34A, 0xFF0D9488),
            "red" to listOf(0xFFFF4D5E, 0xFFE11D48, 0xFFF97316), "blue" to listOf(0xFF60A5FA, 0xFF2563EB, 0xFF06B6D4),
            "orange" to listOf(0xFFFB923C, 0xFFEA580C, 0xFFE11D48),
        )
        assertEquals(was.keys, AccentTheme.entries.map { it.id }.toSet())
        for (t in AccentTheme.entries) assertEquals(t.id, was.getValue(t.id).map { Color(it) }, listOf(t.main, t.deep, t.second))
    }

    @Test fun everyOldLookShowsEveryHueAsBeta19Did() {
        val old = Palette.all.filter { it.id != Palette.GRAPHITE.id }
        assertEquals("ids of the looks from before (an id that moved would drop a driver's look)", beta19.toSet(), old.map { it.id }.toSet())
        for (p in old) {
            assertNull("${p.id}: only Графит retunes the violet", p.violet)
            for (t in AccentTheme.entries) assertEquals("${p.id}/${t.id}", beta19Accent(p, t.theme), p.accentFor(t.theme))
        }
    }

    /** Palette.accentFor as beta19 had it (6c18398), its fallback #111111 included. */
    private fun beta19Accent(p: Palette, chosen: UiTheme): UiTheme {
        fun rgb(x: Color) = (((x.red * 255 + 0.5f).toInt()) shl 16) or (((x.green * 255 + 0.5f).toInt()) shl 8) or (x.blue * 255 + 0.5f).toInt()
        fun deepen(c: Color, min: Float): Color {
            val worst = listOf(p.bg, p.cardHi, p.card).map(::rgb)
            var k = 0f
            while (k < 1f) {
                val m = Color(c.red * (1 - k), c.green * (1 - k), c.blue * (1 - k), 1f)
                if (worst.all { contrast(rgb(m), it) >= min }) return m
                k += 0.02f
            }
            return Color(0xFF111111)
        }
        return p.ownTheme ?: if (p.hair == Color.White) chosen
        else UiTheme(deepen(chosen.main, 5.5f), deepen(chosen.deep, 4.5f), deepen(chosen.second, 4.5f))
    }
}

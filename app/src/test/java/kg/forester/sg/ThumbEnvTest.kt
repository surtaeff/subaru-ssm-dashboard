package kg.forester.sg

import kg.forester.sg.data.ThumbInputs
import kg.forester.sg.data.ThumbKey
import kg.forester.sg.ui.Palette
import kg.forester.sg.ui.UiTheme
import kg.forester.sg.ui.paletteSig
import kg.forester.sg.ui.thumbExtras
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A preset's picture on disk is drawn again when a setting that changes how its cards look changes, not shown stale. */
class ThumbEnvTest {
    @Test fun whatElseDrawsTheCardsIsInTheKey() {
        fun key(x: Map<String, String>) = ThumbKey.of(ThumbInputs("myTiles", "myTiles/neon", "a:1:4::", "", "neon", "violet", false, false, 1100, 560, 59, extras = x))
        val base = thumbExtras(true, false, false, false, false, "at", 100, 8f, false, false, "ej20t")
        val k = key(base)
        listOf(
            thumbExtras(false, false, false, false, false, "at", 100, 8f, false, false, "ej20t"),
            thumbExtras(true, true, false, false, false, "at", 100, 8f, false, false, "ej20t"),
            thumbExtras(true, false, true, false, false, "at", 100, 8f, false, false, "ej20t"),
            thumbExtras(true, false, false, true, false, "at", 100, 8f, false, false, "ej20t"),
            thumbExtras(true, false, false, false, true, "at", 100, 8f, false, false, "ej20t"),
            thumbExtras(true, false, false, false, false, "mt", 100, 8f, false, false, "ej20t"),
            // «Размер текста», the screen's inches, miles, λ, another engine's scales
            thumbExtras(true, false, false, false, false, "at", 125, 8f, false, false, "ej20t"),
            thumbExtras(true, false, false, false, false, "at", 100, 10.1f, false, false, "ej20t"),
            thumbExtras(true, false, false, false, false, "at", 100, 8f, true, false, "ej20t"),
            thumbExtras(true, false, false, false, false, "at", 100, 8f, false, true, "ej20t"),
            thumbExtras(true, false, false, false, false, "at", 100, 8f, false, false, "ee20"),
        ).forEach { assertNotEquals(it.toString(), k, key(it)) }
        assertEquals(k, key(thumbExtras(true, false, false, false, false, "at", 100, 8f, false, false, "ej20t")))
        assertFalse(base.values.any { '|' in it })
    }

    @Test fun anOwnThemeEditedInPlaceIsANewPicture() {
        val accent = UiTheme(Color(0xFF8B5CF6), Color(0xFF6D28D9), Color(0xFF22D3EE))
        val p = Palette.byId("neon")
        val sig = paletteSig(p, accent)
        // the same look: the same key, run after run (nothing of an object's identity in it)
        assertEquals(sig, paletteSig(p.copy(), accent.copy()))
        assertTrue(sig.matches(Regex("[0-9a-f]{12}")))
        // the id kept, a colour or a shape changed (wip/d2-theme's own themes, edited)
        listOf(
            paletteSig(p.copy(card = Color(0xFF101820)), accent),
            paletteSig(p.copy(text = Color(0xFFEEEEEE)), accent),
            paletteSig(p.copy(corner = p.corner * 2), accent),
            paletteSig(p, accent.copy(main = Color(0xFF00FF00))),
        ).forEach { assertNotEquals(sig, it) }
        val x = thumbExtras(true, false, false, false, false, "at", 100, 8f, false, false, "ej20t", sig)
        assertEquals(sig, x["theme"])
        assertNotEquals(x, thumbExtras(true, false, false, false, false, "at", 100, 8f, false, false, "ej20t", paletteSig(p.copy(card = Color.Black), accent)))
    }
}

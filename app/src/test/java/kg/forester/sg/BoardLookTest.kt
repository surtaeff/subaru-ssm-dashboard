package kg.forester.sg

import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.BuiltInBg
import kg.forester.sg.data.TileStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A screen's look as kept in the settings and carried by presets: read leniently, written the same way each time. */
class BoardLookTest {
    @Test fun theUsualLookIsAnEmptySetting() {
        assertEquals("", BoardLook().format())
        assertEquals(BoardLook(), BoardLook.parse(""))
        assertEquals(BoardLook(), BoardLook.parse(null))
        assertEquals(BoardLook(), BoardLook.parse("   "))
        assertTrue(BoardLook.parse("").isDefault)
    }

    @Test fun thereAndBack() {
        val all = listOf(
            BoardLook(TileStyle.NEON),
            BoardLook(TileStyle.ICE, "b:hud", fill = false, dim = 60, blur = 30, opacity = 70, stats = false),
            BoardLook(TileStyle.COCKPIT, "f:w1700000000000.webp", dim = 0, opacity = 40),
            BoardLook(TileStyle.CLASSIC, "b:petals"),
            BoardLook(TileStyle.RED, BoardLook.OWN_ELSEWHERE),
        )
        for (l in all) {
            assertEquals(l, BoardLook.parse(l.format()))
            assertEquals("written the same each time", l.format(), BoardLook.parse(l.format()).format())
        }
        for (s in TileStyle.entries) assertEquals(s, BoardLook.parse(BoardLook(s, "b:carbon").format()).tile)
        for (b in BuiltInBg.entries) assertEquals(b, BoardLook.parse(BoardLook(bg = "b:${b.id}").format()).builtIn)
    }

    @Test fun whatThisVersionDoesntKnowIsLeftOut() {
        // a later version's style, background and keys
        val l = BoardLook.parse("v=3;t=hologram;bg=b:aurora;dim=40;sparkle=1;mm=0")
        assertEquals(TileStyle.CLASSIC, l.tile)
        assertEquals("", l.bg)
        assertEquals(40, l.dim)
        assertFalse(l.stats)
        // rubbish of every kind: never an exception
        for (s in listOf("=", ";;;", "t", "t=", "dim=abc", "bg=x:y", "op=-5", "\u0000", "t=neon;t=ice")) BoardLook.parse(s)
        assertEquals(TileStyle.ICE, BoardLook.parse("t=neon;t=ice").tile)
    }

    @Test fun numbersStayInRange() {
        val l = BoardLook.parse("t=neon;bg=b:hud;dim=500;blur=-3;op=0")
        assertEquals(BoardLook.DIM_MAX, l.dim)
        assertEquals(0, l.blur)
        assertEquals(BoardLook.OPACITY_MIN, l.opacity)
        assertEquals(100, BoardLook.parse("op=900").opacity)
    }

    @Test fun aFileNameCantLeaveItsFolder() {
        for (bad in listOf("f:../../shared_prefs/x.webp", "f:/sdcard/a.webp", "f:a b.webp", "f:x.exe", "f:", "f:" + "a".repeat(80) + ".webp")) {
            assertEquals(bad, "", BoardLook.parse("bg=$bad").bg)
        }
        assertEquals("w123.webp", BoardLook.parse("bg=f:w123.webp").file)
    }

    @Test fun aPictureOfThisUnitDoesntTravelInACode() {
        val mine = BoardLook(TileStyle.NEON, "f:w1.webp", dim = 50)
        val sent = mine.portable()
        assertEquals(BoardLook.OWN_ELSEWHERE, sent.bg)
        assertTrue(sent.pictureLeftBehind)
        assertEquals(50, sent.dim)
        assertNull(sent.file)
        assertFalse(sent.hasBg)
        // the app's own backgrounds go as they are
        assertEquals("b:hud", BoardLook(bg = "b:hud").portable().bg)
        // and a file name from outside is never taken as one of ours
        assertEquals(BoardLook.OWN_ELSEWHERE, BoardLook.parse("bg=f:w1.webp").fromOutside().bg)
        assertEquals("b:wave", BoardLook.parse("bg=b:wave").fromOutside().bg)
    }

    @Test fun theCardsAreSeeThroughOnlyOverABackground() {
        assertEquals(1f, BoardLook(opacity = 50).cardAlpha, 0f)
        assertEquals(0.5f, BoardLook(bg = "b:carbon", opacity = 50).cardAlpha, 1e-6f)
        assertEquals(1f, BoardLook(bg = BoardLook.OWN_ELSEWHERE, opacity = 50).cardAlpha, 0f)
    }
}

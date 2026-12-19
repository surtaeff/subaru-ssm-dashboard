package kg.forester.sg

import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.ThemeStore
import kg.forester.sg.data.TileStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeSpecTest {
    private val full = ThemeSpec(
        id = "t-abc123", name = "Лагуна ночь", base = "lagoon", accent = 0x2FE0A8, bg = 0x071114, surface = 0x0D1C20,
        text = 0xEAF6F4, sub = 0x9FC4C0, border = 0x1E3A3A, railColor = 0x050B0C, highlight = 0xFFB224,
        corner = 18, chamfer = false, borders = ThemeSpec.Borders.HAIRLINE, glow = 0, weight = 1, caps = true, font = "condensed",
        rail = ThemeSpec.RailSpec(labels = false, style = ThemeSpec.RailStyle.PILL),
        header = ThemeSpec.HeaderSpec(compact = true, values = false),
        looks = mapOf("myTiles" to BoardLook(TileStyle.NEON, "b:petals", dim = 45), "homeTiles" to BoardLook(bg = "f:own_1.webp")),
    )

    @Test fun everythingComesBack() {
        assertEquals(full, ThemeSpec.parse(full.format()))
        val bare = ThemeSpec("t-x1", "Просто", "neon")
        assertEquals(bare, ThemeSpec.parse(bare.format()))
        assertFalse("defaults are left out", bare.format().contains("rail"))
    }

    @Test fun aLaterVersionsKeysArePassedByAndOutOfRangeIsHeld() {
        val s = """{"v":2,"id":"t-z9","n":"Новая","b":"neon","c":99,"g":5,"w":-7,"sparkle":true,"bd":"laser","f":"comic","rail":{"lb":false,"st":"orbit"},"looks":{"homeTiles":"v=1;t=ice","moon":"v=1"}}"""
        val t = ThemeSpec.parse(s)!!
        assertEquals("t-z9", t.id)
        assertEquals(ThemeSpec.CORNER_MAX, t.corner)
        assertEquals(1, t.glow)
        assertEquals(-1, t.weight)
        assertEquals(ThemeSpec.Borders.BASE, t.borders)
        assertEquals("", t.font)
        assertFalse(t.rail.labels)
        assertEquals(ThemeSpec.RailStyle.BASE, t.rail.style)
        assertEquals(setOf("homeTiles"), t.looks.keys)
        assertEquals(TileStyle.ICE, t.looks.getValue("homeTiles").tile)
    }

    @Test fun anUnknownBaseIsGraphiteAndNoIdIsNoTheme() {
        assertEquals("graphite", ThemeSpec.parse("""{"id":"t-q","n":"x","b":"vaporwave"}""")!!.base)
        assertNull(ThemeSpec.parse("""{"n":"no id","b":"neon"}"""))
        assertNull("a built-in id is not an own theme's", ThemeSpec.parse("""{"id":"neon","n":"x","b":"neon"}"""))
        assertNull(ThemeSpec.parse("not json"))
        assertNull(ThemeSpec.parse(""))
    }

    @Test fun ownIdsNeverMeetBuiltInOnes() {
        for (b in ThemeSpec.BASES) assertFalse(b, ThemeSpec.isOwnId(b))
        assertTrue(ThemeSpec.isOwnId(ThemeSpec.newId(1_734_567_890_123)))
        assertEquals(ThemeSpec.BASES, kg.forester.sg.ui.Palette.all.map { it.id })
    }

    @Test fun theNameIsOneCleanLine() {
        assertEquals("Моя тема", ThemeSpec.cleanName("   "))
        assertEquals("Ночь в городе", ThemeSpec.cleanName("  Ночь\n в   городе\u0007 "))
        assertEquals(ThemeSpec.NAME_MAX, ThemeSpec.cleanName("я".repeat(100)).length)
        assertEquals("Моя тема", ThemeSpec.parse("""{"id":"t-a","n":"","b":"neon"}""")!!.name)
    }

    @Test fun aPictureOfThisUnitStaysHome() {
        val p = full.portable()
        assertEquals(BoardLook.OWN_ELSEWHERE, p.looks.getValue("homeTiles").bg)
        assertEquals("b:petals", p.looks.getValue("myTiles").bg)
        assertEquals(setOf("own_1.webp"), full.files)
        assertEquals(BoardLook.OWN_ELSEWHERE, full.fromOutside().looks.getValue("homeTiles").bg)
    }

    @Test fun theListKeepsTwentyAndPassesByWhatIsNoTheme() {
        val many = (1..25).map { ThemeSpec("t-n$it", "Тема $it", "neon") }
        val text = ThemeStore.formatList(many)
        val back = ThemeStore.parseList(text)
        assertEquals(ThemeStore.MAX_OWN, back.size)
        assertEquals(many.take(20), back)
        val mixed = """[{"id":"t-a","n":"A","b":"neon"},{"n":"broken"},42,{"id":"t-a","n":"dup","b":"neon"}]"""
        assertEquals(listOf("A"), ThemeStore.parseList(mixed).map { it.name })
        assertTrue(ThemeStore.parseList("garbage").isEmpty())
        assertTrue(ThemeStore.parseList(null).isEmpty())
    }
}

package kg.forester.sg

import kg.forester.sg.data.ThumbTint
import kg.forester.sg.ui.AccentTheme
import kg.forester.sg.ui.Palette
import kg.forester.sg.ui.ThemeThumbs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** wip/d2-theme2 review: the built-in themes' pictures in the driver's hue. */
class D2Theme2ReviewThumbsTest {
    private fun src(path: String) = File("src/main/java/kg/forester/sg/$path").readText()

    // ---- the built-in pictures in the driver's hue

    private fun hue(argb: Int) = ThumbTint.hsv(argb)[0]

    @Test fun theVioletOfAPictureTakesTheDriversHue() {
        val violet = 0xFFA855F7.toInt()
        val green = 0xFF4ADE80.toInt()
        val blueSecond = 0xFF3B82F6.toInt()
        val grey = 0xFF8A8F98.toInt()
        val white = 0xFFFFFFFF.toInt()
        val amber = 0xFFF59E0B.toInt()
        // a glow: the violet half over a dark ground, a bit see-through
        val glow = 0x80562C7E
        val px = intArrayOf(violet, 0xFF8B5CF6.toInt(), blueSecond, grey, white, amber, glow.toInt())
        ThumbTint.remap(px, violet, green)
        assertTrue("violet → green: ${Integer.toHexString(px[0])}", abs(hue(px[0]) - hue(green)) < 2f)
        assertTrue(abs(hue(px[1]) - (hue(green) - (hue(violet) - hue(0xFF8B5CF6.toInt())))) < 3f)
        // the theme's own blue (the gradient's other end), grey, white, amber: as they were
        assertEquals(blueSecond, px[2]); assertEquals(grey, px[3]); assertEquals(white, px[4]); assertEquals(amber, px[5])
        // the glow turned too, its alpha kept
        assertEquals(0x80, px[6] ushr 24)
        assertTrue(abs(hue(px[6]) - hue(green)) < 4f)
        // the stock violet chosen: nothing to do
        val same = intArrayOf(violet, grey)
        ThumbTint.remap(same, violet, violet)
        assertArrayEquals(intArrayOf(violet, grey), same)
        // a grey hue of the driver's own: the violet goes grey
        val g = intArrayOf(violet)
        ThumbTint.remap(g, violet, 0xFF808080.toInt())
        assertTrue(ThumbTint.hsv(g[0])[1] < 0.05f)
    }

    @Test fun onlyTheThemesThatFollowTheHueAreTinted() {
        val green = AccentTheme.GREEN.theme
        // Графит, Неон, Светлая follow it; the others have their own accent, their picture is right as it is
        val followers = Palette.all.filter { ThemeThumbs.tint(it, green) != null }.map { it.id }.toSet()
        assertEquals(setOf("graphite", "neon", "light"), followers)
        Palette.all.forEach { assertNull(it.id, ThemeThumbs.tint(it, AccentTheme.VIOLET.theme)) }
        assertNotNull(ThemeThumbs.tint(Palette.GRAPHITE, AccentTheme.ORANGE.theme))
        // the sheet reads it with the hue and keys the picture by it
        val card = src("ui/ThemePicker.kt").substringAfter("internal fun ThemeThumbnail(").substringBefore("\n}\n")
        assertTrue(card.contains("remember(p, C.theme) { ThemeThumbs.tint(p, C.chosen) }"))
        assertTrue(card.contains("ThemeThumbs.load(ctx, p.id, tint, version)"))
        // memory short: the pictures read go with the backgrounds'
        assertTrue(src("ui/MemoryTrim.kt").contains("runCatching { ThemeThumbs.trim() }"))
    }

    @Test fun theCardsLookUpTouchesNoFile() {
        // own themes by the version the card read (store/copy/forget bump it and empty the cache): no file's time asked
        assertEquals("t-abc#3", ThemeThumbs.key("t-abc", null, 3))
        assertTrue(ThemeThumbs.key("t-abc", null, 3) != ThemeThumbs.key("t-abc", null, 4))
        // built-ins by their tint
        assertEquals("graphite", ThemeThumbs.key("graphite", null, 7))
        assertEquals("graphite~${0xFF00FF00.toInt()}", ThemeThumbs.key("graphite", 1 to 0xFF00FF00.toInt(), 7))
        // the main thread's look-up with no folder known yet: nothing, no disk
        assertNull(ThemeThumbs.cached("t-abc", null, 0))
        val keyFun = src("ui/ThemeThumbs.kt").substringAfter("internal fun key(").substringBefore("\n\n")
        assertTrue(keyFun, !keyFun.contains("file(") && !keyFun.contains("lastModified"))
    }
}

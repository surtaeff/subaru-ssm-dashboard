package kg.forester.sg

import kg.forester.sg.ui.AccentTheme
import kg.forester.sg.ui.Palette
import kg.forester.sg.ui.paletteSig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/d2-presets with wip/d2-theme and wip/d2-scene: the presets' pictures, keyed and drawn by the merged look. */
class PresetsThemeSceneTest {
    private val accent = AccentTheme.VIOLET.theme

    /** A preset's picture on disk is found by the look it was drawn in: d2-theme's own fields count in its key. */
    @Test fun thePicturesKeyFollowsTheThemesOwnFields() {
        val g = Palette.GRAPHITE
        assertEquals(paletteSig(g, accent), paletteSig(g.copy(), accent))
        assertNotEquals("compact header", paletteSig(g, accent), paletteSig(g.copy(headerCompact = !g.headerCompact), accent))
        assertNotEquals("the palette's own violet", paletteSig(g, accent), paletteSig(g.copy(violet = null), accent))
        assertNotEquals("solid accent (AccentButton)", paletteSig(g, accent), paletteSig(g.copy(solidAccent = !g.solidAccent), accent))
        assertNotEquals("another accent", paletteSig(g, accent), paletteSig(g, AccentTheme.entries.first { it != AccentTheme.VIOLET }.theme))
    }

    /** In a preset's picture the 3D card is the still car: no live 3D, 2GIS or turn hints started for a thumbnail. */
    @Test fun aPresetsPictureDrawsTheStillCarNotTheScene() {
        val home = File("src/main/java/kg/forester/sg/ui/HomeScreen.kt").readText()
        val car3d = home.substringAfter("\"car3d\" ->").substringBefore("kg.forester.sg.data.HomeLayout.ROAD")
        assertTrue(car3d, Regex("""if \(LocalFrozen\.current != null\) Panel\(.*LiveCar\(""").containsMatchIn(car3d))
        assertTrue(car3d, "else CarSceneTile(live, carScaleOf(st), m)" in car3d)
        // LiveCar itself turns to the still car in a picture
        assertTrue("LocalFrozen.current?.let { f -> FrozenCar(" in home)
    }
}

package kg.forester.sg

import kg.forester.sg.data.DayNight
import kg.forester.sg.data.DayNight.Mode
import kg.forester.sg.data.DayNight.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/** wip/d2-theme2 review: a theme picked or saved with «Днём и ночью» on. */
class D2Theme2ReviewPairTest {
    private fun src(path: String) = File("src/main/java/kg/forester/sg/$path").readText()

    private fun utc(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear(); set(y, m - 1, d, h, min)
    }.timeInMillis

    // ---- a theme picked or saved with the pair on

    @Test fun aLightThemeAtNightGoesToTheDayAndIsNotPutOn() {
        val c = DayNight.Config(on = true, day = "light", night = "graphite")
        assertEquals(DayNight.Config(on = true, day = "mint", night = "graphite") to false, c.chosen("mint", false, Phase.NIGHT))
        assertEquals(DayNight.Config(on = true, day = "light", night = "noir") to true, c.chosen("noir", true, Phase.NIGHT))
        assertEquals(DayNight.Config(on = true, day = "noir", night = "graphite") to true, c.chosen("noir", true, Phase.DAY))
        // off: put on, the pair as it was
        assertEquals(c.copy(on = false) to true, c.copy(on = false).chosen("mint", false, Phase.NIGHT))
    }

    @Test fun anOwnNightThemeEditedIntoALightOneLeavesTheNightToGraphite() {
        // before: by day it became the day's and stayed the night's too, a light theme put on at night
        val c = DayNight.Config(on = true, day = "light", night = "t-own1")
        val (byDay, onByDay) = c.chosen("t-own1", false, Phase.DAY)
        assertEquals(DayNight.Config(on = true, day = "t-own1", night = DayNight.DEFAULT_NIGHT), byDay)
        assertTrue(onByDay)
        val (atNight, onAtNight) = c.chosen("t-own1", false, Phase.NIGHT)
        assertEquals(DayNight.Config(on = true, day = "t-own1", night = DayNight.DEFAULT_NIGHT), atNight)
        assertFalse(onAtNight)
        // the pair off: the night slot put right all the same, for when it is turned on
        assertEquals(DayNight.DEFAULT_NIGHT, c.copy(on = false).chosen("t-own1", false, Phase.DAY).first.night)
        // still dark: nothing moves
        assertEquals("t-own1", c.chosen("t-own1", true, Phase.DAY).first.night)
        assertTrue(src("ui/DayNightUi.kt").substringAfter("fun chooseTheme(").substringBefore("\n}\n").contains("c.chosen(id, dark,"))
    }

    @Test fun aLightThemeSavedAtNightLeavesNoDraftOnTheScreen() {
        // before: chooseTheme put nothing on, the editor's palette (the light draft) stayed at night and the switch, seeing
        // the setting unchanged, never put the night's theme back
        val save = src("ui/ThemeEditor.kt").substringAfter("fun save(t: ThemeSpec)").substringBefore("\n    }\n")
        val restore = save.substringAfter("if (!chooseTheme(saved.id, isDark(ThemeBuild.build(saved))) { ThemeStore.apply(saved) }) {")
        assertTrue(save, restore.length < save.length)
        assertTrue(restore.contains("beforeLooks?.forEach { (b, l) -> BoardLooks.set(b, l) }"))
        assertTrue(restore.contains("putOn(kg.forester.sg.data.DayNightPrefs.get().night)"))
        assertTrue(restore.contains("C.applyPalette(Repo.settings.uiTheme)"))
        // before the session goes (its looks are read)
        assertTrue(restore.indexOf("beforeLooks") < restore.indexOf("session = null"))
    }
}

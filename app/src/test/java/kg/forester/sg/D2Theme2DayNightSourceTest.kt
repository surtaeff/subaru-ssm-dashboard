package kg.forester.sg

import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.BoardLooks
import kg.forester.sg.data.DayNight
import kg.forester.sg.data.DayNight.Mode
import kg.forester.sg.data.DayNight.Phase
import kg.forester.sg.data.DayNightPrefs
import kg.forester.sg.data.Repo
import kg.forester.sg.data.ThemeDraft
import kg.forester.sg.data.ThemeDrafts
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.ThemeStore
import kg.forester.sg.data.TileStyle
import kg.forester.sg.ui.C
import kg.forester.sg.ui.DayNightLive
import kg.forester.sg.ui.ThemeBuild
import kg.forester.sg.ui.ThemeEditor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** wip/d2-theme2 review, round 2: «Авто» by the sun unless the driver picks the unit's night mode (dipped beams by day). */
class D2Theme2DayNightSourceTest {
    @Before fun setUp() = ThemeTestSettings.fresh()
    @After fun tearDown() = ThemeTestSettings.done()

    private val home = "homeTiles"
    private val petals = BoardLook(TileStyle.CLASSIC, "b:petals")

    private fun utc(y: Int, m: Int, d: Int, h: Int): Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear(); set(y, m - 1, d, h, 0)
    }.timeInMillis


    // ---- «Авто» goes by the sun unless the driver picks the unit's night mode

    @Test fun autoGoesByTheSunUnlessTheUnitIsChosen() {
        val noon = utc(2026, 10, 1, 7) // Бишкек
        val seen = noon - 3_600_000L // the unit changed its night mode an hour ago: trusted
        // the dipped beam on by day: the unit says night
        val byDefault = DayNight.Engine()
        assertEquals(Phase.DAY, byDefault.step(DayNight.Config(on = true), 0, noon, 6 * 3_600_000, true, seen, 42.87, 74.59))
        assertEquals(DayNight.Source.SUN, byDefault.source)
        val unit = DayNight.Engine()
        assertEquals(Phase.NIGHT, unit.step(DayNight.Config(on = true, unit = true), 0, noon, 6 * 3_600_000, true, seen, 42.87, 74.59))
        assertEquals(DayNight.Source.SYSTEM, unit.source)
        // chosen, but never seen to change: the sun, until it is
        val stuck = DayNight.Engine()
        assertEquals(Phase.DAY, stuck.step(DayNight.Config(on = true, unit = true), 0, noon, 6 * 3_600_000, true, 0L, 42.87, 74.59))
        assertEquals(DayNight.Source.SUN, stuck.source)
    }

    @Test fun theSourceIsKeptAndTheSunIsTheDefault() {
        assertFalse(DayNight.Config().unit)
        assertFalse(DayNight.Config.parse("""{"on":true,"d":"light","n":"graphite","m":"auto"}""").unit)
        assertFalse(DayNight.Config(on = true).format().contains("\"u\""))
        DayNightPrefs.set(DayNight.Config(on = true, unit = true))
        ThemeTestSettings.restart()
        assertTrue(DayNightPrefs.get().unit)
        assertTrue(DayNightPrefs.get().on)
    }
}

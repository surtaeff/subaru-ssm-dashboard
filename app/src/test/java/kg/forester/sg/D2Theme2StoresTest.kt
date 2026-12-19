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

/**
 * wip/d2-theme2 review, round 2: a theme saved or deleted with «Днём и ночью» on, run for real over a map of settings
 * (ThemeTestSettings), not read as source text.
 */
class D2Theme2StoresTest {
    @Before fun setUp() = ThemeTestSettings.fresh()
    @After fun tearDown() = ThemeTestSettings.done()

    private val home = "homeTiles"
    private val petals = BoardLook(TileStyle.CLASSIC, "b:petals")

    private fun utc(y: Int, m: Int, d: Int, h: Int): Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear(); set(y, m - 1, d, h, 0)
    }.timeInMillis


    // ---- saved with the pair on

    @Test fun aLightThemeSavedAtNightLeavesTheNightOn() {
        Repo.settings.uiTheme = "graphite"
        DayNightPrefs.set(DayNight.Config(on = true, day = "light", night = "graphite"))
        DayNightLive.phase = Phase.NIGHT
        ThemeEditor.open(ThemeSpec(ThemeSpec.newId(), "Дневная", "light"), isNew = true)
        // the editor shows its draft: the palette and a picture on Главная
        val draft = ThemeEditor.session!!.start.let { it.copy(looks = it.looks + (home to petals)) }
        C.applyPalette(ThemeBuild.build(draft))
        BoardLooks.set(home, petals)
        val saved = ThemeEditor.save(draft)!!
        assertNull(ThemeEditor.session)
        assertTrue(ThemeStore.own().any { it.id == saved.id })
        // the day's now; the night stays dark and on
        assertEquals(DayNight.Config(on = true, day = saved.id, night = "graphite"), DayNightPrefs.get())
        assertEquals("graphite", Repo.settings.uiTheme)
        // before the fix these stayed the light draft's
        assertEquals("graphite", C.palette.id)
        assertEquals(BoardLook(), BoardLooks.get(home))
        assertNull(ThemeDrafts.get())
    }

    @Test fun aDarkThemeSavedByDayBecomesTheDaysAndGoesOn() {
        Repo.settings.uiTheme = "light"
        DayNightPrefs.set(DayNight.Config(on = true, day = "light", night = "graphite"))
        DayNightLive.phase = Phase.DAY
        ThemeEditor.open(ThemeSpec(ThemeSpec.newId(), "Тёмная", "noir"), isNew = true)
        val saved = ThemeEditor.save(ThemeEditor.session!!.start)!!
        assertEquals(saved.id, DayNightPrefs.get().day)
        assertEquals(saved.id, Repo.settings.uiTheme)
        assertEquals(saved.id, C.palette.id)
    }

    @Test fun theNightThemeEditedIntoALightOneLeavesTheNight() {
        val own = ThemeStore.saveNew(ThemeSpec(ThemeSpec.newId(), "Моя ночь", "noir"))!!
        ThemeStore.apply(own)
        DayNightPrefs.set(DayNight.Config(on = true, day = "light", night = own.id))
        DayNightLive.phase = Phase.DAY
        ThemeEditor.open(own, isNew = false)
        ThemeEditor.save(own.copy(base = "light"))!!
        assertEquals(DayNight.Config(on = true, day = own.id, night = DayNight.DEFAULT_NIGHT), DayNightPrefs.get())
    }

    // ---- deleted while the pair names it

    @Test fun aDeletedThemeLeavesItsBaseInThePairDarkAtNight() {
        val dark = ThemeStore.saveNew(ThemeSpec(ThemeSpec.newId(), "Тёмная", "noir").copy(id = ThemeSpec.newId()))!!
        val light = ThemeStore.saveNew(ThemeSpec(ThemeSpec.newId(), "Светлая моя", "mint"))!!
        ThemeStore.apply(dark)
        DayNightPrefs.set(DayNight.Config(on = true, day = light.id, night = dark.id))
        ThemeStore.delete(dark.id)
        assertEquals(DayNight.Config(on = true, day = light.id, night = dark.base), DayNightPrefs.get())
        assertEquals(dark.base, Repo.settings.uiTheme)
        ThemeStore.delete(light.id)
        assertEquals(light.base, DayNightPrefs.get().day)
        // a light theme in the night slot (a code edited by hand): its light base is not the night's, Графит is
        val odd = ThemeStore.saveNew(ThemeSpec(ThemeSpec.newId(), "Странная", "mint"))!!
        DayNightPrefs.set(DayNight.Config(on = true, day = "light", night = odd.id))
        ThemeStore.delete(odd.id)
        assertEquals(DayNight.DEFAULT_NIGHT, DayNightPrefs.get().night)
        assertTrue(ThemeStore.own().isEmpty())
        ThemeTestSettings.restart()
        assertTrue(ThemeStore.own().isEmpty())
        assertEquals(DayNight.DEFAULT_NIGHT, DayNightPrefs.get().night)
    }

    @Test fun theDriversModeIsKept() {
        // the driver's own pick through the stores: kept over a restart
        DayNightPrefs.set(DayNight.Config(on = true, mode = Mode.NIGHT))
        ThemeTestSettings.restart()
        assertEquals(Mode.NIGHT, DayNightPrefs.get().mode)
    }
}

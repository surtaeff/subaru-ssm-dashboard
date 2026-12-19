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

/** wip/d2-theme2 review, round 2: an unsaved theme survives the process and is never let go unasked (real stores). */
class D2Theme2EditorAskTest {
    @Before fun setUp() = ThemeTestSettings.fresh()
    @After fun tearDown() = ThemeTestSettings.done()

    private val home = "homeTiles"
    private val petals = BoardLook(TileStyle.CLASSIC, "b:petals")

    private fun utc(y: Int, m: Int, d: Int, h: Int): Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear(); set(y, m - 1, d, h, 0)
    }.timeInMillis


    // ---- an unsaved theme is never let go unasked

    /** What an app closed under the editor leaves: its draft, and the picture it put on Главная, written the usual way. */
    private fun leaveADraft(): ThemeDraft {
        assertTrue(ThemeEditor.open(ThemeSpec(ThemeSpec.newId(), "Закат", "graphite"), isNew = true))
        val s = ThemeEditor.session!!
        val d = s.draftOf(s.start.copy(accent = 0xFF8800, looks = s.start.looks + (home to petals)), "Закат", System.currentTimeMillis())
        ThemeEditor.cancel()
        BoardLooks.set(home, petals)
        ThemeDrafts.write(d)
        // the process gone and back
        ThemeTestSettings.restart()
        assertNull(ThemeEditor.session)
        return d
    }

    @Test fun theDraftSurvivesTheProcessAndComesBackAsItWas() {
        val d = leaveADraft()
        assertEquals(d, ThemeDrafts.get())
        ThemeEditor.resume(ThemeDrafts.get()!!)
        val s = ThemeEditor.session!!
        assertEquals(d.spec, s.draft)
        assertEquals("Закат", s.name)
        assertTrue(s.isNew)
        // left without saving: the picture the draft put on Главная goes, the draft too
        ThemeEditor.cancel()
        assertEquals(BoardLook(), BoardLooks.get(home))
        assertNull(ThemeDrafts.get())
        ThemeTestSettings.restart()
        assertNull(ThemeDrafts.get())
    }

    @Test fun openingAnotherThemeAsksAndCancelKeepsTheDraft() {
        val d = leaveADraft()
        val other = ThemeSpec(ThemeSpec.newId(), "Другая", "light")
        assertFalse(ThemeEditor.open(other, isNew = true))
        assertNull(ThemeEditor.session)
        assertEquals(other, ThemeEditor.pending!!.spec)
        // before: the draft was gone here, and the picture it left on Главная with it
        assertEquals(d, ThemeDrafts.get())
        assertEquals(petals, BoardLooks.get(home))
        ThemeEditor.cancelOpen()
        assertNull(ThemeEditor.pending)
        assertNull(ThemeEditor.session)
        assertEquals(d, ThemeDrafts.get())
    }

    @Test fun openingAnotherThemeCanGoOnWithTheDraft() {
        val d = leaveADraft()
        assertFalse(ThemeEditor.open(ThemeSpec(ThemeSpec.newId(), "Другая", "light"), isNew = true))
        ThemeEditor.keepDraft()
        assertNull(ThemeEditor.pending)
        assertEquals(d.spec, ThemeEditor.session!!.draft)
    }

    @Test fun openingAnotherThemeCanLetTheDraftGo() {
        leaveADraft()
        val other = ThemeSpec(ThemeSpec.newId(), "Другая", "light")
        assertFalse(ThemeEditor.open(other, isNew = true))
        ThemeEditor.discardDraft()
        assertNull(ThemeEditor.pending)
        assertNull(ThemeDrafts.get())
        // the draft's picture taken off Главная before the new theme took the screens as they are
        assertEquals(BoardLook(), BoardLooks.get(home))
        assertEquals("Другая", ThemeEditor.session!!.start.name)
        assertEquals(BoardLook(), ThemeEditor.session!!.beforeLooks[home])
    }

    @Test fun withNoDraftTheEditorOpensAtOnce() {
        assertTrue(ThemeEditor.open(ThemeSpec(ThemeSpec.newId(), "Ночная", "noir"), isNew = true))
        assertNotNull(ThemeEditor.session)
        assertNull(ThemeEditor.pending)
    }
}

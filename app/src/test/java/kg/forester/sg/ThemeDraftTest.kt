package kg.forester.sg

import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.ThemeDraft
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.TileStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review #20: an unsaved theme survives the app being closed under the editor. */
class ThemeDraftTest {
    private val start = ThemeSpec("t-k1", "Моя тема", "graphite", looks = mapOf("homeTiles" to BoardLook(), "myTiles" to BoardLook()))
    private val edited = start.copy(accent = 0xFF8800, corner = 20, looks = mapOf("homeTiles" to BoardLook(bg = "f:own_7.webp"), "myTiles" to BoardLook()))
    private val draft = ThemeDraft(
        edited, "Закат", isNew = true, start = start, before = "lagoon",
        beforeLooks = mapOf("homeTiles" to BoardLook(TileStyle.NEON), "myTiles" to BoardLook()), savedAt = 1_000_000L,
    )

    @Test fun comesBackWhole() {
        assertEquals(draft, ThemeDraft.parse(draft.format(), now = 1_000_000L + 60_000L))
    }

    @Test fun nothingBrokenOrOldIsOffered() {
        assertNull(ThemeDraft.parse(null))
        assertNull(ThemeDraft.parse(""))
        assertNull(ThemeDraft.parse("{не json"))
        assertNull("no theme in it", ThemeDraft.parse("""{"v":1,"n":"x","at":5}""", now = 6))
        assertNull("a fortnight and more", ThemeDraft.parse(draft.format(), now = 1_000_000L + ThemeDraft.MAX_AGE_MS + 1))
    }

    @Test fun aDraftOfAnOlderBuildWithoutItsStartGoesOnFromItself() {
        val o = org.json.JSONObject(draft.format()).apply { remove("s") }
        val back = ThemeDraft.parse(o.toString(), now = 1_000_001L)!!
        assertEquals(edited, back.start)
    }

    @Test fun onlyTheScreensStillShowingTheDraftGoBack() {
        // Главная shows the picture picked in «Фон» (kept the usual way): back to what it had before the editor
        val current = mapOf("homeTiles" to BoardLook(bg = "f:own_7.webp"), "myTiles" to BoardLook())
        assertEquals(mapOf("homeTiles" to BoardLook(TileStyle.NEON)), draft.looksToRestore(current))
        // changed by the driver since: theirs, it stays
        val changed = mapOf("homeTiles" to BoardLook(TileStyle.CLASSIC, "b:petals"), "myTiles" to BoardLook())
        assertTrue(draft.looksToRestore(changed).isEmpty())
        // as before already: nothing to do
        assertTrue(draft.looksToRestore(draft.beforeLooks).isEmpty())
    }

    @Test fun aNameIsCleanedOnTheWayBack() {
        val o = org.json.JSONObject(draft.format()).apply { put("n", "  Длинное    имя  ") }
        assertEquals("Длинное имя", ThemeDraft.parse(o.toString(), now = 1_000_001L)!!.name)
    }

    private fun src(path: String) = java.io.File("src/main/java/kg/forester/sg/$path").readText()

    @Test fun theEditorKeepsItsDraftAndLetsItGo() {
        val e = src("ui/ThemeEditor.kt")
        val page = e.substringAfter("fun ThemeEditorPage(")
        // written a moment after the last change, only while there are changes, and never after the session is gone
        assertTrue(page.contains("LaunchedEffect(draft, name)"))
        assertTrue(page.contains("delay(ThemeEditor.DRAFT_WRITE_MS)"))
        assertTrue(page.contains("if (ThemeEditor.session !== session) return@LaunchedEffect"))
        // saved or left: no draft
        assertTrue(e.substringAfter("fun cancel()").substringBefore("\n    }").contains("ThemeDrafts.clear()"))
        assertTrue(e.substringAfter("fun save(t: ThemeSpec)").substringBefore("\n    }").contains("ThemeDrafts.clear()"))
        // a new theme is saved without going over another
        assertTrue(e.substringAfter("fun save(t: ThemeSpec)").substringBefore("\n    }").contains("ThemeStore.saveNew(named)"))
        // the editor opened afresh lets an old draft go first
        assertTrue(e.substringAfter("fun open(spec: ThemeSpec, isNew: Boolean)").substringBefore("\n    }").contains("ThemeDrafts.discard()"))
    }

    @Test fun theDraftIsOfferedBack() {
        assertTrue(src("MainActivity.kt").substringAfter("fun App()").contains("ThemeDraftPrompt()"))
        assertTrue(src("ui/ThemePicker.kt").contains("ThemeDraftRow(onEditor)"))
        val prompt = src("ui/ThemeDraftUi.kt").substringAfter("fun ThemeDraftPrompt()").substringBefore("\n}\n")
        // a question: parked only, once a start
        assertTrue(prompt.contains("if (moving) return"))
        assertTrue(prompt.contains("DraftOffer.asked"))
        // its pictures are not cleaned away while it waits
        assertTrue(src("ui/Wallpapers.kt").substringAfter("fun prune(").contains("ThemeDrafts.KEY"))
    }
}

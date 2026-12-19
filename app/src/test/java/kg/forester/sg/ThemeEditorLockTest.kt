package kg.forester.sg

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The review of wip/d2-theme: the editor is for a parked car (design-v2 B3) — moving, every control of the page rests,
 * the close alone works — and the ECU's samples don't recompose the page.
 */
class ThemeEditorLockTest {
    private val e = File("src/main/java/kg/forester/sg/ui/ThemeEditor.kt").readText()

    @Test fun aSampleDoesNotRecomposeThePage() {
        val page = e.substringAfter("fun ThemeEditorPage(").substringBefore("\n}\n")
        assertFalse("read in the composition, every sample recomposes the editor", page.contains("Repo.live.collectAsState().value"))
        assertTrue(page.contains("val moving by remember { derivedStateOf {"))
    }

    @Test fun movingOnlyTheCloseWorksInTheTopBar() {
        val bar = e.substringAfter("private fun EditorBar(").substringBefore("\n}\n")
        assertTrue(bar.contains("singleLine = true, enabled = !moving"))
        assertTrue(bar.contains("enabled = canUndo && !moving"))
        assertTrue(bar.contains("enabled = canRedo && !moving"))
        for (b in listOf("\"Сбросить\"", "\"Поделиться\"", "\"Сохранить\"")) {
            val line = bar.lines().first { it.contains("PageButton($b") }
            assertTrue(line, line.contains("enabled = !moving"))
        }
        assertFalse(bar.lines().first { it.contains("\"Закрыть\"") }.contains("moving"))
    }
}

package kg.forester.sg

import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.ThemeStore
import kg.forester.sg.data.BoardLook
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The review of wip/d2-theme: the pictures of the driver's own themes, and the one a board had before the editor, are kept.
 */
class ThemeKeepsTest {
    @Test fun theBackgroundsOfOwnThemesAreNotCleanedAway() {
        val w = File("src/main/java/kg/forester/sg/ui/Wallpapers.kt").readText()
        val prune = w.substringAfter("fun prune(ctx: Context)").substringBefore("\n    }")
        assertTrue("own themes keep their pictures: $prune", prune.contains("ThemeStore.KEY"))
        // and the stored list names the picture as it is (prune looks for the file's name in the text)
        val t = ThemeSpec("t-p", "С картинкой", "graphite", looks = mapOf("homeTiles" to BoardLook(bg = BoardLook.FILE + "bg-1a2b3c.webp")))
        assertTrue(ThemeStore.formatList(listOf(t)).contains("bg-1a2b3c.webp"))
    }

    @Test fun aPicturePickedInTheEditorDoesNotCostTheOneBefore() {
        // the board's picture before the editor lives only in the session (beforeLooks) once a new one is picked in «Фон»;
        // «✕» or undo put it back, so nothing is cleaned while the editor is open
        val w = File("src/main/java/kg/forester/sg/ui/Wallpapers.kt").readText()
        val prune = w.substringAfter("fun prune(ctx: Context) {").substringBefore("\n    }")
        assertTrue(prune, prune.trimStart().startsWith("// the theme editor open") && prune.contains("if (ThemeEditor.session != null) return"))
        val e = File("src/main/java/kg/forester/sg/ui/ThemeEditor.kt").readText()
        assertTrue("cancel puts the looks from before back", e.contains("s.beforeLooks.forEach { (b, l) -> BoardLooks.set(b, l) }"))
    }
}

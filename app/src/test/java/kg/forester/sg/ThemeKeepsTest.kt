package kg.forester.sg

import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.ThemeStore
import kg.forester.sg.data.BoardLook
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The review of wip/d2-theme: the pictures of the driver's own themes are kept.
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
}

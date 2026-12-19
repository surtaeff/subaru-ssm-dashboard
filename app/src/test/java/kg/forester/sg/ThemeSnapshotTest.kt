package kg.forester.sg

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** design-v2 B5: on a weak unit the theme editor's preview is a still of itself, taken 250 ms after the last change. */
class ThemeSnapshotTest {
    private val e = File("src/main/java/kg/forester/sg/ui/ThemeEditor.kt").readText()

    @Test fun aWeakUnitGetsTheStill() {
        val frame = e.substringAfter("private fun PreviewFrame(").substringBefore("\n}\n")
        assertTrue(frame.contains("if (C.flat) SnapshotBox(snapshot to screen, layer) { preview(screen) }"))
        // the still follows the draft, the compare press and the screen shown
        assertTrue(e.contains("snapshot = Triple(palette, draft.looks, comparing)"))
        assertTrue(e.contains("private const val SNAPSHOT_MS = 250L"))
    }

    @Test fun theStillIsTakenAfterTheLastChangeAndTheLiveOneLetGo() {
        val box = e.substringAfter("private fun SnapshotBox(").substringBefore("\n}\n")
        // restarted by every change: the wait starts again
        assertTrue(box.contains("LaunchedEffect(key)"))
        assertTrue(box.contains("delay(SNAPSHOT_MS)"))
        assertTrue(box.contains("layer.toImageBitmap()"))
        // the live preview only while there is no still
        assertTrue(box.contains("if (live || still == null)"))
        // an empty read (old Androids) keeps it live
        assertTrue(box.contains("if (kind != kg.forester.sg.data.ThumbBlank.Kind.CLEAR) { shot = img; live = false }"))
    }
}

package kg.forester.sg

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The theme sheet's sketch, drawn where a theme has no picture (ThemeThumbs; d2-theme2 item 8 and its follow-up): it shows
 * what a theme changes in the layout, the rail's width and plates, the header or its absence.
 */
class ThemeSketchTest {
    private val sheet = File("src/main/java/kg/forester/sg/ui/ThemePicker.kt").readText()
    private val sketch = sheet.substringAfter("internal fun ThemeSketch(").substringBefore("\n}\n")

    @Test fun theSketchFollowsTheLayoutOptions() {
        assertTrue(sketch.contains("p.railScale"))
        assertTrue(sketch.contains("p.railLabels"))
        assertTrue(sketch.contains("p.railPlates"))
        assertTrue(sketch.contains("p.headerHidden"))
    }

    @Test fun itStaysADrawingNotARender() {
        // one Canvas, no board composed off the screen per card
        assertTrue(sketch.contains("Canvas("))
        assertFalse(sketch.contains("ThumbJob"))
        assertFalse(sketch.contains("BoardPreview"))
    }
}

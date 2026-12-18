package kg.forester.sg

import kg.forester.sg.ui.Wallpapers
import org.junit.Assert.assertEquals
import org.junit.Test

/** A screen's picture is kept at the size that covers the screen, not at the size it was decoded at. */
class WallpaperSizeTest {
    @Test fun coversTheScreenAndNoMore() {
        // a 1920×1080 picture on a 1280×720 screen: two thirds, 3.7 MB instead of 8.3
        assertEquals(2f / 3f, Wallpapers.coverScale(1920, 1080, 1280, 720), 1e-4f)
        // a tall picture on a wide screen: the width decides, the height is cut
        assertEquals(1280f / 1500f, Wallpapers.coverScale(1500, 2000, 1280, 720), 1e-4f)
        // never made bigger
        assertEquals(1f, Wallpapers.coverScale(800, 450, 1280, 720), 0f)
        assertEquals(1f, Wallpapers.coverScale(0, 0, 1280, 720), 0f)
    }
}

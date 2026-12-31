package kg.forester.sg

import kg.forester.sg.ui.boardFit
import kg.forester.sg.ui.boardOf
import kg.forester.sg.ui.boardPinched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The board of «Датчики» over the whole screen: every ticked parameter seen at once, as large as that lets it be. */
class Beta49BoardTest {
    private val w = 1130f; private val h = 560f
    private fun fit(n: Int, w: Float = this.w, h: Float = this.h) = boardFit(n, w, h, 190f, 95f, 8f)

    @Test fun nineTilesFillTheScreen() {
        val f = fit(9)
        assertEquals(3, f.across); assertEquals(3, f.down)
        assertTrue("larger than on half of the screen: ${f.scale}", f.scale > 1.8f)
    }

    @Test fun nothingIsCutOffWhateverTheirNumber() {
        for (screen in listOf(1130f to 560f, 1130f to 380f, 960f to 620f, 500f to 900f)) for (n in 1..60) {
            val f = fit(n, screen.first, screen.second)
            assertTrue("$n across", f.across * 190f * f.scale + 8f * (f.across - 1) <= screen.first + 0.5f)
            if (f.down == 0) { assertEquals("scrolls at the usual size", 1f, f.scale, 0f); continue }
            assertTrue("$n all of them", f.across * f.down >= n)
            assertTrue("$n down", f.down * 95f * f.scale + 8f * (f.down - 1) <= screen.second + 0.5f)
        }
    }

    @Test fun moreThanFitScrollAtTheUsualSize() {
        val f = fit(60)
        assertEquals(0, f.down); assertEquals(5, f.across)
    }

    @Test fun oneIsNotBlownUpWithoutEnd() {
        assertEquals(3f, fit(1).scale, 0f)
        assertEquals("a window narrower than a tile", 1, fit(3, w = 150f).across)
    }

    @Test fun aPinchChangesTheSizeAndTheColumnsFollow() {
        assertEquals(5, boardOf(1f, w, 190f, 8f).across)
        assertEquals(8, boardOf(0.68f, w, 190f, 8f).across)
        assertEquals(2, boardOf(2.5f, w, 190f, 8f).across)
        assertEquals("one is always there", 1, boardOf(3f, 300f, 190f, 8f).across)
        assertEquals(1.2f, boardPinched(1f, 1.2f), 1e-4f)
        // not to a dot and not past one value on the screen
        assertEquals(0.6f, boardPinched(0.65f, 0.5f), 0f)
        assertEquals(3f, boardPinched(2.8f, 1.5f), 0f)
    }
}

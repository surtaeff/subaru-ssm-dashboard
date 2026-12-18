package kg.forester.sg

import kg.forester.sg.data.BoxBlur
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The background's softening: a running box sum, done once on a small copy. */
class BoxBlurTest {
    private fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test fun anEvenColourStaysAsItIs() {
        val c = argb(255, 200, 30, 90)
        val px = IntArray(12 * 7) { c }
        BoxBlur.blur(px, 12, 7, 2)
        assertArrayEquals(IntArray(12 * 7) { c }, px)
    }

    @Test fun aBrightDotSpreadsEvenlyRoundItself() {
        val w = 9
        val h = 9
        val px = IntArray(w * h) { argb(255, 0, 0, 0) }
        px[4 * w + 4] = argb(255, 250, 250, 250)
        BoxBlur.blur(px, w, h, 1)
        fun red(x: Int, y: Int) = (px[y * w + x] shr 16) and 0xFF
        // 250 over a 3×3 box: about 27 in each of the nine, nothing outside
        for (y in 3..5) for (x in 3..5) assertTrue("$x,$y: ${red(x, y)}", red(x, y) in 26..28)
        assertEquals(0, red(1, 1))
        assertEquals(0, red(7, 4))
        // alpha is kept
        assertEquals(255, px[0] ushr 24)
    }

    @Test fun badSizesAreLeftAlone() {
        val px = intArrayOf(1, 2, 3)
        BoxBlur.blur(px, 2, 2, 1)
        assertArrayEquals(intArrayOf(1, 2, 3), px)
        BoxBlur.blur(px, 3, 1, 0)
        assertArrayEquals(intArrayOf(1, 2, 3), px)
    }
}

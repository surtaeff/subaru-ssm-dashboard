package kg.forester.sg

import kg.forester.sg.ui.CarouselGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarouselGestureTest {
    private fun gesture() = CarouselGesture(claimPx = 28f, goPx = 110f)

    /** [n] moves of ([x], [y]); what the last one answered. */
    private fun CarouselGesture.drag(n: Int, x: Float, y: Float = 0f, consumed: Boolean = false, fingers: Int = 1): Boolean {
        var ours = false
        repeat(n) { ours = move(x, y, consumed, fingers) }
        return ours
    }

    @Test fun leftIsTheNextScreenAndRightThePrevious() {
        assertEquals(1, gesture().apply { drag(12, -10f) }.up())
        assertEquals(-1, gesture().apply { drag(12, 10f) }.up())
    }

    @Test fun nothingIsTakenBeforeTheClaimAndEverythingAfter() {
        val g = gesture()
        assertFalse(g.drag(2, -14f))
        assertTrue("past 28", g.drag(1, -1f))
        assertTrue(g.drag(1, -1f))
        assertTrue(g.claimed)
    }

    @Test fun aTapIsNeverTaken() {
        val g = gesture()
        assertFalse(g.drag(3, 2f, 1f))
        assertFalse(g.claimed)
        assertEquals(0, g.up())
    }

    @Test fun aChildsMoveBeforeTheClaimKeepsTheGestureForTheChild() {
        val g = gesture()
        g.drag(2, -10f)
        assertFalse(g.move(-10f, 0f, consumed = true, fingers = 1))
        assertFalse(g.drag(20, -10f))
        assertEquals(0, g.up())
    }

    @Test fun aSliderTakingAFastFirstMoveKeepsIt() {
        val g = gesture()
        assertFalse(g.move(-200f, 0f, consumed = true, fingers = 1))
        assertEquals(0, g.up())
    }

    @Test fun consumedAfterTheClaimChangesNothing() {
        val g = gesture()
        g.drag(4, -10f)
        assertTrue(g.drag(10, -10f, consumed = true))
        assertEquals(1, g.up())
    }

    @Test fun aClaimedButShortSwipeOpensNothing() {
        val g = gesture()
        assertTrue(g.drag(6, -10f))
        assertEquals(0, g.up())
    }

    @Test fun swipedBackBeforeTheReleaseStays() {
        val g = gesture()
        g.drag(15, -10f)
        assertTrue(g.drag(10, 10f))
        assertEquals(0, g.up())
    }

    @Test fun twoFingersAreNotASwipe() {
        val g = gesture()
        g.drag(15, -10f)
        assertFalse(g.move(-10f, 0f, consumed = false, fingers = 2))
        assertFalse(g.drag(15, -10f))
        assertEquals(0, g.up())
    }

    @Test fun upAndDownOrSlantedIsAScroll() {
        val down = gesture()
        down.drag(5, 0f, 10f)
        assertFalse("a scroll that turns sideways is still a scroll", down.drag(30, 10f))
        assertEquals(0, down.up())
        assertEquals(0, gesture().apply { drag(20, 10f, 8f) }.up())
    }

    @Test fun theLastStepOfTheReleaseCounts() {
        assertEquals(1, gesture().apply { drag(10, -10f) }.up(-20f, 0f))
        assertEquals("never claimed: the child has had its tap", 0, gesture().apply { drag(1, -10f) }.up(-200f, 0f))
    }
}

package kg.forester.sg

import kg.forester.sg.ui.TapCheck
import kg.forester.sg.ui.TapCheck.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A preset's card is tried on by a tap and nothing else: judged by the touch's own event times, so a main thread busy
 * drawing a picture (which hands the whole touch over late, at once) turns neither a hold nor a scroll into a try-on.
 */
class TapCheckTest {
    private val slop = 8f
    private val long = 400L
    private fun of(down: Long, up: Long, moved: Float = 0f, scrolling: Boolean = false) = TapCheck.of(down, up, moved, slop, long, scrolling)

    @Test fun aQuickTouchInPlaceIsATap() {
        assertEquals(Kind.TAP, of(1000, 1090))
        assertEquals(Kind.TAP, of(1000, 1399, moved = 7.9f))
    }

    @Test fun aHoldIsALongPressEvenWhenHandedOverLate() {
        // down and up handled together after a stall: the events still say 600 ms apart
        assertEquals(Kind.LONG, of(1000, 1600))
        assertEquals(Kind.LONG, of(1000, 1400))
    }

    @Test fun aDragOrAMovingListIsNothing() {
        assertEquals(Kind.NONE, of(1000, 1300, moved = 120f))
        assertEquals(Kind.NONE, of(1000, 1700, moved = 9f))
        // a touch that stops a fling, or let go while the list moves
        assertEquals(Kind.NONE, of(1000, 1080, scrolling = true))
    }

    @Test fun noDownOrAnUpBeforeItIsNothing() {
        assertEquals(Kind.NONE, of(0, 1080))
        assertEquals(Kind.NONE, of(1000, 900))
    }
}

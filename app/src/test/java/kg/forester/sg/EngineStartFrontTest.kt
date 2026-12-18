package kg.forester.sg

import kg.forester.sg.service.EngineStartFront
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineStartFrontTest {
    /** Samples every 100 ms from [from] to [to] at [rpm]; the times the app was to be brought up. */
    private fun EngineStartFront.drive(from: Long, to: Long, rpm: Int?, onScreen: Boolean = false): List<Long> =
        (from until to step 100).filter { sample(rpm, it, onScreen) }

    @Test fun opensOnceWhenTheEngineHasRunTwoSeconds() {
        val f = EngineStartFront()
        f.arm(0)
        assertEquals(emptyList<Long>(), f.drive(0, 5_000, 0))
        // 400 is not running yet; 800 from 6 s: up at 8 s, once
        assertEquals(emptyList<Long>(), f.drive(5_000, 6_000, 400))
        assertEquals(listOf(8_000L), f.drive(6_000, 30_000, 800))
    }

    @Test fun aRemoteStartsDarkCrankingRearmsIt() {
        val f = EngineStartFront()
        f.arm(0)                 // ACC on: the unit boots
        f.drive(0, 3_000, 0)
        f.arm(20_000)            // the starter cut ACC, the unit slept and woke again
        assertEquals(listOf(42_000L), f.drive(40_000, 50_000, 750))
    }

    @Test fun aShortBlipIsNoStart() {
        val f = EngineStartFront()
        f.arm(0)
        assertEquals(emptyList<Long>(), f.drive(1_000, 2_500, 900))
        assertEquals(emptyList<Long>(), f.drive(2_500, 3_000, 0))
        assertEquals(listOf(5_000L), f.drive(3_000, 8_000, 900))
    }

    @Test fun theAppInFrontOrLeftForAnotherStaysAsItIs() {
        val inFront = EngineStartFront()
        inFront.arm(0)
        assertEquals(emptyList<Long>(), inFront.drive(0, 10_000, 800, onScreen = true))
        // decided for this wake: going to another app later doesn't bring it back
        assertEquals(emptyList<Long>(), inFront.drive(10_000, 20_000, 800))

        val nav = EngineStartFront()
        nav.arm(0)
        nav.userLeft()
        assertEquals(emptyList<Long>(), nav.drive(0, 10_000, 800))
        // the next wake starts afresh
        nav.arm(60_000)
        assertEquals(listOf(62_000L), nav.drive(60_000, 70_000, 800))
    }

    @Test fun onlySoonAfterTheWakeAndOncePerIgnition() {
        val late = EngineStartFront()
        late.arm(0)
        assertTrue(late.drive(6 * 60_000L, 6 * 60_000L + 5_000, 800).isEmpty())

        val stall = EngineStartFront()
        stall.arm(0)
        assertEquals(1, stall.drive(0, 5_000, 800).size)
        // stalled and restarted with the same ignition: nothing more
        stall.drive(5_000, 8_000, 0)
        assertTrue(stall.drive(8_000, 20_000, 800).isEmpty())
    }

    @Test fun notArmedNothingHappens() {
        val f = EngineStartFront()
        assertFalse(f.drive(0, 10_000, 800).isNotEmpty())
        assertFalse(f.sample(null, 20_000, false))
    }
}

package kg.forester.sg

import kg.forester.sg.service.Demo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The demo drives as soon as it is on, and most of the time (the owner opened it at its red light and saw a still road). */
class DemoDriveTest {
    @After fun back() { Demo.startMs = 0L }

    @Test fun drivesRightAfterTheStartAndMostOfTheTime() {
        val t0 = 1_800_000_123_456L
        Demo.startMs = t0
        fun v(s: Int) = Demo.ecu(t0 + s * 1000L).first.speedKmh ?: 0
        assertTrue("on the move in five seconds: ${v(5)}", v(5) > 15)
        val all = (0 until 230).map { v(it) }
        assertTrue("moving ${all.count { it >= 3 }} of 230 s", all.count { it >= 3 } > 138)
        // «Проверка» needs its minute at idle
        val still = all.fold(0 to 0) { (best, run), x -> val r = if (x == 0) run + 1 else 0; maxOf(best, r) to r }.first
        assertTrue("still $still s", still >= 60)
        // no jumps between the parts of the drive but the hard stop
        (1 until 145).forEach { assertTrue("$it s", kotlin.math.abs(v(it) - v(it - 1)) < 22) }
    }

    @Test fun aMomentBeforeTheStartIsTakenAsItIs() {
        val before = Demo.ecu(22_000L).first
        Demo.startMs = 1_800_000_000_000L
        assertEquals(before, Demo.ecu(22_000L).first)
    }
}

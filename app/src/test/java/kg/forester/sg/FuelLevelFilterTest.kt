package kg.forester.sg

import kg.forester.sg.service.FuelLevelFilter
import kg.forester.sg.service.MusicOnStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelLevelFilterTest {
    @Test fun aDipOnASlopeBarelyShows() {
        val f = FuelLevelFilter()
        f.feed(38.0, 0.0, 1.0)
        var v = 0.0
        repeat(60) { v = f.feed(34.0, 0.0, 1.0)!! } // a minute on a slope
        assertTrue("shown $v", v > 37.5)
        repeat(60) { v = f.feed(38.0, 0.0, 1.0)!! }
        assertTrue(v > 37.5 && v <= 38.0)
    }

    @Test fun burntFuelGoesDownAtOnce() {
        val f = FuelLevelFilter()
        f.feed(40.0, 0.0, 1.0)
        assertEquals(39.0, f.feed(40.0, 1.0, 0.0)!!, 0.001)
    }

    @Test fun aRefillIsTakenAfterAMinute() {
        val f = FuelLevelFilter()
        f.feed(10.0, 0.0, 1.0)
        var v = 0.0
        repeat(59) { v = f.feed(55.0, 0.0, 1.0)!! }
        assertTrue(v < 15.0)
        v = f.feed(55.0, 0.0, 1.0)!!
        assertEquals(55.0, v, 0.001)
    }

    @Test fun noSenderNoLevel() = assertNull(FuelLevelFilter().feed(null, 0.1, 1.0))

    @Test fun aMissedSampleDoesNotStartTheRefillHoldOver() {
        val f = FuelLevelFilter()
        f.feed(10.0, 0.0, 1.0)
        var v = 0.0
        // a read missed every 15 s (a null of 1 s): the refill is still taken after a minute of it
        for (t in 0 until 59) v = if (t % 15 == 14) { f.feed(null, 0.0, 1.0); v } else f.feed(55.0, 0.0, 1.0)!!
        assertTrue(v < 15.0)
        repeat(4) { v = f.feed(55.0, 0.0, 1.0)!! }
        assertEquals(55.0, v, 0.001)
    }

    @Test fun aLongGapStartsTheHoldOver() {
        val f = FuelLevelFilter()
        f.feed(10.0, 0.0, 1.0)
        var v = 0.0
        repeat(40) { v = f.feed(55.0, 0.0, 1.0)!! }
        repeat(5) { assertNull(f.feed(null, 0.0, 1.0)) }
        repeat(40) { v = f.feed(55.0, 0.0, 1.0)!! }
        assertTrue("the hold counted from the gap's end: $v", v < 15.0)
        repeat(20) { v = f.feed(55.0, 0.0, 1.0)!! }
        assertEquals(55.0, v, 0.001)
    }

    @Test fun aShortGapKeepsTheStopsPull() {
        val a = FuelLevelFilter(40.0)
        val b = FuelLevelFilter(40.0)
        var va = 0.0
        var vb = 0.0
        repeat(60) { va = a.feed(43.0, 0.0, 1.0, standing = true)!! }
        repeat(30) { vb = b.feed(43.0, 0.0, 1.0, standing = true)!! }
        b.feed(null, 0.0, 2.0)
        repeat(30) { vb = b.feed(43.0, 0.0, 1.0, standing = true)!! }
        assertTrue("pulled on: $vb", vb > 40.0)
        assertEquals(va, vb, 0.01)
    }

    /** Maxim's SG: left with 45, after 12 km it showed 46. Up and down hills the sender swings ±4 L; the litres only fall. */
    @Test fun drivingUpAndDownHillsNeverRaisesTheLevel() {
        val f = FuelLevelFilter()
        f.feed(45.0, 0.0, 1.0)
        var prev = 45.0
        var burnt = 0.0
        for (t in 0 until 900) {
            val sender = 45.0 - burnt + 4.0 * kotlin.math.sin(t / 40.0)
            val v = f.feed(sender, 0.002, 1.0, standing = false)!!
            burnt += 0.002
            assertTrue("rose at $t s: $prev -> $v", v <= prev + 1e-9)
            prev = v
        }
        assertEquals(45.0 - burnt, prev, 0.01)
    }

    @Test fun aStopAtTheLightsBeforeItSettlesChangesNothing() {
        val f = FuelLevelFilter(40.0)
        var v = 0.0
        repeat(29) { v = f.feed(43.0, 0.0, 1.0, standing = true)!! }
        assertEquals(40.0, v, 1e-9)
    }

    @Test fun standingStillTheSenderPullsUpABoundedStep() {
        val f = FuelLevelFilter(40.0)
        var v = 0.0
        repeat(40 * 60) { v = f.feed(44.5, 0.0, 1.0, standing = true)!! } // 40 min idling, 4.5 L higher: no refill
        assertEquals(40.0 + FuelLevelFilter.RISE_MAX_L, v, 1e-6)
        // driving off: it stays, then goes down by the fuel only
        assertEquals(v - 0.01, f.feed(44.5, 0.01, 1.0, standing = false)!!, 1e-9)
    }

    @Test fun standingStillTheSenderPullsDownToo() {
        val f = FuelLevelFilter(40.0)
        var v = 0.0
        repeat(30 + 600) { v = f.feed(37.0, 0.0, 1.0, standing = true)!! }
        assertTrue("shown $v", v < 38.0 && v >= 37.0)
    }

    @Test fun aRestartOnASlopeKeepsTheLastLevel() {
        // switched off at 45; started on a slope where the sender reads 41, then 49 the other way round
        val f = FuelLevelFilter(45.0)
        var v = 0.0
        repeat(120) { v = f.feed(41.0, 0.0, 1.0)!! }
        assertEquals(45.0, v, 1e-9)
        repeat(50) { v = f.feed(49.0, 0.0, 1.0)!! }
        assertEquals(45.0, v, 1e-9)
    }

    @Test fun aRefillWhileSwitchedOffIsTakenAfterTheHold() {
        val f = FuelLevelFilter(20.0)
        var v = 0.0
        repeat(59) { v = f.feed(58.0, 0.0, 1.0, standing = true)!! }
        assertTrue(v < 23.0)
        assertEquals(58.0, f.feed(58.0, 0.0, 1.0, standing = true)!!, 1e-9)
    }

    @Test fun aRealDropIsFollowed() {
        // the level carried over was wrong (fuel drawn off): the sender far lower for a minute standing
        val f = FuelLevelFilter(45.0)
        var v = 0.0
        repeat(59) { v = f.feed(30.0, 0.0, 1.0, standing = true)!! }
        assertTrue("shown $v", v > 43.0) // only the settled pull so far
        assertEquals(30.0, f.feed(30.0, 0.0, 1.0, standing = true)!!, 1e-9)
        // on the move the same takes five minutes: a long climb doesn't count as one
        val g = FuelLevelFilter(45.0)
        repeat(59) { v = g.feed(38.0, 0.0, 5.0, standing = false)!! }
        assertEquals(45.0, v, 1e-9)
        assertEquals(38.0, g.feed(38.0, 0.0, 5.0, standing = false)!!, 1e-9)
    }

    @Test fun aMomentWithoutTheSenderKeepsTheLevel() {
        val f = FuelLevelFilter(45.0)
        assertNull(f.feed(null, 0.5, 1.0))
        assertEquals(44.5, f.shown!!, 1e-9)
        assertEquals(44.5, f.feed(48.0, 0.0, 1.0)!!, 1e-9)
    }

    @Test fun musicOnStartPlan() {
        assertNull(MusicOnStart.plan(false, false, "bt", ""))
        assertNull(MusicOnStart.plan(true, true, "bt", ""))
        assertNull(MusicOnStart.plan(true, false, "apps", ""))
        assertEquals("bt", MusicOnStart.plan(true, false, "bt", ""))
        assertEquals("apps", MusicOnStart.plan(true, false, "apps", "ru.yandex.music"))
    }
}

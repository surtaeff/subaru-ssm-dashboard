package kg.forester.sg

import kg.forester.sg.data.AlertKinds
import kg.forester.sg.service.LockWatch
import kg.forester.sg.ssm.LockState
import kg.forester.sg.ssm.TcuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Beta46Test {
    /** A phone unplugged from the car is not a head unit left on: «Связи с ЭБУ нет, а магнитола работает» has nothing to say there. */
    @Test
    fun aPhoneIsNoHeadUnitLeftOn() {
        assertFalse(AlertKinds.fits("headUnitOn", phone = true))
        assertTrue(AlertKinds.fits("headUnitOn", phone = false))
        // the battery's own warnings are the car's, whatever shows them
        assertTrue(AlertKinds.fits("battLow", phone = true))
    }

    @Test
    fun theListOfWarningsLeavesItOutOnAPhoneOnly() {
        fun keys(phone: Boolean) = AlertKinds.groupsFor(phone).flatMap { it.second }.map { it.key }
        assertEquals(AlertKinds.ALL.map { it.key }.toSet(), keys(false).toSet())
        assertEquals(setOf("headUnitOn"), keys(false).toSet() - keys(true).toSet())
        assertTrue(AlertKinds.groupsFor(true).all { it.second.isNotEmpty() })
    }

    /** The figures of a real pull (a variator, lock-up 99 %): the revs read 250 ms before the turbine, on the way up and down. */
    @Test
    fun aLockedConverterDoesNotSlipOnAPull() {
        // going up: 4443 before, 4762 after, the turbine at 4576 in between
        val up = LockWatch.rpmAt(4443, 9210L, 4762, 9661L, 9440L)!!
        assertTrue("$up", up in 4600..4612)
        val t = TcuSnapshot(turbineRpm = 4576, lockUpPct = 99f)
        assertEquals(-3f, LockWatch.slip(4443, 4576)!!, 0.1f)
        assertTrue(LockWatch.settled(t, up).slipPct!! in 0f..1.5f)
        // coming down: 5356 before, 4997 after, the turbine at 5120; by the old revs it read as «блокируется»
        val stale = LockWatch.slip(5356, 5120)!!
        assertEquals(LockState.ENGAGING, LockState.of(99f, stale, 0L))
        val down = LockWatch.rpmAt(5356, 22_393L, 4997, 22_805L, 22_600L)!!
        assertEquals(LockState.LOCKED, LockWatch.settled(TcuSnapshot(turbineRpm = 5120, lockUpPct = 99f), down).lock)
    }

    @Test
    fun theRevsAreTakenOnlyBetweenTwoCloseSamples() {
        assertEquals(null, LockWatch.rpmAt(3000, 1000L, 3100, 4000L, 2000L)) // three seconds apart: a shift may lie between
        assertEquals(null, LockWatch.rpmAt(3000, 1000L, 3100, 1500L, 1600L)) // the read came after both
        assertEquals(null, LockWatch.rpmAt(3000, 1500L, 3100, 1500L, 1500L))
        assertEquals(null, LockWatch.rpmAt(null, 1000L, 3100, 1500L, 1200L))
    }

    @Test
    fun aWornClutchIsNotForgivenByTheNextSample() {
        val t = TcuSnapshot(turbineRpm = 2200, lockUpPct = 95f, slipPct = 12f, lock = LockState.SLIPPING)
        val s = LockWatch.settled(t, 2500)
        assertEquals(LockState.SLIPPING, s.lock)
        assertEquals(12f, s.slipPct!!, 0.01f)
        // no turbine speed in the read (the ATF alone): nothing to work out
        val atf = TcuSnapshot(atfC = 80)
        assertEquals(atf, LockWatch.settled(atf, 2500))
    }
}

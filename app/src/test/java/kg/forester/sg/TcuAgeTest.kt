package kg.forester.sg

import kg.forester.sg.data.TripState
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.Gears
import kg.forester.sg.service.GuardState
import kg.forester.sg.service.LogColumns
import kg.forester.sg.service.LogRow
import kg.forester.sg.service.TcuAge
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import kg.forester.sg.ui.LensMath
import kg.forester.sg.ui.ShownGear
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The transmission is read every 5 to 45 s in the engine's stream: what a reading still says until the next one (TcuAge). */
class TcuAgeTest {
    private var car: String? = null

    /** A change of the car forgets the highest gear seen. */
    private fun setCar(name: String?) { Gears.car = "another"; Gears.car = name }

    @Before fun keepCar() { car = Gears.car; setCar(null) }
    @After fun restoreCar() = setCar(car)

    private val t0 = 1_000_000L
    private fun e(afterMs: Long, rpm: Int?, kmh: Int?) = EcuSnapshot(timeMs = t0 + afterMs, rpm = rpm, speedKmh = kmh)
    private fun read(gear: Int?, rpm: Int, kmh: Int, holdMs: Long = TcuAge.SHOWN_MS) = TcuSnapshot(
        timeMs = t0, atfC = 82, gear = gear, turbineRpm = 1900, lockUpPct = 95f, slipPct = 2f, transferPct = 12f, frontWheelKmh = kmh, rearWheelKmh = kmh,
        range = "D", holdMs = holdMs, ratio = TcuAge.ratio(e(0, rpm, kmh)))

    @Test fun twoUsualGapsWhileItsCardHasItReadOften() {
        val p = TcuAge.Pace()
        assertEquals("the first read", 3000L, p.read(10_000, shown = true))
        assertEquals(8000L, p.read(14_000, shown = true))
        assertEquals("a lost answer doesn't make the pace look slow", 8000L, p.read(22_000, shown = true))
        assertEquals("nothing of it on the screen", 3000L, p.read(26_000, shown = false))
        assertEquals("a fragile ECU is read rarely whatever is shown", 3000L, TcuAge.holdMs(true, 180_000))
        assertEquals(3000L, TcuAge.holdMs(true, 400))
        assertEquals(TcuAge.HOLD_MAX_MS, TcuAge.holdMs(true, 9_000))
    }

    @Test fun lockUpAndSlipGoAfterThreeSeconds() {
        val t = read(4, 2170, 90)
        assertEquals(95f, TcuAge.fast(t, e(3000, 2170, 90))!!.lockUpPct!!, 0f)
        assertNull(TcuAge.fast(t, e(3001, 2170, 90)))
        assertNotNull("read again every 4 s for a card", TcuAge.fast(t.copy(holdMs = 8000), e(7900, 2170, 90)))
        assertNotNull("read a moment after the engine's last sample", TcuAge.fast(t, e(-700, 2170, 90)))
        assertNull("the clock was set back by a day", TcuAge.fast(t, e(-86_400_000, 2170, 90)))
        assertNull(TcuAge.fast(null, e(0, 2170, 90)))
    }

    @Test fun theGearStaysWhileTheRatioDoes() {
        val t = read(3, 2000, 55)
        assertEquals("just read", 3, TcuAge.gear(t, e(2500, 3000, 55)))
        assertEquals("the same ratio", 3, TcuAge.gear(t, e(20_000, 2560, 70)))
        assertFalse(TcuAge.gearOld(t, e(20_000, 2560, 70)))
        // the revs fell against the speed, but not to 4th's line: a shift, or the converter closing
        assertNull(TcuAge.gear(t, e(20_000, 2100, 70)))
        assertTrue(TcuAge.gearOld(t, e(20_000, 2100, 70)))
        assertEquals("the last one read is what is shown", 3, TcuAge.gearShown(t, e(20_000, 2100, 70)))
        assertEquals("4th by its own ratio", 4, TcuAge.gear(t, e(20_000, 2170, 90)))
        assertTrue("too long ago", TcuAge.gearOld(t, e(61_000, 2000, 55)))
        assertTrue("the ratio at the read is not known", TcuAge.gearOld(t.copy(ratio = null), e(5000, 2000, 55)))
    }

    @Test fun aCarStandingThenAndNow() {
        val t = read(1, 750, 0)
        assertEquals(1, TcuAge.gear(t, e(19_000, 700, 0)))
        assertTrue("moved off since", TcuAge.gearOld(t, e(5000, 2400, 24)))
        assertTrue("came to a stop since", TcuAge.gearOld(read(3, 1500, 40), e(5000, 750, 0)))
    }

    /** Reads of Z259PJUQ (4EAT, 2F04207006): the slipping converter puts each on the line of the gear below. */
    @Test fun theRatioAloneNamesOnlyFourth() {
        for ((unit, rpm, kmh) in listOf(Triple(4, 1902, 50), Triple(3, 1929, 33), Triple(3, 1906, 35), Triple(2, 1308, 13), Triple(2, 1996, 21))) {
            assertEquals("$rpm at $kmh", unit - 1, Gears.estimate(rpm, kmh, automatic = true))
            assertNull(Gears.fourth(rpm, kmh))
        }
        assertEquals(4, Gears.fourth(2170, 90))
        Gears.sawGear(5)
        assertNull("a five-speed one", Gears.fourth(2170, 90))
        setCar("EDM Forester 2.0D 2015 CVT")
        assertNull(Gears.fourth(2170, 90))
        setCar("EDM Forester XT 2004 MT")
        assertNull(Gears.fourth(2170, 90))
        setCar("EDM Forester XT 2004 AT")
        assertEquals(4, Gears.fourth(2170, 90))
        assertNull(Gears.fourth(null, 90))
    }

    @Test fun theGearAsTheScreensShowIt() {
        fun shown(t: TcuSnapshot?, e: EcuSnapshot) = LensMath.shownGear(t, e, automatic = true, learned = emptyList(), otherMake = false)
        assertEquals(ShownGear("3"), shown(read(3, 2000, 55), e(1000, 2000, 55)))
        assertEquals(ShownGear("3", old = true), shown(read(3, 2000, 55), e(12_000, 1500, 25)))
        // a unit that doesn't give the gear, or none that answers: by the revs per km/h, as before
        assertEquals(ShownGear("4"), shown(read(null, 2170, 90), e(12_000, 2170, 90)))
        assertEquals(ShownGear("4"), shown(null, e(0, 2170, 90)))
        assertNull(shown(null, e(0, 750, 0)))
    }

    /** Up to 1.0-beta27 a row 40 s after the read had the lock-up and the gear of then beside the engine's values of now. */
    @Test fun aRowOfTheLogHasThemOnlyFromItsOwnRead() {
        val fast = listOf("gear", "turbine_rpm", "lockup_pct", "converter_slip_pct", "lockup_state", "transfer_pct", "front_wheel_kmh", "rear_wheel_kmh")
        fun row(afterMs: Long, holdMs: Long = 3000): Map<String, String> {
            val r = LogRow(e(afterMs, 2170, 90), null, 0.9, read(4, 2170, 90, holdMs), GuardState(), elapsedMs = 0L)
            return LogColumns.all.filter { it.key in fast || it.key == "atf_c" }.associate { it.key to it.get(r) }
        }
        val now = row(1200)
        for (k in fast) assertTrue(k, now.getValue(k).isNotEmpty())
        for (late in listOf(row(3100), row(40_000), row(5000, holdMs = 8000))) {
            for (k in fast) assertEquals(k, "", late.getValue(k))
            assertEquals("the oil is slow", "82", late.getValue("atf_c"))
        }
    }

    @Test fun theTripsFiguresTakeNoOldLockUp() {
        fun lock(afterMs: Long) = EngineGuard.rangeSample(e(afterMs, 2170, 90), read(4, 2170, 90), TripState(), null, GuardState())["lockupPct"]
        assertEquals(95f, lock(1000)!!, 0f)
        assertNull(lock(10_000))
    }

    @Test fun aPageOfTheColourScreenHasItRead() {
        TcuAge.Outside.drawn("coolant", 1_000_000)
        assertFalse(TcuAge.Outside.fast(1_000_000) || TcuAge.Outside.gear(1_000_000))
        TcuAge.Outside.drawn("slip", 1_000_000)
        assertTrue(TcuAge.Outside.fast(1_002_000))
        assertFalse("the page is gone", TcuAge.Outside.fast(1_004_000))
        TcuAge.Outside.drawn("gear", 1_010_000)
        assertTrue(TcuAge.Outside.gear(1_010_500))
        assertFalse(TcuAge.Outside.fast(1_010_500))
    }
}

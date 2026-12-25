package kg.forester.sg

import kg.forester.sg.service.TyreFrame
import kg.forester.sg.service.TyreReading
import kg.forester.sg.service.TyreWheels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bluetooth tyre sensors: whose they are, what is low, what is too old to show. */
class TyreWheelsTest {
    private val min = 60_000L
    private val ours = listOf("80AAAA000001", "81AAAA000002", "82AAAA000003", "83AAAA000004")
    private val neighbour = "80BBBB000001"

    /** [minutes] of driving with [ids] heard every half a minute, from [from]; the end. */
    private fun TyreWheels.drive(from: Long, minutes: Int, ids: List<String>): Long {
        var t = from
        repeat(minutes * 2) { t += 30_000; for (id in ids) place(id, id[1] - '0', t, true) }
        return t
    }

    @Test fun theNeighboursSensorIsNotOurFrontLeftWheel() {
        val w = TyreWheels(emptyMap(), emptyMap())
        // the yard: nobody known yet, the first one heard is shown, without alarms
        val first = w.place(ours[0], 0, 1_000, false)!!
        assertEquals("FL", first.wheel); assertFalse(first.sure)
        assertNull(w.place(neighbour, 0, 2_000, false)) // his «1» doesn't take the wheel over
        // three minutes of driving: ours are known
        val t = w.drive(10_000, 4, ours)
        assertEquals(4, w.learned.size)
        assertTrue(w.place(ours[0], 0, t + 1, true)!!.sure)
        assertNull(w.place(neighbour, 0, t + 2, false))
        // and after a restart
        val again = TyreWheels(emptyMap(), w.learned)
        assertNull(again.place(neighbour, 0, 5_000, false))
        assertEquals("RR", again.place(ours[3], 3, 6_000, false)!!.wheel)
    }

    @Test fun theOneThatRidesWithUsWinsOverTheOneHeardFirst() {
        val w = TyreWheels(emptyMap(), emptyMap())
        assertNotNull(w.place(neighbour, 0, 1_000, false)) // parked next to him, ours asleep
        w.drive(10_000, 4, ours)
        assertEquals(ours[0], w.learned["FL"])
    }

    @Test fun placedByTheDriverStaysSo() {
        // ours put crosswise: front left's «1» is on the rear right
        val w = TyreWheels(mapOf(ours[0] to "RR", ours[3] to "FL"), emptyMap())
        assertEquals("RR", w.place(ours[0], 0, 1_000, false)!!.wheel)
        assertTrue(w.place(ours[3], 3, 1_000, false)!!.sure)
        w.drive(10_000, 30, ours)
        assertEquals("RR", w.handPlaced[ours[0]])
        assertEquals("FL", w.handPlaced[ours[3]])
        assertNull(w.place(neighbour, 0, 3_000_000, false))
        // a swap on the screen after learning
        val l = TyreWheels(emptyMap(), mapOf("FL" to ours[0], "FR" to ours[1]))
        l.putByHand(ours[0], "FR"); l.putByHand(ours[1], "FL")
        assertEquals("FR", l.place(ours[0], 0, 1_000, false)!!.wheel)
        assertEquals("FL", l.place(ours[1], 1, 1_000, false)!!.wheel)
        assertTrue(l.learned.isEmpty())
    }

    @Test fun aNewSensorTakesTheWheelOfTheOneThatWentSilent() {
        val w = TyreWheels(emptyMap(), mapOf("FL" to ours[0], "FR" to ours[1], "RL" to ours[2], "RR" to ours[3]))
        val new = "82CCCC000009"
        // the old one's battery died: the new one rides along, but not at once
        var t = w.drive(10_000, 5, ours - ours[2] + new)
        assertNull(w.place(new, 2, t + 1, true))
        t = w.drive(t, 7, ours - ours[2] + new)
        assertEquals("RL", w.place(new, 2, t + 1, true)!!.wheel)
        assertEquals(new, w.learned["RL"])
        // a car beside us in a jam for a minute never does
        val x = TyreWheels(emptyMap(), emptyMap())
        x.drive(0, 1, listOf(neighbour))
        assertTrue(x.learned.isEmpty())
    }

    @Test fun withoutASpeedNothingIsLearnedAndTheFirstOneStays() {
        val w = TyreWheels(emptyMap(), emptyMap())
        var t = 0L
        repeat(100) { t += min; w.place(ours[0], 0, t, null); assertNull(w.place(neighbour, 0, t + 1, null)) }
        assertTrue(w.learned.isEmpty())
        // ours gone for long: the wheel is free again
        assertNotNull(w.place(neighbour, 0, t + 11 * min, null))
    }

    // ---- what is low

    private fun f(bar: Float, alarm: Boolean = false) = TyreFrame("80AAAA000001", 0, bar, 20f, 90, alarm)

    @Test fun aTyreAtZeroIsTheWorstNotNothing() {
        fun low(bar: Float, had: Boolean = true, sure: Boolean = true, moving: Boolean? = true, alarm: Boolean = false) =
            TyreWheels.low(f(bar, alarm), 1.8f, had, sure, moving)
        assertTrue(low(1.5f)); assertTrue(low(1.5f, moving = false)); assertFalse(low(2.2f))
        assertTrue(low(0.1f)) // it raised nothing under 0.3 bar
        assertFalse(low(0f, moving = false)) // the cap is off, the tyre is being pumped
        assertFalse(low(0f, had = false)) // a sensor lying in the boot
        assertTrue(low(0f, had = false, alarm = true)) // unless it says itself that it lost it
        assertTrue(low(0f, moving = null))
        // not known to be ours: quiet while we stand
        assertFalse(low(1.5f, sure = false, moving = false))
        assertTrue(low(1.5f, sure = false))
        assertFalse(low(0f, had = false, sure = false, alarm = true))
    }

    @Test fun oldPressuresGoBadNewsStays() {
        val r = TyreReading("a", 2.3f, 20f, 90, timeMs = 0)
        assertTrue(r.stands(19 * min, 1.8f))
        assertFalse(r.stands(21 * min, 1.8f))
        assertTrue(r.copy(bar = 1.5f).stands(300 * min, 1.8f))
        assertTrue(r.copy(leak = true).stands(300 * min, 1.8f))
        assertFalse(r.copy(bar = 0f, idle = true).stands(21 * min, 1.8f)) // the other set of wheels, in the garage
        assertEquals(25L, r.age(25 * min + 5))
    }

    // ---- the frame

    private fun raw(pa: Int, t: Int, alarm: Int = 0, short: Boolean = false): ByteArray {
        fun le(v: Int) = ByteArray(4) { (v shr (8 * it)).toByte() }
        val temp = le(t).also { if (short) { it[2] = 0; it[3] = 0 } }
        return byteArrayOf(0x82.toByte(), 1, 2, 3, 4, 5) + le(pa) + temp + byteArrayOf(88, alarm.toByte())
    }

    @Test fun framesAndTheTemperatureBelowZero() {
        val a = TyreFrame.of(raw(230_000, 2_150))!!
        assertEquals("820102030405", a.id)
        assertEquals(2, a.index)
        assertEquals(2.3f, a.bar, 1e-4f)
        assertEquals(21.5f, a.tempC!!, 1e-3f)
        assertEquals(88, a.battery)
        assertFalse(a.alarm)
        assertEquals(-5f, TyreFrame.of(raw(230_000, -500))!!.tempC!!, 1e-3f)
        assertEquals(-5f, TyreFrame.of(raw(230_000, -500, short = true))!!.tempC!!, 1e-3f) // was 650 °C
        assertTrue(TyreFrame.of(raw(0, 2_000, alarm = 1))!!.alarm)
        assertNull(TyreFrame.of(raw(90_000_000, 2_000))) // no tyre holds 900 bar
        assertNull(TyreFrame.of(ByteArray(10)))
    }
}

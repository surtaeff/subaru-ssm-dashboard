package kg.forester.sg

import kg.forester.sg.data.CustomAlarm
import kg.forester.sg.data.CustomAlarms
import kg.forester.sg.data.DistanceUnits
import kg.forester.sg.data.DistanceUnits.Kind
import kg.forester.sg.data.GpsFix
import kg.forester.sg.data.SpeedShown
import kg.forester.sg.service.CodeWatch
import kg.forester.sg.service.StreamPlan
import kg.forester.sg.service.UsbTaken
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 1.0-beta25: pressure in bar, the speed shown, the stream stopped less, a cable another app takes. */
class Beta25UnitsTest {
    private val locale = java.util.Locale.getDefault()

    @Before fun fixed() { java.util.Locale.setDefault(java.util.Locale.US) }

    @After fun back() {
        DistanceUnits.bar = false
        DistanceUnits.miles = false
        SpeedShown.source = SpeedShown.Source.ECU
        SpeedShown.manualPct = null
        SpeedShown.learnt = 1f
        java.util.Locale.setDefault(locale)
    }

    @Test fun kilopascalsAreTheDefaultAndChangeNothing() {
        assertEquals(-62f, DistanceUnits.pressure(-62f), 0f)
        assertEquals("кПа", DistanceUnits.unit(Kind.PRESSURE))
        assertEquals("%.0f", DistanceUnits.format(Kind.PRESSURE, "%.0f"))
        assertEquals(120f, DistanceUnits.top(Kind.PRESSURE, 120f), 0f)
        assertEquals("101", DistanceUnits.pressureText(101f))
    }

    @Test fun pressureInBar() {
        DistanceUnits.bar = true
        assertEquals(-0.62f, DistanceUnits.shown(Kind.PRESSURE, -62f), 1e-6f)
        assertEquals("бар", DistanceUnits.unit(Kind.PRESSURE))
        assertEquals("%.2f", DistanceUnits.format(Kind.PRESSURE, "%.0f"))
        assertEquals("%+.2f", DistanceUnits.format(Kind.PRESSURE, "%+.0f"))
        assertEquals("%.3f", DistanceUnits.format(Kind.PRESSURE, "%.2f"))
        assertEquals(1.2f, DistanceUnits.top(Kind.PRESSURE, 120f), 1e-6f)
        assertEquals("1.01", DistanceUnits.pressureText(101f))
        assertNull(DistanceUnits.pressureText(null))
        assertEquals(-0.8f to 1.1f, DistanceUnits.shownRange(Kind.PRESSURE, -80f, 110f))
        // the switches don't touch each other
        assertEquals(100f, DistanceUnits.shown(Kind.SPEED, 100f), 0f)
        assertEquals("%.0f", DistanceUnits.format(Kind.SPEED, "%.0f"))
        assertEquals("%.0f", DistanceUnits.format(null, "%.0f"))
        DistanceUnits.miles = true
        assertEquals(1.2f, DistanceUnits.top(Kind.PRESSURE, 120f), 1e-6f)
    }

    @Test fun ownAlarmsFollowThePressureUnit() {
        fun alarm(id: Int, metric: String, limit: Float, unit: String) = CustomAlarm(id, metric, true, limit, 5f, "", unit)
        val list = listOf(alarm(1, "gaugeKpa", 110f, "кПа"), alarm(2, "coolant", 100f, "°C"), alarm(3, "boost", 1.1f, "бар"), alarm(4, "rr:P900", 50f, "кПа"))
        val mine = { m: String -> DistanceUnits.kindOfMetric(m) == Kind.PRESSURE }
        val bar = CustomAlarms.inPressureUnit(list, true, mine)
        assertEquals("бар", bar[0].unit); assertEquals(1.1f, bar[0].limit, 1e-5f); assertEquals(0.05f, bar[0].hyst, 1e-5f)
        assertEquals(list.drop(1), bar.drop(1))
        val again = CustomAlarms.inPressureUnit(bar, false, mine)
        assertEquals("кПа", again[0].unit); assertEquals(110f, again[0].limit, 1e-3f)
        assertEquals("the boost card's own bar stays", list[2], again[2])
    }

    /** E51, E113, E89: the ROM's own pressures stayed in kPa beside the rest in bar (beta28). */
    @Test fun aPressureKeepsWhatItIsMeasuredFrom() {
        assertEquals("кПа абс.", DistanceUnits.unitShown("кПа абс."))
        assertEquals("°C", DistanceUnits.unitShown("°C"))
        val p = kg.forester.sg.ssm.RrParam("E51", kg.forester.sg.ssm.RrParam.Kind.EXT, 1, "E51", "E51", "", 0xFF64C8, 4, -1, "kPa absolute", "0.0", "float",
            kg.forester.sg.ssm.RrExpr.parse("x"), emptyList(), emptyMap())
        assertEquals("152.0 кПа абс.", p.shownText(152.0) + " " + p.shownUnit)
        DistanceUnits.bar = true
        assertEquals("бар абс.", DistanceUnits.unitShown("кПа абс."))
        assertEquals("бар отн. уровня моря", DistanceUnits.unitShown("кПа отн. уровня моря"))
        assertEquals("1.520 бар абс.", p.shownText(152.0) + " " + p.shownUnit)
        val alarm = CustomAlarm(1, "rr:E51", true, 250f, 5f, "", "кПа абс.")
        val bar = CustomAlarms.inPressureUnit(listOf(alarm), true) { it.startsWith("rr:") }.single()
        assertEquals("бар абс.", bar.unit); assertEquals(2.5f, bar.limit, 1e-5f); assertEquals(0.05f, bar.hyst, 1e-5f)
        val again = CustomAlarms.inPressureUnit(listOf(bar), false) { it.startsWith("rr:") }.single()
        assertEquals("кПа абс.", again.unit); assertEquals(250f, again.limit, 1e-3f)
    }

    @Test fun theSpeedShown() {
        assertEquals("the ECU's as it is", 100, SpeedShown.pick(100, 93f))
        SpeedShown.learnt = 0.95f
        assertEquals("the factor waits for its choice", 100, SpeedShown.pick(100, null))
        SpeedShown.source = SpeedShown.Source.CORRECTED
        assertEquals(95, SpeedShown.pick(100, 93f))
        SpeedShown.manualPct = 4
        assertEquals(104, SpeedShown.pick(100, null))
        SpeedShown.source = SpeedShown.Source.GPS
        assertEquals(93, SpeedShown.pick(100, 93f))
        assertEquals("no fix: the corrected one", 104, SpeedShown.pick(100, null))
        assertNull(SpeedShown.pick(null, null))
        assertEquals("a standstill stays one", 0, SpeedShown.pick(0, null))
        assertEquals(SpeedShown.Source.ECU, SpeedShown.of("?"))
    }

    @Test fun onlyAFixOfNowIsASpeed() {
        val fix = GpsFix(speedKmh = 60f, altitudeM = 0.0, accuracyM = 5f, satellites = 9, timeMs = 0L, arrivedMs = 10_000L)
        assertEquals(60f, SpeedShown.fresh(fix, 11_000L)!!, 0f)
        assertNull(SpeedShown.fresh(fix, 13_000L))
        assertNull(SpeedShown.fresh(fix.copy(network = true), 11_000L))
        assertNull(SpeedShown.fresh(fix.copy(accuracyM = 60f), 11_000L))
        assertNull(SpeedShown.fresh(fix.copy(speedKnown = false), 11_000L))
        assertNull(SpeedShown.fresh(null, 11_000L))
    }

    @Test fun theCodesWaitForAStandstill() {
        val w = CodeWatch()
        w.newConnection(0L)
        val due = CodeWatch.FIRST_MS + 1
        assertFalse(w.due(due, streaming = true, moving = true))
        assertTrue("stopped at a light", w.due(due, streaming = true, moving = false))
        assertTrue("plain requests lose nothing", w.due(due, streaming = false, moving = true))
        assertTrue("a long road", w.due(due + CodeWatch.MOVING_MS, streaming = true, moving = true))
    }

    @Test fun theWatchedOnesAreNotReadAtEveryStart() {
        assertFalse(StreamPlan.watchAtStart(4_000L, newList = false))
        assertTrue(StreamPlan.watchAtStart(StreamPlan.WATCH_AT_START_MS, newList = false))
        assertTrue(StreamPlan.watchAtStart(0L, newList = true))
    }

    @Test fun aCableAnotherAppTakes() {
        val q = "java.io.IOException: java.io.IOException: Queueing USB request failed"
        val t = UsbTaken()
        assertEquals(0L, t.failed(q, 0L, true))
        assertEquals(0L, t.failed(q, 2_000L, true))
        assertEquals(UsbTaken.PAUSE_MS, t.failed("java.io.IOException: Could not claim interface 0", 4_000L, true))
        assertEquals("one of them long after", 0L, t.failed(q, 500_000L, true))
        val gone = UsbTaken()
        repeat(5) { assertEquals("the cable pulled out", 0L, gone.failed(q, it * 1000L, false)) }
        repeat(5) { assertEquals(0L, gone.failed("java.io.IOException: USB get_status request failed", it * 1000L, true)) }
    }
}

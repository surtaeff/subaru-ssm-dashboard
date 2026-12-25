package kg.forester.sg

import kg.forester.sg.service.StreamPlan
import kg.forester.sg.service.TcuCalm
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** How often the engine's stream is stopped for the transmission: the small freeze every few seconds on beta22 (Алекс). */
class TcuCalmTest {
    /** A minute's drive by EcuService's own order; the times of the reads. */
    private fun drive(seconds: Int, tcu: TcuSnapshot = TcuSnapshot(atfC = 80), shown: Boolean = false, gear: Boolean = false, car: (Int) -> Pair<Int, Int>): List<Long> {
        val calm = TcuCalm()
        val reads = ArrayList<Long>()
        var last = 0L
        for (i in 0 until seconds * 10) {
            val now = 1_000_000L + i * 100L
            val (rpm, kmh) = car(i)
            calm.sample(rpm, kmh, now)
            if (last == 0L) last = now
            if (StreamPlan.tcuInStream(now, last, 3000L, fragile = false, manual = false) &&
                calm.due(now, now - last, shown, tcu, EcuSnapshot(rpm = rpm, speedKmh = kmh), gear)) { reads += now - 1_000_000L; calm.read(); last = now }
        }
        return reads
    }

    @Test fun aSteadyRoadIsNotStoppedEveryThreeSeconds() {
        val reads = drive(100) { 2200 to 80 }
        assertEquals(listOf(45_000L, 90_000L), reads)
    }

    /** 4QGQ9K3N on beta24: a shift or a stop every 3–4 s in town, the stream stopped for each. */
    @Test fun townDrivingIsNotStoppedAtEveryShift() {
        val town = { i: Int -> (if (i / 35 % 2 == 0) 3000 else 2000) to 40 }
        assertTrue("${drive(60, car = town)}", drive(60, car = town).size <= 4)
        val shown = drive(60, gear = true, car = town)
        assertTrue("$shown", shown.size in 5..8)
        assertTrue(shown.zipWithNext().all { (a, b) -> b - a >= TcuCalm.EVENT_GAP_SHOWN_MS })
    }

    @Test fun withItsFastValuesOnTheScreenItIsReadAsBefore() {
        assertEquals(19, drive(60, shown = true) { 2200 to 80 }.size)
    }

    @Test fun aShiftIsReadOnceItHasSettled() {
        // 16 s in: third to fourth, the revs down by a third within half a second
        val reads = drive(21) { i -> (if (i < 160) 3000 else 2000) to 60 }
        assertEquals(listOf(16_700L), reads)
    }

    @Test fun aSteadyStandstillIsNotStoppedEveryFiveSeconds() {
        // 4QGQ9K3N on beta23: 11 holes a minute at idle
        val reads = drive(60) { 700 to 0 }
        assertEquals(listOf(20_000L, 40_000L), reads)
        assertTrue("the selector is held between two reads", kg.forester.sg.service.PN_HOLD_MS > TcuCalm.GAP_MS + 3_000L)
    }

    @Test fun aHandOnTheSelectorHasItRead() {
        val calm = TcuCalm()
        val e = EcuSnapshot(rpm = 700, speedKmh = 0)
        val t = TcuSnapshot(atfC = 80)
        fun due(now: Long) = calm.due(now, 16_000L, false, t, e)
        // P, the idle breathing by a kPa or two
        for (i in 0 until 100) calm.sample(700, 0, i * 100L, 34f + (i % 3))
        assertFalse(due(10_000L))
        // into D
        for (i in 100 until 110) calm.sample(680, 0, i * 100L, 46f)
        assertTrue(due(10_900L))
        calm.read()
        for (i in 110 until 150) calm.sample(680, 0, i * 100L, 46f)
        assertFalse("read once", due(15_000L))
        // the compressor in and out every second: no read each time
        for (i in 150 until 190) calm.sample(700, 0, i * 100L, if (i / 10 % 2 == 0) 46f else 54f)
        assertFalse(due(19_000L))
    }

    @Test fun aSlowWarmUpIsNoLeap() {
        val calm = TcuCalm()
        for (i in 0 until 1200) calm.sample(1200, 0, i * 100L, 55f - i * 0.02f)
        assertFalse(calm.due(120_000L, 5_000L, false, TcuSnapshot(atfC = 40), EcuSnapshot(rpm = 1000, speedKmh = 0)))
    }

    @Test fun hotOilAndASlippingConverterAreWatched() {
        assertTrue(drive(60, TcuSnapshot(atfC = 100)) { 2200 to 80 }.size > 10)
        assertTrue(drive(60, TcuSnapshot(atfC = 80, lockUpPct = 100f, turbineRpm = 1900)) { 2200 to 80 }.size > 10)
        assertEquals(1, drive(60, TcuSnapshot(atfC = 80, lockUpPct = 100f, turbineRpm = 2190)) { 2200 to 80 }.size)
    }

    @Test fun theServiceAsksIt() {
        val s = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        for (call in listOf("tcuCalm.sample(", "tcuCalm.due(", "tcuCalm.read(", "tcuCalm.atfGapMs()")) assertTrue(call, call in s)
        assertFalse(TcuCalm.unusual(TcuSnapshot(), EcuSnapshot()))
    }
}

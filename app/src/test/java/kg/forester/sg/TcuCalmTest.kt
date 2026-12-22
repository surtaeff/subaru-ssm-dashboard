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
    private fun drive(seconds: Int, tcu: TcuSnapshot = TcuSnapshot(atfC = 80), shown: Boolean = false, car: (Int) -> Pair<Int, Int>): List<Long> {
        val calm = TcuCalm()
        val reads = ArrayList<Long>()
        var last = 0L
        for (i in 0 until seconds * 10) {
            val now = 1_000_000L + i * 100L
            val (rpm, kmh) = car(i)
            calm.sample(rpm, kmh, now)
            if (last == 0L) last = now
            if (StreamPlan.tcuInStream(now, last, 3000L, fragile = false, manual = false) &&
                calm.due(now, now - last, shown, tcu, EcuSnapshot(rpm = rpm, speedKmh = kmh))) { reads += now - 1_000_000L; calm.read(); last = now }
        }
        return reads
    }

    @Test fun aSteadyRoadIsNotStoppedEveryThreeSeconds() {
        val reads = drive(60) { 2200 to 80 }
        assertEquals(listOf(20_000L, 40_000L), reads)
    }

    @Test fun withItsFastValuesOnTheScreenItIsReadAsBefore() {
        assertEquals(19, drive(60, shown = true) { 2200 to 80 }.size)
    }

    @Test fun aShiftIsReadOnceItHasSettled() {
        // 10 s in: third to fourth, the revs down by a third within half a second
        val reads = drive(15) { i -> (if (i < 100) 3000 else 2000) to 60 }
        assertEquals(listOf(10_700L), reads)
    }

    @Test fun atAStandstillTheSelectorIsKeptFresh() {
        val reads = drive(31) { 700 to 0 }
        assertTrue("$reads", reads.zipWithNext { a, b -> b - a }.all { it <= 10_000L })
        assertEquals(6, reads.size)
    }

    @Test fun hotOilAndASlippingConverterAreWatched() {
        assertTrue(drive(60, TcuSnapshot(atfC = 100)) { 2200 to 80 }.size > 15)
        assertTrue(drive(60, TcuSnapshot(atfC = 80, lockUpPct = 100f, turbineRpm = 1900)) { 2200 to 80 }.size > 15)
        assertEquals(2, drive(60, TcuSnapshot(atfC = 80, lockUpPct = 100f, turbineRpm = 2190)) { 2200 to 80 }.size)
    }

    @Test fun theServiceAsksIt() {
        val s = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        for (call in listOf("tcuCalm.sample(", "tcuCalm.due(", "tcuCalm.read()")) assertTrue(call, call in s)
        assertFalse(TcuCalm.unusual(TcuSnapshot(), EcuSnapshot()))
    }
}

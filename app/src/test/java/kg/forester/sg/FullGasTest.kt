package kg.forester.sg

import kg.forester.sg.service.PerfCalc
import kg.forester.sg.service.PullFinder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One rule of full gas for the runs, the spool test and the pulls found in a log. */
class FullGasTest {
    @Test fun thePedalDownOrNearlyDownWithTheThrottleOpen() {
        assertTrue(PerfCalc.fullGas(95f, null))
        assertTrue(PerfCalc.fullGas(91f, 100f))
        assertFalse("the throttle still opening", PerfCalc.fullGas(91f, 80f))
        assertFalse("a throttle wide open at part pedal is the ECU's doing", PerfCalc.fullGas(60f, 100f))
        assertFalse(PerfCalc.fullGas(91f, null))
        // a cable throttle, no pedal sensor
        assertTrue(PerfCalc.fullGas(null, 90f))
        assertFalse(PerfCalc.fullGas(null, 89f))
        assertFalse(PerfCalc.fullGas(null, null))
        // limp mode: the pedal down is full gas asked for, whatever the plate does
        assertTrue(PerfCalc.fullGas(100f, 30f))
        assertTrue(PerfCalc.fullGas(90f, null, slack = 5f))
    }

    /** A real first-gear pull, rows of 102 ms (RomRaider log of 2026-10-13): the pedal at 87-98 %, wheelspin on the way. */
    @Test fun theFirstGearPullOfARealLogIsFound() {
        val rows = listOf(
            4854 to (69.80f to 41.96f), 4718 to (81.57f to 84.31f), 4046 to (81.57f to 87.45f), 3448 to (87.45f to 94.90f),
            3865 to (90.98f to 100f), 4060 to (90.98f to 100f), 4220 to (90.98f to 100f), 4387 to (90.59f to 100f),
            4488 to (90.59f to 100f), 4613 to (90.20f to 100f), 4642 to (91.37f to 100f), 4616 to (92.94f to 100f),
            4773 to (94.90f to 100f), 4650 to (94.90f to 100f), 4540 to (94.90f to 100f), 4613 to (96.08f to 100f),
            5200 to (97.25f to 100f), 5352 to (97.25f to 100f), 5533 to (98.04f to 100f), 5927 to (98.43f to 100f),
            6139 to (98.04f to 100f), 6284 to (98.04f to 100f), 6555 to (97.65f to 100f), 6838 to (96.08f to 100f),
            7066 to (0f to 49.02f), 6779 to (0f to 12.94f),
        )
        val f = PullFinder.find(
            DoubleArray(rows.size) { it * 0.102 }, FloatArray(rows.size) { rows[it].first.toFloat() },
            FloatArray(rows.size) { rows[it].second.first }, FloatArray(rows.size) { rows[it].second.second },
        )!!
        assertEquals(1, f.pulls.size)
        assertEquals(3448f, f.pulls[0].rpmFrom, 0f)
        assertEquals(6838f, f.pulls[0].rpmTo, 0f)
        assertEquals(2.04, f.pulls[0].seconds, 0.01)
    }
}

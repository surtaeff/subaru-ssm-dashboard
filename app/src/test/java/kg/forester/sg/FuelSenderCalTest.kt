package kg.forester.sg

import kg.forester.sg.service.FuelSensorCal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FuelSenderCalTest {
    private val tank = 60.0

    // Михаил's SG USDM: the refills taught the sender from full down to 24 l only (few stops with the tank low)
    private val topHalf = listOf(1.0 to 60.0, 1.3 to 50.0, 1.6 to 40.0, 1.9 to 31.0, 2.1 to 24.0)

    @Test fun pastTheLastPointTheLevelGoesOnDown() {
        // the tank nearly empty, the sender well past the lowest point learnt: not 24 l (40 %) any more
        val l = FuelSensorCal.litresAt(2.7, topHalf, marked = false, tankL = tank)!!
        assertEquals(4.6, l, 2.0)
        assertEquals(0.0, FuelSensorCal.litresAt(3.5, topHalf, marked = false, tankL = tank)!!, 0.001)
        // the other end stays within the tank
        assertEquals(60.0, FuelSensorCal.litresAt(0.5, topHalf, marked = false, tankL = tank)!!, 0.001)
    }

    @Test fun betweenPointsOnAStraightLine() {
        assertEquals(45.0, FuelSensorCal.litresAt(1.45, topHalf, marked = false, tankL = tank)!!, 0.001)
        assertEquals(24.0, FuelSensorCal.litresAt(2.1, topHalf, marked = false, tankL = tank)!!, 0.001)
    }

    @Test fun twoMarksAreEnough() {
        val marks = listOf(1.0 to 60.0, 3.2 to 0.0)
        val pts = FuelSensorCal.points(emptyList(), marks, 0.1)
        assertEquals(30.0, FuelSensorCal.litresAt(2.1, pts, marked = true, tankL = tank)!!, 0.001)
        // the refills alone need three points over a third of the tank
        assertNull(FuelSensorCal.litresAt(2.1, pts, marked = false, tankL = tank))
        assertNull(FuelSensorCal.litresAt(2.1, listOf(1.0 to 60.0, 1.1 to 57.0, 1.2 to 54.0), marked = false, tankL = tank))
    }

    @Test fun aMarkWinsOverWhatTheRefillsTaughtNearIt() {
        // the count from the refills said 24 l at 2.1, the driver ran it dry there
        val pts = FuelSensorCal.points(topHalf, listOf(2.12 to 2.0), 0.1)
        assertEquals(listOf(1.0, 1.3, 1.6, 1.9, 2.12), pts.map { it.first })
        assertEquals(2.0, FuelSensorCal.litresAt(2.12, pts, marked = true, tankL = tank)!!, 0.001)
    }

    @Test fun aSenderThatDoesNotReadStraightKeepsToTheEnds() {
        // the end segment goes the other way than the whole: no extrapolation that would run off
        val odd = listOf(1.0 to 60.0, 1.5 to 40.0, 2.0 to 20.0, 2.2 to 26.0)
        assertEquals(26.0, FuelSensorCal.litresAt(2.8, odd, marked = false, tankL = tank)!!, 0.001)
    }

    @Test fun marksRoundTrip() {
        val m = listOf(1.0 to 60.0, 3.25 to 0.0)
        assertEquals(m, FuelSensorCal.parseMarks(FuelSensorCal.formatMarks(m)))
        assertEquals(emptyList<Pair<Double, Double>>(), FuelSensorCal.parseMarks(""))
    }
}

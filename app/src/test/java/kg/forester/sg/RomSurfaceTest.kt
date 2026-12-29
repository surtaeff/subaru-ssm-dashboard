package kg.forester.sg

import kg.forester.sg.rom.RomSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The table as a surface: turned by a finger, the cell under a tap found again. */
class RomSurfaceTest {
    private val hill = DoubleArray(5 * 4) { i -> val x = i % 5; val y = i / 5; 10.0 + 3 * x + 2 * y }
    private val s = RomSurface(5, 4, hill)
    private fun spots(turn: Float = -35f, tilt: Float = 35f, w: Float = 800f, h: Float = 500f) = s.spots(RomSurface.Look(turn, tilt), w, h)

    @Test fun theLowestIsNothingAndTheHighestIsOne() {
        assertEquals(0f, s.heat[0], 1e-6f)
        assertEquals(1f, s.heat[19], 1e-6f)
    }

    /** A table of one value, or with a cell that is no number, has no hill but is still drawn. */
    @Test fun aFlatTableIsDrawnInTheMiddle() {
        assertTrue(RomSurface(3, 3, DoubleArray(9) { 7.0 }).heat.all { it == .5f })
        val odd = RomSurface(2, 2, doubleArrayOf(1.0, Double.NaN, 3.0, 2.0)).heat
        assertEquals(listOf(0f, 0f, 1f, .5f), odd.toList())
    }

    /** Whichever way it is turned, all of it is on the screen. */
    @Test fun itNeverLeavesTheScreen() {
        for (turn in -180..180 step 15) for (tilt in 10..85 step 15) for ((w, h) in listOf(800f to 500f, 300f to 700f, 1200f to 200f)) {
            for (p in listOf(spots(turn.toFloat(), tilt.toFloat(), w, h), s.floor(RomSurface.Look(turn.toFloat(), tilt.toFloat()), w, h))) {
                assertTrue("$turn $tilt $w", p.x.all { it in 0f..w } && p.y.all { it in 0f..h })
            }
        }
    }

    /** And it isn't a dot in the middle of it either. */
    @Test fun itFillsTheScreen() {
        val p = spots()
        assertTrue(p.x.max() - p.x.min() > 400f)
    }

    /** Looked at from the front, columns go to the right, the last line is the nearest, higher values stand higher. */
    @Test fun fromTheFrontItLiesAsTheTableDoes() {
        val p = spots(turn = 0f, tilt = 40f)
        assertTrue(p.x[0] < p.x[4])
        assertTrue(p.depth[15] > p.depth[0])
        val flat = RomSurface(5, 4, DoubleArray(20) { if (it == 7) 1.0 else 0.0 }).spots(RomSurface.Look(0f, 40f), 800f, 500f)
        assertTrue(flat.y[7] < flat.y[6])
        assertTrue(flat.y[19] > flat.y[4])
    }

    @Test fun whatIsFartherIsDrawnFirst() {
        for (turn in listOf(0f, 60f, 135f, -120f)) {
            val o = s.order(RomSurface.Look(turn, 35f))
            assertEquals((0 until 3).flatMap { r -> (0 until 4).map { r * 5 + it } }.toSet(), o.toSet())
            assertEquals(12, o.size)
            fun ground(i: Int) = s.floorDepth(RomSurface.Look(turn, 35f), i)
            assertTrue("$turn", o.zipWithNext().all { (a, b) -> ground(a) <= ground(b) + 1e-4f })
        }
    }

    @Test fun aTapFindsItsCell() {
        val p = spots()
        for (i in 0 until 20) assertEquals(i, s.at(p, p.x[i] + 2f, p.y[i] - 2f, 40f))
        assertNull(s.at(p, -500f, -500f, 40f))
    }

    /** A finger to the right turns it to the right, down tips it towards the eye; it can't be looked at from below. */
    @Test fun aFingerTurnsIt() {
        val a = RomSurface.Look(0f, 40f)
        assertTrue(a.drawn(50f, 0f).turn != 0f)
        assertEquals(40f, a.drawn(50f, 0f).tilt, 0f)
        assertTrue(a.drawn(0f, 50f).tilt > 40f)
        assertEquals(RomSurface.Look.MOST, a.drawn(0f, 5000f).tilt, 0f)
        assertEquals(RomSurface.Look.LEAST, a.drawn(0f, -5000f).tilt, 0f)
        assertTrue(a.drawn(100_000f, 0f).turn in -180f..180f)
        // the near side follows the finger
        val near = 17
        assertTrue(s.spots(a.drawn(30f, 0f), 800f, 500f).x[near] > s.spots(a, 800f, 500f).x[near])
    }
}

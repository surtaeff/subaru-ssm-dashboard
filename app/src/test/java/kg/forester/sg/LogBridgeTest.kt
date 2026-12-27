package kg.forester.sg

import kg.forester.sg.data.LogBlocks
import kg.forester.sg.data.logHoles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gearbox's columns are filled only beside its own reads, 5 to 45 s apart (beta28): on a zoomed-out chart each read was
 * a lone dot (Lehamen, 2026-12-27). A thin line now goes from read to read, but not over a pause of the log itself.
 */
class LogBridgeTest {
    /** Twelve rows a second for [seconds], a read of the gearbox every [every] s standing for 3 s. */
    private fun log(seconds: Int, every: Int, pauseAt: Int = -1): Pair<DoubleArray, FloatArray> {
        val t = DoubleArray(seconds * 12)
        var shift = 0.0
        for (i in t.indices) { if (pauseAt >= 0 && i == pauseAt * 12) shift = 60.0; t[i] = i / 12.0 + shift }
        return t to FloatArray(t.size) { i -> if ((i / 12) % every < 3) 40f + (i / 12) / every else Float.NaN }
    }

    private fun span(p: FloatArray) = p[0].toInt()..p[p.size - 3].toInt()

    @Test fun theReadsAreJoined() {
        val (t, v) = log(600, 15)
        val b = LogBlocks(v, logHoles(t, 1.0))
        assertEquals("a piece for each read, as before", 40, b.pieces(t, 0, t.size, 0.0, 600.0, 400f).size)
        val one = b.pieces(t, 0, t.size, 0.0, 600.0, 400f, bridge = true).single()
        assertEquals("from the first read to the last", 0, span(one).first)
        assertTrue("${span(one)}", span(one).last >= 390)
        assertEquals("only values that were read", (40..79).map { it.toFloat() }.toSet(), one.toList().chunked(3).flatMap { it.drop(1) }.toSet())
    }

    @Test fun aPauseOfTheLogStaysAGap() {
        for (pauseAt in listOf(300, 306, 310)) { // in the middle of a read, and among empty cells
            val (t, v) = log(600, 15, pauseAt)
            val b = LogBlocks(v, logHoles(t, 1.0))
            val p = b.pieces(t, 0, t.size, 0.0, 660.0, 400f, bridge = true)
            assertEquals("a pause at $pauseAt s", 2, p.size)
            assertTrue(span(p[1]).first - span(p[0]).last >= 60 * 400 / 660 - 1)
        }
    }

    @Test fun aFullColumnIsTheSameEitherWay() {
        val (t, v) = log(600, 3, 200)
        val b = LogBlocks(v, logHoles(t, 1.0))
        assertEquals(b.pieces(t, 5, t.size, 0.0, 660.0, 300f).map { it.toList() }, b.pieces(t, 5, t.size, 0.0, 660.0, 300f, bridge = true).map { it.toList() })
    }
}

package kg.forester.sg

import kg.forester.sg.data.TileScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scale of the styled cards: round ticks, segments that light at their middle, numbers that never overlap. */
class TileScaleTest {
    private fun majors(min: Float, max: Float, n: Int = 5) = TileScale.ticks(min, max, n).filter { it.major }.map { it.value }
    private fun minors(min: Float, max: Float, n: Int = 5) = TileScale.ticks(min, max, n).filter { !it.major }.map { it.value }

    @Test fun roundSteps() {
        assertEquals(20f, TileScale.step(0f, 100f), 0f)
        assertEquals(20f, TileScale.step(40f, 110f), 0f) // the coolant card
        assertEquals(10f, TileScale.step(-25f, 25f), 0f) // the trims
        assertEquals(2f, TileScale.step(10f, 20f), 0f) // AFR
        assertEquals(0.5f, TileScale.step(0f, 2.2f), 1e-6f) // boost, bar
        assertEquals(2.5f, TileScale.step(0f, 12f, 5), 1e-6f)
        assertEquals(1000f, TileScale.step(0f, 7000f, 7), 0f)
        assertEquals(0f, TileScale.step(5f, 5f), 0f)
        assertEquals(0f, TileScale.step(5f, 1f), 0f)
    }

    @Test fun ticksOnRoundValuesWithHalvesBetween() {
        assertEquals(listOf(0f, 20f, 40f, 60f, 80f, 100f), majors(0f, 100f))
        assertEquals(listOf(10f, 30f, 50f, 70f, 90f), minors(0f, 100f))
        assertEquals(listOf(40f, 60f, 80f, 100f), majors(40f, 110f))
        assertEquals(listOf(50f, 70f, 90f, 110f), minors(40f, 110f))
        // the ends of the trims' scale are halves: minor ticks, no numbers there
        assertEquals(listOf(-20f, -10f, 0f, 10f, 20f), majors(-25f, 25f))
        assertTrue(minors(-25f, 25f).containsAll(listOf(-25f, 25f)))
        assertTrue(TileScale.ticks(3f, 3f).isEmpty())
    }

    @Test fun ticksAreInOrderAndAtTheirFractions() {
        val t = TileScale.ticks(-20f, 70f)
        assertEquals(t.sortedBy { it.value }, t)
        for (k in t) assertEquals((k.value + 20f) / 90f, k.frac, 1e-5f)
    }

    @Test fun noFloatDustInTheNumbers() {
        val t = TileScale.ticks(0f, 0.3f, 3)
        val step = TileScale.step(0f, 0.3f, 3)
        val us = java.util.Locale.US
        assertEquals(listOf("0.0", "0.1", "0.2", "0.3"), t.filter { it.major }.map { TileScale.label(it.value, step, us) })
        assertEquals("0", TileScale.label(-0.0001f, 1f, us))
        assertEquals("0.0", TileScale.label(-0.01f, 0.5f, us))
        assertEquals("1.25", TileScale.label(1.25f, 0.25f, us))
        assertEquals("-10", TileScale.label(-10f, 10f, us))
    }

    /** The scale's numbers with the same decimal sign as the card's number over them («14,5» on a Russian unit). */
    @Test fun numbersInTheUnitsLanguage() {
        val ru = java.util.Locale("ru", "RU")
        assertEquals("12,5", TileScale.label(12.5f, 2.5f, ru))
        assertEquals("-0,5", TileScale.label(-0.5f, 0.5f, ru))
        assertEquals("0,0", TileScale.label(-0.01f, 0.5f, ru))
        assertEquals(String.format(ru, "%.1f", 14.5f).substring(2, 3), TileScale.label(0.5f, 0.5f, ru).substring(1, 2))
    }

    @Test fun decimalsFollowTheStep() {
        assertEquals(0, TileScale.decimals(20f))
        assertEquals(1, TileScale.decimals(0.5f))
        assertEquals(1, TileScale.decimals(2.5f))
        assertEquals(2, TileScale.decimals(0.25f))
        assertEquals(0, TileScale.decimals(0f))
    }

    @Test fun aSegmentLightsAtItsMiddle() {
        assertEquals(0, TileScale.lit(null, 10))
        assertEquals(0, TileScale.lit(Float.NaN, 10))
        assertEquals(0, TileScale.lit(0f, 10))
        assertEquals(0, TileScale.lit(0.049f, 10))
        assertEquals(1, TileScale.lit(0.05f, 10))
        assertEquals(1, TileScale.lit(0.149f, 10))
        assertEquals(2, TileScale.lit(0.15f, 10))
        assertEquals(10, TileScale.lit(1f, 10))
        assertEquals(10, TileScale.lit(7f, 10))
        assertEquals(0, TileScale.lit(-3f, 10))
        assertEquals(0, TileScale.lit(0.5f, 0))
    }

    @Test fun segmentsByPitchWithinBounds() {
        assertEquals(30, TileScale.segments(210f, 7f))
        assertEquals(8, TileScale.segments(20f, 7f))
        assertEquals(48, TileScale.segments(2000f, 7f))
        assertEquals(8, TileScale.segments(0f, 7f))
    }

    @Test fun ticksFallOnTheEdgesBetweenSegments() {
        val fifths = listOf(0f, 0.2f, 0.4f, 0.6f, 0.8f, 1f)
        val n = TileScale.alignedSegments(300f, 7f, fifths)
        assertEquals("near the natural 42 and a multiple of five", 40, n)
        val thirds = listOf(0f, 1f / 3f, 2f / 3f, 1f)
        assertEquals(0, TileScale.alignedSegments(300f, 7f, thirds) % 3)
        // the coolant card: 40…110 by 20, ticks at 0, 2/7, 4/7, 6/7
        val coolant = TileScale.ticks(40f, 110f).filter { it.major }.map { it.frac }
        val m = TileScale.alignedSegments(260f, 7f, coolant)
        for (f in coolant) assertEquals(Math.round(f * m).toFloat(), f * m, 1e-3f)
        // no ticks: the natural count
        assertEquals(TileScale.segments(300f, 7f), TileScale.alignedSegments(300f, 7f, emptyList()))
    }

    @Test fun theWarningZoneByTheSegmentsMiddle() {
        val zone = (0 until 10).filter { TileScale.inZone(it, 10, 0f, 100f, 80f, null, null) }
        assertEquals(listOf(8, 9), zone)
        assertEquals(listOf(0), (0 until 10).filter { TileScale.inZone(it, 10, 10f, 15f, null, 10.6f, null) })
        assertEquals(listOf(0, 9), (0 until 10).filter { TileScale.inZone(it, 10, -25f, 25f, null, null, 20f) })
        assertTrue((0 until 10).none { TileScale.inZone(it, 10, 0f, 100f, null, null, null) })
    }

    @Test fun labelsKeepApartAndInside() {
        // three labels 30 wide at 0, 50 and 100 of a 100 wide scale: the ends lean in, the middle one would touch both
        val out = TileScale.fitLabels(listOf(0f, 50f, 100f), listOf(30f, 30f, 30f), 100f, 6f)
        assertEquals(0f, out[0]!!, 0f)
        assertNull(out[1])
        assertEquals(70f, out[2]!!, 0f)
        // with room, each centred on its tick
        val wide = TileScale.fitLabels(listOf(0f, 100f, 200f), listOf(20f, 20f, 20f), 200f, 6f)
        assertEquals(listOf(0f, 90f, 180f), wide)
        // one wider than the scale isn't drawn
        assertNull(TileScale.fitLabels(listOf(10f), listOf(50f), 40f, 6f)[0])
    }

    @Test fun barsGrowFromZeroWhereTheScaleHasIt() {
        assertEquals(0.5f, TileScale.origin(-20f, 20f), 1e-6f)      // a trim lights from the middle
        assertEquals(1f, TileScale.origin(-10f, 0f), 1e-6f)         // knock from the right end
        assertEquals(0f, TileScale.origin(10f, 15f), 0f)            // a voltage from its start
        assertEquals(0f, TileScale.origin(0f, 100f), 0f)
        assertEquals(0.4f, TileScale.origin(-40f, 60f), 1e-6f)
        assertEquals(0f, TileScale.origin(5f, 5f), 0f)              // no scale: the start
        val n = 40
        val from = TileScale.lit(TileScale.origin(-20f, 20f), n)
        assertEquals(20, from)
        // −2.6 % lights the three segments just left of the middle, +5 % the five right of it, 0 none
        val minus = TileScale.lit((-2.6f + 20f) / 40f, n)
        assertEquals(listOf(17, 18, 19), (0 until n).filter { TileScale.isLit(it, minus, from) })
        val plus = TileScale.lit((5f + 20f) / 40f, n)
        assertEquals(listOf(20, 21, 22, 23, 24), (0 until n).filter { TileScale.isLit(it, plus, from) })
        assertTrue((0 until n).none { TileScale.isLit(it, from, from) })
        // from the start it is the plain count
        assertEquals(listOf(0, 1, 2), (0 until 10).filter { TileScale.isLit(it, 3, 0) })
    }
}

package kg.forester.sg

import kg.forester.sg.data.TripStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The trip's average of a card value, beside its min and max. */
class TripStatsTest {
    @Test fun averageOfWhatCame() {
        val s = TripStats()
        assertNull(s.avg("afr"))
        listOf(14.7f, 12.1f, 15.2f).forEach { s.add("afr", it) }
        assertEquals((14.7f + 12.1f + 15.2f) / 3f, s.avg("afr")!!, 1e-5f)
        assertNull(s.avg("boost"))
    }

    @Test fun noReadingIsNoSample() {
        val s = TripStats()
        s.add("coolant", 80f)
        s.add("coolant", null)
        s.add("coolant", Float.NaN)
        s.add("coolant", Float.POSITIVE_INFINITY)
        s.add("coolant", 90f)
        assertEquals(85f, s.avg("coolant")!!, 0f)
    }

    @Test fun aLongTripKeepsItsPrecision() {
        val s = TripStats()
        // ten hours of 20 samples a second
        repeat(720_000) { s.add("battery", if (it % 2 == 0) 14.1f else 14.3f) }
        assertEquals(14.2f, s.avg("battery")!!, 1e-4f)
    }

    @Test fun allAveragesAndANewTrip() {
        val s = TripStats()
        s.add("a", 1f); s.add("b", 3f); s.add("b", 5f)
        assertEquals(mapOf("a" to 1f, "b" to 4f), s.averages())
        s.reset()
        assertTrue(s.averages().isEmpty())
        assertNull(s.avg("b"))
    }
}

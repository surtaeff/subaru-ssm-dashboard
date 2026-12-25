package kg.forester.sg

import kg.forester.sg.service.DynoPoll
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.Peaks
import kg.forester.sg.ssm.EcuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The trip's marks and the driver's own alarms in a pull on the dyno's fast poll (beta28): up to beta27 they waited up to 6 s. */
class Beta28UiDynoTest {

    private val full = EcuSnapshot(timeMs = 1000L, rpm = 2500, speedKmh = 60, throttlePct = 20f, mapKpa = 110f, atmKpa = 95f, mafGs = 20f, lambda = 1f, coolantC = 90, knockDeg = 0f)

    @Test fun aShortFrameIsFreshForWhatItRead() {
        val short = EcuSnapshot(timeMs = 2000L, rpm = 6000, speedKmh = 80, throttlePct = 100f, mapKpa = 220f)
        assertEquals(setOf("rpm", "speed", "throttle", "map", "boost", "gaugeKpa"), DynoPoll.freshIds(short, null, null, ownMap = false))
        // the ROM's own pressure is what is shown: the byte alone brings nothing fresh
        assertEquals(setOf("rpm", "speed", "throttle"), DynoPoll.freshIds(short, null, null, ownMap = true))
        val own = DynoPoll.freshIds(short, "E39", "E90", ownMap = true)
        assertTrue(own.containsAll(setOf("boost", "knock", "fbkc", "rr:E39", "rr:E90")))
        assertFalse(DynoPoll.isFresh("coolant", own))
        assertFalse(DynoPoll.isFresh("load", own))
        // what doesn't come from the ECU is of now in any frame
        for (id in listOf("gps", "box_1", "can_oil")) assertTrue(id, DynoPoll.isFresh(id, own))
    }

    @Test fun aPullsPeakIsInTheMarks() {
        val short = EcuSnapshot(timeMs = 3000L, rpm = 6400, speedKmh = 90, throttlePct = 100f, mapKpa = 215f)
        val m = DynoPoll.merge(full, short)
        val p = EngineGuard.peaksWith(EngineGuard.peaksWith(Peaks(), full, null), m, null, merged = true)
        assertEquals(6400, p.rpm)
        assertEquals(90, p.speedKmh)
        assertEquals(1.2f, p.boostBar!!, 1e-4f)
        // the load of an old MAF at a fresh rpm and an old mixture «under boost» are nobody's reading
        assertEquals(full.loadGRev!!, p.loadGRev!!, 0f)
        assertNull(p.leanAfrUnderBoost)
        assertEquals(20f, p.mafGs!!, 0f)
    }

    @Test fun theRangesTakeOnlyWhatIsFresh() {
        val old = mapOf("rpm" to (800f to 2500f), "load" to (0.3f to 0.5f))
        val now = mapOf<String, Float?>("rpm" to 6400f, "load" to 0.1f, "boost" to 1.2f, "speed" to null)
        val r = EngineGuard.rangeWith(old, now, fresh = setOf("rpm", "boost", "speed"))
        assertEquals(800f to 6400f, r["rpm"])
        assertEquals(0.3f to 0.5f, r["load"])
        assertEquals(1.2f to 1.2f, r["boost"])
        assertFalse("speed" in r)
        // a full read: all of it
        assertEquals(0.1f to 0.5f, EngineGuard.rangeWith(old, now)["load"])
    }
}

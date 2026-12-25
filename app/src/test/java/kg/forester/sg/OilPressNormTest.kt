package kg.forester.sg

import kg.forester.sg.data.BoxRoles
import kg.forester.sg.data.CarKind
import kg.forester.sg.data.OilPressNorm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The oil pressure usual for another make's car: a Subaru's factory limits are not its own. */
class OilPressNormTest {
    private var t = 1_000_000L

    /** [seconds] at [rpm] with [bar], ten readings a second; the last answer. */
    private fun OilPressNorm.run(seconds: Int, rpm: Int, bar: Float, warm: Boolean = true): Float? {
        var last: Float? = null
        repeat(seconds * 10) { t += 100; last = sample(t, rpm, bar, warm) }
        return last
    }

    @Test fun learnsByRpmAndTellsWhenFarUnderIt() {
        val n = OilPressNorm()
        n.forCar("VIN oil")
        n.run(60, 800, 1.2f)
        assertNull(n.usual(800)) // a minute is too little to know
        n.run(90, 800, 1.2f)
        n.run(150, 3000, 4f)
        assertEquals(1.2f, n.usual(800)!!, 0.01f)
        assertEquals(4f, n.usual(3100)!!, 0.01f)
        assertNull(n.usual(2000))
        // 1.2 bar is fine at idle and far too little at 3000
        assertNull(n.run(10, 800, 1.2f))
        assertNull(n.run(4, 3000, 1.2f))
        assertEquals(4f, n.run(3, 3000, 1.2f)!!, 0.01f)
        // where nothing is known, nothing is said
        assertNull(n.run(10, 2000, 0.6f))
    }

    /** 0.6 bar at 3000 on warm oil is wrong in any engine: it must not become the usual pressure of this one. */
    @Test fun aPressureNoEngineRunsWithIsNotLearned() {
        val n = OilPressNorm()
        n.run(300, 3000, 0.6f)
        assertNull(n.usual(3000))
        assertTrue(OilPressNorm.tooLow(3000, 0.6f))
        // a two-stage pump at cruise, and any engine at idle
        assertFalse(OilPressNorm.tooLow(3000, 1.2f))
        assertFalse(OilPressNorm.tooLow(750, 0.6f))
        n.run(150, 800, 0.6f)
        assertEquals(0.6f, n.usual(800)!!, 0.01f)
    }

    @Test fun hotOilIsNoAlarmAndAFallingPressureIsNoNewNorm() {
        val n = OilPressNorm()
        n.run(200, 3000, 4f)
        assertNull(n.run(60, 3000, 2.8f)) // hot after the hills
        assertNull(n.run(600, 3000, 2.8f))
        assertEquals(4f, n.usual(3000)!!, 0.01f)
        assertNotNull(n.run(10, 3000, 2.0f))
    }

    @Test fun coldOilSaysNothing() {
        val n = OilPressNorm()
        n.run(300, 800, 5f, warm = false)
        assertNull(n.usual(800))
        n.run(200, 800, 1.2f)
        assertNull(n.run(20, 800, 0.5f, warm = false))
    }

    @Test fun aGapStartsTheFiveSecondsAnew() {
        val n = OilPressNorm()
        n.run(200, 800, 1.2f)
        assertNull(n.run(4, 800, 0.5f))
        t += 60_000
        assertNull(n.run(3, 800, 0.5f))
        assertNotNull(n.run(4, 800, 0.5f))
    }

    @Test fun theRoleSaysWhatItJudgesBy() {
        val was = CarKind.other.value
        try {
            CarKind.other.value = false
            assertTrue("заводской нормы" in BoxRoles.meaning("oilP"))
            CarKind.other.value = true
            assertFalse("заводской нормы" in BoxRoles.meaning("oilP"))
        } finally { CarKind.other.value = was }
    }

    @Test fun keptBetweenDrivesAndForgottenWithTheCar() {
        val n = OilPressNorm()
        n.forCar("VIN1 a")
        val before = n.revision
        n.run(200, 800, 1.2f)
        assertEquals(true, n.revision > before)
        val back = OilPressNorm.parse(n.format())
        assertEquals("VIN1 a", back.car)
        assertEquals(1.2f, back.usual(800)!!, 0.01f)
        back.forCar("VIN1 a")
        assertNotNull(back.usual(800))
        back.forCar("VIN2 a")
        assertNull(back.usual(800))
        for (bad in listOf("", "x", "a\n1,2", "a\n" + "nan:nan,".repeat(12))) assertNull(OilPressNorm.parse(bad).usual(800))
    }
}

package kg.forester.sg

import kg.forester.sg.service.EngineGuard
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ui.Metrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «AVCS: одна сторона / обе стороны» (Ego, Enderold, group «Идеи» #1099–#1111). */
class AvcsSidesTest {
    @Test fun oneSideReadsNothingMore() {
        // the default keeps the poll as it was: the standard byte 0x3C only
        assertTrue(EngineGuard.avcsRoles(false).isEmpty())
        assertTrue(EcuParams.AVCS in EcuParams.pollAddresses)
    }

    @Test fun bothSidesAskTheLeftIntakeAndTheExhausts() {
        val r = EngineGuard.avcsRoles(true)
        // RomRaider's standard ids: P48 (0x3C) is the right intake, P49 the left one, P83/P84 the exhausts right/left
        assertEquals(mapOf("avcsInL" to "P49", "avcsExR" to "P83", "avcsExL" to "P84"), r)
    }

    @Test fun theStandardIdsAreTheOnesAfterTheRightIntake() {
        val defs = org.json.JSONObject(java.io.File("src/main/assets/romraider_ssm.json").readText()).getJSONArray("params")
        val byId = (0 until defs.length()).map { defs.getJSONObject(it) }.associateBy { it.getString("id") }
        fun addr(id: String) = byId.getValue(id).getJSONArray("a").getInt(0)
        assertEquals(EcuParams.AVCS, addr("P48"))
        assertTrue(byId.getValue("P48").getString("n").contains("Intake VVT Advance Angle Right"))
        assertEquals(0x3D, addr("P49"))
        assertTrue(byId.getValue("P49").getString("n").contains("Left"))
        assertTrue(byId.getValue("P83").getString("n").startsWith("Exhaust") && byId.getValue("P83").getString("n").endsWith("Right"))
        assertTrue(byId.getValue("P84").getString("n").startsWith("Exhaust") && byId.getValue("P84").getString("n").endsWith("Left"))
        // each behind its own capability bit, so an ECU without them never gets the extra addresses
        for (id in listOf("P49", "P83", "P84")) assertTrue(id, byId.getValue(id).has("cb"))
    }

    @Test fun cardLineShowsBothSidesAndTheGap() {
        assertNull(Metrics.avcsSidesText(null, 30f, null, null))
        assertEquals("впуск Л 30° П 29°", Metrics.avcsSidesText(30f, 29f, null, null))
        assertEquals("впуск Л 30° П 29° · выпуск Л 5° П 6°", Metrics.avcsSidesText(30f, 29f, 5f, 6f))
        assertEquals("впуск Л 30° П 16° · разница 14°", Metrics.avcsSidesText(30f, 16f, null, null))
        assertEquals("впуск Л 30° П —", Metrics.avcsSidesText(30f, null, null, null))
        assertEquals("вторую сторону ЭБУ не отдаёт", Metrics.avcsSidesText(null, 30f, null, null, othersMissing = true))
        assertEquals("впуск Л 0° П -1°", Metrics.avcsSidesText(0f, -1f, null, null, othersMissing = false))
        assertEquals(-14f, Metrics.avcsDiff(16f, 30f)!!, 0f)
        assertNull(Metrics.avcsDiff(null, 30f))
    }

    @Test fun theDifferenceMetricWarnsFromTenDegrees() {
        val d = Metrics.of("avcsDiff", emptyList())
        assertNotNull(d)
        assertFalse(d!!.warn(9f))
        assertTrue(d.warn(-10f))
        assertTrue(d.warn(14f))
        for (id in listOf("avcsL", "avcsExL", "avcsExR")) assertNotNull(id, Metrics.of(id, emptyList()))
    }

    private fun e(rpm: Int, speed: Int, c: Int = 90, thr: Float = 15f) = EcuSnapshot(rpm = rpm, speedKmh = speed, coolantC = c, throttlePct = thr)

    @Test fun sidesAreComparedOnlyInASteadyWarmState() {
        assertTrue(EngineGuard.camSteady(e(800, 0), 75))
        assertTrue(EngineGuard.camSteady(e(2500, 90), 75))
        // cold, a pull, a stop with the revs up, a lifted foot: the two sides may differ for a moment
        assertFalse(EngineGuard.camSteady(e(800, 0, c = 60), 75))
        assertFalse(EngineGuard.camSteady(e(5500, 120, thr = 100f), 75))
        assertFalse(EngineGuard.camSteady(e(2500, 90, thr = 80f), 75))
        assertFalse(EngineGuard.camSteady(e(2500, 0), 75))
        assertFalse(EngineGuard.camSteady(e(2000, 60, thr = 0f), 75))
        // a cold thermostat's warm line counts
        assertTrue(EngineGuard.camSteady(e(800, 0, c = 66), 64))
    }

    /** Which side is which, said with the cylinders: «левый» alone reads as the driver's side to some. */
    @Test fun theSidesAreNamedWithTheirCylinders() {
        val four = EngineGuard.camSkewText("выпускные", 63.5f, 81.9f, false)
        assertTrue(four, four.startsWith("Левый (цилиндры 2 и 4) и правый (цилиндры 1 и 3) выпускные распредвалы стоят по-разному: 64° и 82°"))
        assertTrue(EngineGuard.camSkewText("впускные", 10f, 30f, true).contains("цилиндры 2, 4, 6") )
        assertEquals(emptyList<String>(), EngineGuard.avcsSidesGiven(setOf("P48")))
        assertEquals(listOf("левый впускной", "правый выпускной", "левый выпускной"), EngineGuard.avcsSidesGiven(setOf("P49", "P83", "P84")))
    }

    /** The fine A/F trims (E82/E83…) stand in for the standard bytes only while they agree with them. */
    @Test fun fineTrimsOnlyWhereTheyAgree() {
        assertEquals(3.125f, EngineGuard.fineTrim(3.125f, 3.1f, 3f, true)!!, 1e-6f)
        assertEquals("a wrong address leaves the byte", 3.1f, EngineGuard.fineTrim(40f, 3.1f, 3f, true)!!, 1e-6f)
        assertEquals("junk", 3.1f, EngineGuard.fineTrim(Float.NaN, 3.1f, 3f, true)!!, 1e-6f)
        assertEquals(3.1f, EngineGuard.fineTrim(null, 3.1f, 3f, true)!!, 1e-6f)
        // the 2-byte formula's 0 is −0.000005: the checks for exactly 0 (learning reset, open loop) must still see 0
        val zero = (1024 * .04882812 - 50).toFloat()
        assertTrue(zero != 0f)
        assertEquals(0f, EngineGuard.fineTrim(zero, 0f, 1.6f, true)!!, 0f)
        assertTrue(EngineGuard.fineTrim(zero, 0f, 1.6f, true) == 0f)
        // no standard byte: only the ROM's own address
        assertEquals(2.5f, EngineGuard.fineTrim(2.5f, null, 3f, true)!!, 1e-6f)
        assertNull(EngineGuard.fineTrim(2.5f, null, 3f, false))
    }
}

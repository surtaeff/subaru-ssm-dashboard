package kg.forester.sg

import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.RomTrust
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.RomRaider
import kg.forester.sg.ssm.RrParam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The ROM's extended values held against the standard ones that measure the same. */
class RomTrustTest {
    private val base by lazy { RomRaider.parseBase(File("src/main/assets/romraider_ssm.json").readText()) }
    private fun rom(id: String): List<RrParam> = base.second.getValue(id)

    /** One connection: half a second between the reads, everything in one request. */
    private inner class Drive(romId: String, val list: List<RrParam> = rom(romId)) {
        val trust = RomTrust().also { it.start(romId) }
        var now = 1_000_000L
        /** What was dropped at which read, 1st read = 1. */
        var droppedAt = 0
        private var n = 0

        fun step(map: Float?, corr: Float = 0f, rpm: Int = 2000, stepMs: Long = 500, learn: Float = 1.5625f, vararg ext: Pair<String, Double>) {
            now += stepMs; n++
            trust.read(list, ext.toMap(), now)
            val e = EcuSnapshot(timeMs = now, rpm = rpm, mapKpa = map, atmKpa = 99f, afCorrPct = corr, afLearnPct = learn)
            if (trust.judge(e, now, list)) droppedAt = n
        }
    }

    /** NBRM9WKE, 5242164007: E51 0 kPa, E88 2440, E82 +103…+505 % at a warm idle of 27–37 kPa. */
    @Test fun aSetThatReadsOtherMemoryIsLeftOutWhole() {
        val d = Drive("5242164007")
        for (i in 0 until 60) d.step(27f + i % 11, corr = if (i % 2 == 0) 0f else 0.78f, rpm = 750, ext = arrayOf("E51" to 0.0, "E82" to 103.0 + i, "E39" to 0.0))
        // after 30 reads that took over 15 s, not before
        assertEquals(31, d.droppedAt)
        assertTrue(d.trust.dropped.containsAll(listOf("E51", "E88", "E82", "E39", "E41", "E59")))
        assertEquals(rom("5242164007").size, d.trust.dropped.size)
        assertTrue(d.trust.note, d.trust.note.contains("5242164007") && d.trust.note.contains("E51 0.0 against"))
        // the same ROM again keeps what was found, another car starts afresh
        assertFalse(d.trust.start("5242164007"))
        assertTrue(d.trust.dropped.isNotEmpty())
        assertTrue(d.trust.start("4D42594006"))
        assertTrue(d.trust.dropped.isEmpty())
    }

    /** The standard parameters of the same ECU and the driver's own addresses are not part of it. */
    @Test fun onlyTheRomsOwnValuesGo() {
        val own = rom("5242164007").first().copy(id = "C1", desc = "свой адрес")
        val std = base.first.first { it.id == "P7" }
        val d = Drive("5242164007", rom("5242164007") + own + std)
        for (i in 0 until 60) d.step(27f + i % 11, rpm = 750, ext = arrayOf("E51" to 0.0))
        assertTrue("E51" in d.trust.dropped)
        assertFalse("C1" in d.trust.dropped)
        assertFalse("P7" in d.trust.dropped)
    }

    /** MM4VK3FK, 746T4Z4J, BK7Y68V2: the two agree within a kPa or two, and by one read in a pull they don't. */
    @Test fun aRomThatAgreesStaysAsItIs() {
        val d = Drive("4D42594006")
        for (i in 0 until 1200) {
            val pull = i % 40 in 20..29
            val map = if (pull) 100f + (i % 40 - 20) * 12f else 30f + i % 7
            // read apart in the pull: one round of it late by 56 kPa, as in 746T4Z4J's
            val late = if (i % 40 == 22) 56.0 else 0.4
            d.step(map, corr = (i % 9) * 0.78f - 3f, ext = arrayOf("E51" to map - late, "E82" to (i % 9) * 0.78 - 2.9, "E83" to 1.7))
        }
        assertEquals(0, d.droppedAt)
        assertTrue(d.trust.dropped.isEmpty())
    }

    /** One slip in the base (E51 typed wrong) with the trims right: that value alone goes. */
    @Test fun oneWrongAddressCostsOneValue() {
        val d = Drive("4D42594006")
        for (i in 0 until 60) d.step(30f + i % 7, corr = (i % 9) * 0.78f - 3f, ext = arrayOf("E51" to 0.0, "E82" to (i % 9) * 0.78 - 2.9))
        assertEquals(setOf("E51"), d.trust.dropped)
        assertTrue(d.trust.note, d.trust.note.contains("only these"))
    }

    @Test fun whatProvesNothing() {
        // the engine stopped
        Drive("5242164007").let { d -> repeat(100) { i -> d.step(27f + i % 11, rpm = 0, ext = arrayOf("E51" to 0.0)) }; assertEquals(0, d.droppedAt) }
        // the standard byte at its top on a big turbo: the extended one is the right one there
        Drive("4D42594006").let { d -> repeat(100) { i -> d.step(255f, ext = arrayOf("E51" to 290.0 + i % 5)) }; assertEquals(0, d.droppedAt) }
        // a standard byte that never moves is itself the dead one
        Drive("4D42594006").let { d -> repeat(100) { i -> d.step(100f, ext = arrayOf("E51" to 35.0 + i % 5)) }; assertEquals(0, d.droppedAt) }
        // no standard one at all
        Drive("4D42594006").let { d -> repeat(100) { d.step(null, ext = arrayOf("E51" to 0.0)) }; assertEquals(0, d.droppedAt) }
        // an old value is no pair: read once, then the car went from idle to a pull
        Drive("4D42594006").let { d ->
            d.step(31f, ext = arrayOf("E51" to 31.0))
            repeat(100) { i -> d.step(150f + i % 5) }
            assertEquals(0, d.droppedAt)
        }
        // many reads in a short time: a pull at 20 a second is one event
        Drive("4D42594006").let { d -> repeat(100) { i -> d.step(150f + i % 5, stepMs = 50, ext = arrayOf("E51" to 100.0)) }; assertEquals(0, d.droppedAt) }
    }

    /** NTKFT86J, 4E44304006: P90 and P29 both 00 at a warm idle. Nothing is hidden, the journal says what would settle it. */
    @Test fun anIamOfZeroAsksForADrive() {
        val p90 = base.first.first { it.id == "P90" }
        val p29 = base.first.first { it.id == "P29" }
        val e = EcuSnapshot(rpm = 700, coolantC = 88, kcaDeg = 0f)
        val odd = EngineGuard.iamZeroNote("4E44304006", p90, -64f, p29, null, null, e)
        assertTrue(odd, "4E44304006" in odd && "learned timing" in odd && "impossible" in odd && "full pulls" in odd)
        val plain = EngineGuard.iamZeroNote("4E44304006", p90, 2f, p29, 0f, -1.4f, e)
        assertFalse(plain, "impossible" in plain)
        assertEquals(0f, EngineGuard.iamOf(0f, p90.units)!!, 0f)
    }

    /** A value that is no number, and a mended definition file of the driver's. */
    @Test fun nanIsOffAndAResetForgets() {
        val d = Drive("5242164007")
        for (i in 0 until 60) d.step(27f + i % 11, rpm = 750, ext = arrayOf("E51" to Double.NaN))
        assertTrue("E51" in d.trust.dropped)
        assertTrue(d.trust.reset())
        assertTrue(d.trust.dropped.isEmpty())
        assertFalse(d.trust.reset())
    }
}

package kg.forester.sg

import kg.forester.sg.service.Ssm1Values
import kg.forester.sg.ssm.SsmP1Client
import kg.forester.sg.ssm.SsmP1Defs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** C-04 (the F8 ROM ids FreeSSM lists) and C-05 (SSM1 values that stop answering go). */
class Ssm1FixesTest {
    private val base = SsmP1Defs.Base(File("src/main/assets/ssm1_engine.json").readText())
    private fun b(vararg x: Int) = ByteArray(x.size) { x[it].toByte() }

    @Test fun anF8IdIsTakenWhenItRepeatsAndFindsFreeSsmsEntry() {
        val (id, sure) = SsmP1Client.extractId(b(0x00, 0xF8, 0x14, 0x22, 0xF8, 0x14, 0x22))!!
        assertArrayEquals(b(0xF8, 0x14, 0x22), id)
        assertTrue(sure)
        // one sighting is no id (the same rule as a 7x head)
        assertNull(SsmP1Client.extractId(b(0xF8, 0x14, 0x22, 0x00, 0x00, 0x00)))
        val m = base.find("F81422")!!
        assertTrue(m.exact)
        assertEquals(0xF8, m.rom.b1)
        assertTrue(m.rom.name, m.rom.name.startsWith("1989"))
        // another first byte with the high bit (a stray data byte) is still nothing
        assertNull(SsmP1Client.extractId(b(0xF2, 0x14, 0x22, 0xF2, 0x14, 0x22)))
    }

    @Test fun theBe0000PlaceholderStaysUnmatched() {
        // FreeSSM: «no real RomID, depends on SSM protocol (SSM0pre88)»
        assertNull(SsmP1Client.extractId(b(0xBE, 0x00, 0x00, 0xBE, 0x00, 0x00)))
        // the 7x ids as before
        assertArrayEquals(b(0x72, 0x34, 0x25), SsmP1Client.extractId(b(0x13, 0x09, 0x55, 0x72, 0x34, 0x25, 0x72, 0x34, 0x25))!!.first)
    }

    @Test fun aFastValueGoesAfterTwoFailedReads() {
        val v = Ssm1Values()
        val fast = setOf("MB_EREV")
        val asked = fast + "MB_TW"
        v.read("MB_EREV", 2500.0); v.read("MB_TW", 85.0)
        assertEquals(2500.0, v.fresh(fast, asked)["MB_EREV"]!!, 0.0)
        v.read("MB_EREV", null)
        // one failed read: kept (SSM1 drops a byte now and then)
        assertEquals(2500.0, v.fresh(fast, asked)["MB_EREV"]!!, 0.0)
        v.read("MB_EREV", null)
        assertNull(v.fresh(fast, asked)["MB_EREV"])
        // back at the next good read
        v.read("MB_EREV", 900.0)
        assertEquals(900.0, v.fresh(fast, asked)["MB_EREV"]!!, 0.0)
    }

    @Test fun aSlowValueGoesAfterThreeFailedTurnsAndAnUntickedOneAtOnce() {
        val v = Ssm1Values()
        val fast = setOf("MB_EREV")
        v.read("MB_TW", 85.0); v.read("MB_ALPHA", 1.0)
        repeat(2) { v.read("MB_TW", null) }
        assertEquals(85.0, v.fresh(fast, setOf("MB_EREV", "MB_TW", "MB_ALPHA"))["MB_TW"]!!, 0.0)
        v.read("MB_TW", null)
        val now = v.fresh(fast, setOf("MB_EREV", "MB_TW", "MB_ALPHA"))
        assertNull(now["MB_TW"])
        assertEquals(1.0, now["MB_ALPHA"]!!, 0.0)
        // MB_ALPHA unticked: not read any more, not shown with its last value
        assertNull(v.fresh(fast, setOf("MB_EREV", "MB_TW"))["MB_ALPHA"])
    }

    @Test fun aByteTheConversionRefusesCountsAsFailed() {
        val v = Ssm1Values()
        v.read("MB_VSP", 60.0)
        v.read("MB_VSP", null); v.read("MB_VSP", null)
        assertNull(v.fresh(setOf("MB_VSP"), setOf("MB_VSP"))["MB_VSP"])
    }

    @Test fun theLoopUsesIt() {
        val svc = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue(svc.contains("if (raw == null) { values.read(mb.key, null); continue }"))
        assertTrue(svc.contains("val fresh = values.fresh(fastKeys, fastKeys + slow.map { it.first.key })"))
        assertTrue(svc.contains("kg.forester.sg.ssm.SsmP1Defs.snapshot(fresh, now)"))
    }
}

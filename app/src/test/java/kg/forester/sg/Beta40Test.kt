package kg.forester.sg

import kg.forester.sg.ecuflash.EcuFamily
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.SsmClient
import kg.forester.sg.ssm.TcuParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Beta40Test {
    /** Capability bytes with [bits] (byte index of the init, bit) set: made up, no unit's own. */
    private fun unit(vararg bits: Pair<Int, Int>): EcuInit {
        val c = ByteArray(32)
        for ((byte, bit) in bits) c[byte - 8] = (c[byte - 8].toInt() or (1 shl bit)).toByte()
        return EcuInit("A11111", "1122334455", c)
    }
    private val box = arrayOf(16 to 6, 16 to 5, 16 to 3, 16 to 0)

    /** One unit for the engine and the 4EAT: silent at 0x18, its init at 0x01 lists the transmission's values. */
    @Test fun aUnitThatRunsTheGearboxTooIsKnownByItsOwnList() {
        assertTrue(TcuParams.inEngine(0x01, unit(*box)))
        assertTrue(TcuParams.inEngine(0x02, unit(*box)))
        assertFalse("an ordinary engine unit has its transmission at 0x18", TcuParams.inEngine(SsmClient.ECU, unit(*box)))
        assertFalse("the same unit of a manual car", TcuParams.inEngine(0x01, unit(8 to 7, 8 to 6)))
        assertFalse("one flag alone is no gearbox", TcuParams.inEngine(0x01, unit(16 to 6)))
        assertFalse(TcuParams.inEngine(0x01, null))
        assertFalse("an init cut short", TcuParams.inEngine(0x01, EcuInit("A11111", "1122334455", ByteArray(4))))
        val read = TcuParams.supported(unit(*box))
        assertEquals(setOf(TcuParams.ATF_OLD, TcuParams.GEAR, TcuParams.LOCK_UP, TcuParams.TURBINE, TcuParams.RANGE), read.toSet())
    }

    /** Its values are asked of the engine unit, and its trouble codes stay the engine's: read twice, they would count double. */
    @Test fun theSharedUnitIsReadAtTheEnginesAddress() {
        val s = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        val poll = s.substring(s.indexOf("private suspend fun pollTcu("), s.indexOf("private fun tcuWanted()"))
        assertTrue("client.read(addrs, if (inEngine != null) SsmClient.ECU else SsmClient.TCU)" in poll)
        assertTrue("if (inEngine == null) tcuWatch.pollAlongside" in poll)
        assertEquals("only a unit of its own becomes the transmission's", 1, Regex("Repo\\.tcuInit\\.value = ").findAll(poll).count())
        assertTrue("a new connection may be another car", "tcuInEngine = null" in s.substring(0, s.indexOf("private suspend fun pollTcu(")).substringAfter("tcuAddrs = null; tcuMisses = 0"))
    }

    /** The first SH7055 units are flashed in another way: their method is not one of ours, whatever the chip is called. */
    @Test fun theEarlySh7055IsRefused() {
        assertNull(EcuFamily.of("fxt02", "SH7055"))
        assertNull(EcuFamily.of("wrx04", "SH7055"))
    }
}

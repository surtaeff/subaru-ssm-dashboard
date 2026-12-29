package kg.forester.sg

import kg.forester.sg.ecuflash.FlashChanges
import kg.forester.sg.rom.RomChecksum
import kg.forester.sg.rom.RomDefParser
import kg.forester.sg.rom.RomDefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/** What the driver reads before saying yes to the real write. */
class FlashChangesTest {
    private val xml = """
<rom>
  <romid><xmlid>TEST0001</xmlid><internalidaddress>2000</internalidaddress><internalidstring>TEST0001</internalidstring><ecuid>4212585106</ecuid>
    <memmodel>SH7058</memmodel><flashmethod>sti05</flashmethod><checksummodule>subarudbw</checksummodule></romid>
  <scaling name="RPM" units="RPM" toexpr="x" frexpr="x" format="%.0f" min="0" max="10000" inc="50" storagetype="float" endian="big" />
  <scaling name="Fix" storagetype="bloblist"><data name="disabled" value="01" /><data name="enabled" value="00" /></scaling>
  <table name="Rev Limit" category="Limits" type="2D" level="1" scaling="RPM" address="c0300">
    <table name="Load" type="Y Axis" elements="2" scaling="RPM" address="c0040" />
  </table>
  <table name="A Fix" category="Limits" type="1D" scaling="Fix" address="c0410" />
</rom>"""
    private val def = RomDefParser.parse(xml)!!.let { RomDefs.resolve(it, listOf(it)).def }

    private fun rom(change: (ByteBuffer) -> Unit = {}): ByteArray {
        val b = ByteArray(0x100000)
        "TEST0001".toByteArray().copyInto(b, 0x2000)
        val w = ByteBuffer.wrap(b)
        w.putFloat(0xC0040, 1f); w.putFloat(0xC0044, 2f); w.putFloat(0xC0300, 6700f); w.putFloat(0xC0304, 6650f); b[0xC0410] = 1
        for (i in 0 until 17) for (k in 0 until 3) w.putInt(0xFFB80 + i * 12 + k * 4, -1)
        w.putInt(0xFFB80, 0x2000); w.putInt(0xFFB84, 0x2FFF); w.putInt(0xFFB8C, 0xC0000); w.putInt(0xFFB90, 0xC0FFF)
        change(w); RomChecksum.fix(b)
        return b
    }

    @Test fun eachChangedTableIsNamedWithItsValues() {
        val (t, elsewhere) = FlashChanges.of(def, rom(), rom { it.putFloat(0xC0300, 7000f); it.putFloat(0xC0304, 6900f); it.put(0xC0410, 0) })
        assertEquals(listOf("A Fix", "Rev Limit"), t.map { it.table }.sorted())
        val limit = t.single { it.table == "Rev Limit" }
        assertEquals("2 6650…6700 RPM 6900…7000 RPM", "${limit.cells} ${limit.was} ${limit.now}")
        val fix = t.single { it.table == "A Fix" }
        assertEquals("1 disabled enabled", "${fix.cells} ${fix.was} ${fix.now}")
        // the new checksum is no change of the driver's
        assertEquals(0, elsewhere)
    }

    @Test fun onlyTheChangedCellsAreSpokenOf() {
        val limit = FlashChanges.of(def, rom(), rom { it.putFloat(0xC0304, 6900f) }).first.single()
        assertEquals("1 6650 RPM 6900 RPM", "${limit.cells} ${limit.was} ${limit.now}")
    }

    @Test fun aChangedAxisIsAChangeToo() {
        val (t, elsewhere) = FlashChanges.of(def, rom(), rom { it.putFloat(0xC0044, 3f) })
        assertTrue(t.map { it.table }.toString(), t.single().now.startsWith("3"))
        assertEquals(0, elsewhere)
    }

    @Test fun whatNoTableExplainsIsCounted() {
        val (t, elsewhere) = FlashChanges.of(def, rom(), rom { it.put(0x30000, 1); it.put(0x30001, 2) })
        assertTrue(t.isEmpty()); assertEquals(2, elsewhere)
    }
}

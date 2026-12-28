package kg.forester.sg

import kg.forester.sg.rom.RomChecksum
import kg.forester.sg.rom.RomDefParser
import kg.forester.sg.rom.RomDefs
import kg.forester.sg.rom.RomFiles
import kg.forester.sg.rom.RomSelection
import kg.forester.sg.rom.RomSession
import kg.forester.sg.rom.RomStorage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/** The ROM editor's core: ECUFlash definitions, tables, edits, the checksum. All on a made-up ROM, no real one is kept here. */
class RomEditTest {
    private val base = """
<!-- a base has no ROM of its own -->
<rom>
  <romid><xmlid>32BITBASE</xmlid><internalidaddress>2000</internalidaddress></romid>
  <scaling name="Boost" units="bar" toexpr="(x-760)*.001333224" frexpr="(x/.001333224)+760" format="%.2f" min="-1" max="2" inc=".01" storagetype="float" endian="big" />
  <scaling name="Timing" units="degrees" toexpr="(x*.3515625)-20" frexpr="(x+20)/.3515625" format="%.2f" min="-20" max="60" inc=".35" storagetype="uint8" endian="big" />
  <scaling name="RPM" units="RPM" toexpr="x" frexpr="x" format="%.0f" min="0" max="10000" inc="50" storagetype="float" endian="big" />
  <scaling name="Broken" units="?" toexpr="x*2" frexpr="x*2" format="%.0f" min="0" max="10" inc="1" storagetype="uint16" endian="big" />
  <scaling name="Fix" storagetype="bloblist"><data name="disabled" value="01" /><data name="enabled" value="00" /></scaling>
  <table name="Target Boost" category="Boost" type="3D" level="1" scaling="Boost">
    <table name="Throttle" type="X Axis" elements="3" scaling="RPM" />
    <table name="Engine Speed" type="Y Axis" elements="9" scaling="RPM" />
    <description>Desired boost.</description>
  </table>
  <table name="Base Timing" category="Ignition" type="3D" level="1" scaling="Timing" swapxy="true">
    <table name="Load" type="X Axis" elements="2" scaling="RPM" />
    <table name="Engine Speed" type="Y Axis" elements="3" scaling="RPM" />
  </table>
  <table name="Rev Limit" category="Limits" type="2D" level="1" scaling="RPM">
    <table name="Limit" type="Static Y Axis" elements="2"><data>On</data><data>Off</data></table>
  </table>
  <table name="Odd" category="Limits" type="1D" scaling="Broken" />
  <table name="A Fix" category="Limits" type="1D" scaling="Fix" description="Bypasses it." />
  <table name="Nowhere" category="Limits" type="1D" scaling="RPM" />
  <scaling name="Fine" units="%" toexpr="x*.5" frexpr="x/.5" format="%.1f" min="0" max="100" inc=".1" storagetype="uint8" endian="big" />
  <scaling name="Down" units="ms" toexpr="100-x*.5" frexpr="(100-x)/.5" format="%.1f" min="0" max="100" inc=".1" storagetype="uint8" endian="big" />
  <table name="Fine" category="Other" type="1D" scaling="Fine" />
  <table name="Down" category="Other" type="1D" scaling="Down" />
</rom>"""
    private val child = """
<rom>
  <romid><xmlid>TEST0001</xmlid><internalidaddress>2000</internalidaddress><internalidstring>TEST0001</internalidstring>
    <ecuid>4212585106</ecuid><make>Subaru</make><model>Forester</model><submodel>XT</submodel><year>06</year><memmodel>SH7058</memmodel>
    <flashmethod>sti05</flashmethod><checksummodule>subarudbw</checksummodule></romid>
  <include>32BITBASE</include>
  <table name="Target Boost" address="c0100"><table name="X" address="c0000" /><table name="Y" address="0xc0020" elements="2" /></table>
  <table name="Base Timing" address="c0200"><table name="X" address="c0040" /><table name="Y" address="c0050" /></table>
  <table name="Rev Limit" address="c0300" />
  <table name="Odd" address="c0400" />
  <table name="A Fix" address="c0410" />
  <table name="Fine" address="c0420" />
  <table name="Down" address="c0421" />
  <table name="Odd Far" category="Limits" type="1D" scaling="RPM" address="fffffe" />
</rom>"""

    private fun put(b: ByteArray, at: Int, vararg v: Float) { val w = ByteBuffer.wrap(b); v.forEachIndexed { i, f -> w.putFloat(at + i * 4, f) } }
    private fun int(b: ByteArray, at: Int) = ByteBuffer.wrap(b).getInt(at)

    private fun rom(): ByteArray {
        val b = ByteArray(0x100000)
        "TEST0001".toByteArray().copyInto(b, 0x2000)
        put(b, 0xC0000, 10f, 50f, 100f); put(b, 0xC0020, 2000f, 4000f)
        put(b, 0xC0100, 760f, 1000f, 1200f, 800f, 1500f, 1800f)
        put(b, 0xC0040, 1f, 2f); put(b, 0xC0050, 1000f, 2000f, 3000f)
        byteArrayOf(100, 110, 120, -126, -116, -106).copyInto(b, 0xC0200)
        put(b, 0xC0300, 6700f, 6650f)
        b[0xC0401] = 3; b[0xC0410] = 1; b[0xC0420] = 40; b[0xC0421] = 40
        // two areas summed, one record switched off, the rest of the table empty
        val w = ByteBuffer.wrap(b)
        for (i in 0 until 17) for (k in 0 until 3) w.putInt(0xFFB80 + i * 12 + k * 4, -1)
        w.putInt(0xFFB80, 0x2000); w.putInt(0xFFB84, 0x2FFF)
        w.putInt(0xFFB8C, 0xC0000); w.putInt(0xFFB90, 0xC0FFF)
        w.putInt(0xFFB98, 0); w.putInt(0xFFB9C, 0); w.putInt(0xFFBA0, RomChecksum.TOTAL)
        RomChecksum.fix(b)
        return b
    }

    private fun session(b: ByteArray = rom()): RomSession {
        val files = listOf(base, child).map { RomDefParser.parse(it)!! }
        return RomSession("test.bin", b, RomDefs.resolve(files.first { it.xmlId == "TEST0001" }, files).def)
    }
    private fun RomSession.t(name: String) = def.tables.first { it.name == name }

    // ---- definitions

    @Test fun aRomsFileTakesTheRestFromItsBase() {
        val d = session().def
        assertEquals("TEST0001", d.internalId); assertEquals(0x2000, d.internalIdAt); assertEquals("4212585106", d.ecuId)
        val t = d.tables.first { it.name == "Target Boost" }
        assertEquals("Boost", t.category); assertEquals(0xC0100, t.addr); assertEquals("Desired boost.", t.description)
        // «X» and «Y» in the ROM's file are the base's axes by their kind, one of them shorter here
        assertEquals(0xC0000, t.x!!.addr); assertEquals(3, t.x!!.elements); assertEquals("Throttle", t.x!!.name)
        assertEquals(0xC0020, t.y!!.addr); assertEquals(2, t.y!!.elements); assertEquals("Engine Speed", t.y!!.name)
        // no address in this ROM: not one of its tables
        assertTrue(d.tables.none { it.name == "Nowhere" })
    }

    @Test fun aMissingBaseIsNamed() {
        val only = listOf(RomDefParser.parse(child)!!)
        assertEquals(listOf("32BITBASE"), RomDefs.resolve(only[0], only).missing)
        val both = listOf(RomDefParser.parse(child)!!, RomDefParser.parse(base)!!)
        assertEquals(emptyList<String>(), RomDefs.resolve(both[0], both).missing)
    }

    @Test fun filesThatIncludeEachOtherDoNotHangIt() {
        val a = RomDefParser.parse("<rom><romid><xmlid>A</xmlid></romid><include>B</include></rom>")!!
        val b = RomDefParser.parse("<rom><romid><xmlid>B</xmlid></romid><include>A</include></rom>")!!
        assertEquals(0, RomDefs.resolve(a, listOf(a, b)).def.tables.size)
    }

    @Test fun whatIsNoDefinitionIsNull() {
        assertNull(RomDefParser.parse("<logger><protocols/></logger>")); assertNull(RomDefParser.parse("not xml")); assertNull(RomDefParser.parse(""))
    }

    @Test fun aFileIsKnownByItsBeginning() {
        val h = RomDefParser.head(child.take(400))!!
        assertEquals("TEST0001", h.xmlId); assertEquals("TEST0001", h.internalId); assertEquals(0x2000, h.internalIdAt)
        assertEquals("32BITBASE", RomDefParser.head(base)!!.xmlId); assertEquals("", RomDefParser.head(base)!!.internalId)
        assertNull(RomDefParser.head("<roms></roms>"))
    }

    @Test fun theRomsOwnFileIsFoundByItsId() {
        val files = listOf(base, child).map { RomDefParser.parse(it)!! }
        assertEquals("TEST0001", RomDefs.find(rom(), files)?.xmlId)
        val other = rom().also { "TEST0002".toByteArray().copyInto(it, 0x2000) }
        assertNull(RomDefs.find(other, files))
        assertEquals("TEST0002", RomDefs.idIn(other))
    }

    // ---- the tables' values

    @Test fun aTableIsReadRowByRow() {
        val s = session()
        val g = s.grid(s.t("Target Boost"))
        assertEquals(3, g.cols); assertEquals(2, g.rows)
        assertArrayEquals(doubleArrayOf(10.0, 50.0, 100.0), g.x, 1e-6); assertArrayEquals(doubleArrayOf(2000.0, 4000.0), g.y, 1e-6)
        assertEquals(0.0, g[0, 0], 1e-6); assertEquals(240 * .001333224, g[1, 0], 1e-6); assertEquals(740 * .001333224, g[1, 1], 1e-6)
    }

    @Test fun aSwappedOneIsReadColumnByColumn() {
        val s = session()
        val g = s.grid(s.t("Base Timing"))
        assertEquals(2, g.cols); assertEquals(3, g.rows)
        // the bytes 100, 110, 120 are the first column, 130, 140, 150 the second
        assertEquals(100 * .3515625 - 20, g[0, 0], 1e-6); assertEquals(120 * .3515625 - 20, g[0, 2], 1e-6); assertEquals(150 * .3515625 - 20, g[1, 2], 1e-6)
    }

    @Test fun storagesKeepTheirLimits() {
        val b = ByteArray(8)
        assertEquals(255.0, RomStorage.UINT8.write(b, 0, 300.0, false), 0.0); assertEquals(255.0, RomStorage.UINT8.read(b, 0, false), 0.0)
        assertEquals(-32768.0, RomStorage.INT16.write(b, 0, -1e9, false), 0.0)
        RomStorage.UINT16.write(b, 0, 258.4, true); assertEquals(2, b[0].toInt()); assertEquals(1, b[1].toInt()); assertEquals(258.0, RomStorage.UINT16.read(b, 0, true), 0.0)
        assertEquals(4294967295.0, RomStorage.UINT32.write(b, 0, 5e9, false), 0.0); assertEquals(4294967295.0, RomStorage.UINT32.read(b, 0, false), 0.0)
        assertEquals(1.5, RomStorage.FLOAT.write(b, 4, 1.5, false), 0.0)
    }

    @Test fun aTableOutsideTheRomIsLeftOut() {
        val s = session()
        assertTrue(s.tables.none { it.name == "Odd Far" }); assertTrue(s.tables.any { it.name == "Target Boost" })
    }

    // ---- edits

    @Test fun aCellIsWrittenAndOnlyIt() {
        val s = session(); val t = s.t("Target Boost"); val was = s.bytes.copyOf()
        s.set(t, listOf(t.cell(1, 0)), 0.5)
        assertEquals(0.5, s.grid(t)[1, 0], 1e-4)
        assertTrue(was.indices.filter { was[it] != s.bytes[it] }.all { it in 0xC0104..0xC0107 })
        assertEquals(setOf(t.cell(1, 0)), s.changed(t)); assertEquals(listOf("Target Boost"), s.changedTables().map { it.name })
    }

    @Test fun addScaleAndUndo() {
        val s = session(); val t = s.t("Base Timing"); val all = (0 until 6).toList(); val was = s.grid(t)
        s.add(t, all, 0.3515625)
        assertEquals(was[0, 0] + 0.3515625, s.grid(t)[0, 0], 1e-6)
        s.scale(t, listOf(t.cell(1, 2)), 10.0)
        assertEquals((was[1, 2] + 0.3515625) * 1.1, s.grid(t)[1, 2], 0.18)
        s.undo(); assertEquals(was[1, 2] + 0.3515625, s.grid(t)[1, 2], 1e-6)
        s.undo(); assertFalse(s.canUndo); assertTrue(s.changedTables().isEmpty())
        assertArrayEquals(s.original, s.bytes)
    }

    /** Between the ends by the axis, not by the cells' numbers: 10, 50, 100 are not even steps. */
    @Test fun smoothedByTheAxis() {
        val s = session(); val t = s.t("Target Boost")
        s.set(t, listOf(t.cell(0, 0)), 0.0); s.set(t, listOf(t.cell(2, 0)), 0.9)
        s.smooth(t, listOf(t.cell(0, 0), t.cell(1, 0), t.cell(2, 0)))
        assertEquals(0.4, s.grid(t)[1, 0], 1e-3)
    }

    /** The last edit can be in another table than the one looked at: which, so the screen turns to it. */
    @Test fun undoSaysWhichTable() {
        val s = session(); val a = s.t("Target Boost"); val b = s.t("A Fix")
        s.set(a, listOf(0), 0.5); s.setState(b, "enabled")
        assertEquals("A Fix", s.undo()?.name); assertEquals("Target Boost", s.undo()?.name); assertNull(s.undo())
    }

    @Test fun theFactoryValueComesBack() {
        val s = session(); val t = s.t("Rev Limit")
        s.set(t, listOf(0), 7200.0); assertEquals(7200.0, s.grid(t)[0, 0], 0.0)
        s.revert(t, listOf(0)); assertEquals(6700.0, s.grid(t)[0, 0], 0.0); assertTrue(s.changed(t).isEmpty())
    }

    @Test fun outsideTheDefinitionsLimitsIsTold() {
        val s = session(); val t = s.t("Target Boost")
        assertEquals(emptyList<Int>(), s.odd(t)); s.set(t, listOf(0), 3.0); assertEquals(listOf(0), s.odd(t))
    }

    /** A formula that does not lead back would write another number than the one shown. */
    @Test fun aFormulaThatDoesNotLeadBackIsForReadingOnly() {
        val s = session(); val t = s.t("Odd")
        assertEquals(6.0, s.grid(t)[0, 0], 0.0); assertFalse(s.editable(t)); assertTrue(s.editable(s.t("Target Boost")))
        s.set(t, listOf(0), 4.0); assertArrayEquals(s.original, s.bytes)
    }

    @Test fun aSwitchHasNamedStates() {
        val s = session(); val t = s.t("A Fix")
        assertEquals("disabled", s.state(t)); s.setState(t, "enabled"); assertEquals("enabled", s.state(t)); assertEquals(0, s.bytes[0xC0410].toInt())
        s.undo(); assertEquals("disabled", s.state(t))
        val odd = session(rom().also { it[0xC0410] = 9 }); assertNull(odd.state(odd.t("A Fix")))
    }

    @Test fun notANumberIsNotWritten() {
        val s = session(); val t = s.t("Target Boost")
        s.set(t, listOf(0), Double.NaN); s.set(t, listOf(0), Double.POSITIVE_INFINITY); assertArrayEquals(s.original, s.bytes); assertFalse(s.canUndo)
    }

    /** The step of a definition can be finer than the cell: a press must move it all the same, by the least there is. */
    @Test fun aStepAlwaysMoves() {
        val s = session(); val t = s.t("Fine"); val was = s.grid(t)[0, 0]
        s.step(t, listOf(0), 1); assertEquals(was + 0.5, s.grid(t)[0, 0], 1e-9)
        s.step(t, listOf(0), -1); s.step(t, listOf(0), -1); assertEquals(was - 0.5, s.grid(t)[0, 0], 1e-9)
        // where the raw number falls as the value grows
        val d = s.t("Down"); val now = s.grid(d)[0, 0]
        s.step(d, listOf(0), 1); assertEquals(now + 0.5, s.grid(d)[0, 0], 1e-9)
        // a coarser step is its own
        val r = s.t("Rev Limit"); s.step(r, listOf(0), 1); assertEquals(6750.0, s.grid(r)[0, 0], 0.0)
    }

    // ---- the checksum

    @Test fun theChecksumOfAnUntouchedRomIsRight() {
        val b = rom()
        assertEquals(RomChecksum.State.OK, RomChecksum.state(b)); assertEquals(3, RomChecksum.records(b).size)
        // the way the ECU counts it: the area's words and the stored difference give the constant
        var sum = 0; for (a in 0xC0000 until 0xC0FFF step 4) sum += int(b, a)
        assertEquals(0x5AA5A55A, sum + int(b, 0xFFB94))
    }

    @Test fun aSavedRomHasItsChecksumRight() {
        val s = session(); s.set(s.t("Target Boost"), listOf(0), 0.7)
        assertEquals(RomChecksum.State.BAD, RomChecksum.state(s.bytes))
        val out = s.build()!!
        assertEquals(RomChecksum.State.OK, RomChecksum.state(out))
        // only the edited cell and the difference of its own area have changed
        val d = out.indices.filter { out[it] != s.original[it] }
        assertTrue(d.all { it in 0xC0100..0xC0103 || it in 0xFFB94..0xFFB97 }); assertTrue(d.any { it >= 0xFFB94 })
        // the working copy and the one that was opened stay as they are
        assertEquals(RomChecksum.State.OK, RomChecksum.state(s.original))
    }

    @Test fun theTableIsWhereTheSizeSays() {
        assertEquals(0x7FB80, RomChecksum.tableAt(0x80000)); assertEquals(0xFFB80, RomChecksum.tableAt(0x100000)); assertEquals(0x17FB80, RomChecksum.tableAt(0x180000))
        assertNull(RomChecksum.tableAt(0x30000)); assertNull(RomChecksum.tableAt(123))
    }

    /** With no checksum known the ECU could refuse the ROM or stop on it: only to look at. */
    @Test fun aRomWithAnUnknownChecksumIsNotSaved() {
        val b = rom(); for (i in 0xFFB80 until 0x100000) b[i] = -1
        assertEquals(RomChecksum.State.UNKNOWN, RomChecksum.state(b))
        val s = session(b); s.set(s.t("Target Boost"), listOf(0), 0.7); assertNull(s.build())
        assertEquals(RomChecksum.State.UNKNOWN, RomChecksum.state(ByteArray(0x30000)))
    }

    /** Another make's ROM of the same size: numbers that look like records are not a Subaru checksum. */
    @Test fun aChecksumWithNothingToProveItIsUnknown() {
        fun open(module: String, b: ByteArray): RomSession {
            val files = listOf(base, child.replace("subarudbw", module)).map { RomDefParser.parse(it)!! }
            return RomSession("test.bin", b, RomDefs.resolve(files[1], files).def)
        }
        val bad = rom().also { it[0x2100] = 1; it[0xC0F00] = 1 }
        // both areas are wrong: only the definition can say what they are
        assertEquals(RomChecksum.State.BAD, open("subarudbw", bad).checksum); assertNotNull(open("subarudbw", bad).build())
        assertEquals(RomChecksum.State.UNKNOWN, open("mitsucan", bad).checksum); assertNull(open("mitsucan", bad).build())
        // one that adds up is proof enough
        val half = rom().also { it[0x2100] = 1 }
        assertEquals(RomChecksum.State.BAD, open("mitsucan", half).checksum); assertEquals(RomChecksum.State.OK, open("", rom()).checksum)
    }

    @Test fun switchedOffChecksumsStayOff() {
        val b = rom(); val w = ByteBuffer.wrap(b)
        for (i in 0 until 17) { w.putInt(0xFFB80 + i * 12, 0); w.putInt(0xFFB84 + i * 12, 0); w.putInt(0xFFB88 + i * 12, RomChecksum.TOTAL) }
        assertEquals(RomChecksum.State.OFF, RomChecksum.state(b))
        val s = session(b); s.set(s.t("Target Boost"), listOf(0), 0.7); assertEquals(RomChecksum.State.OFF, RomChecksum.state(s.build()!!))
    }

    // ---- two ROMs

    @Test fun twoRomsAreComparedByTables() {
        val s = session(); val other = rom(); put(other, 0xC0300, 7000f); other[0xC0500] = 7; RomChecksum.fix(other)
        val d = s.compare(other)
        assertEquals(listOf("Rev Limit" to 1), d.tables.map { it.first.name to it.second })
        // what no table covers is counted, the checksums are not
        assertEquals(1, d.elsewhere)
        assertNull(s.compareProblem(other)); assertNotNull(s.compareProblem(ByteArray(0x80000)))
        assertNotNull(s.compareProblem(rom().also { "OTHER001".toByteArray().copyInto(it, 0x2000) }))
    }

    // ---- files

    @Test fun aFileThatIsNoRomIsNotOpened() {
        assertNull(RomFiles.problem("a.bin", rom()))
        assertNotNull(RomFiles.problem("a.hex", ":10010000214601360121470136007EFE09D2190140\n".toByteArray()))
        assertNotNull(RomFiles.problem("a.bin", ByteArray(100))); assertNotNull(RomFiles.problem("a.bin", ByteArray(0x100000) { -1 }))
        assertNotNull(RomFiles.problem("a.zip", ByteArray(0x100000) { it.toByte() }.also { "PK".toByteArray().copyInto(it) }))
    }

    @Test fun theOriginalIsNeverWrittenOver() {
        assertEquals("stock-edit1.bin", RomFiles.nextName("stock.bin", emptySet()))
        assertEquals("stock-edit3.bin", RomFiles.nextName("stock.bin", setOf("stock.bin", "stock-edit1.bin", "stock-edit2.bin")))
        assertEquals("stock-edit2.bin", RomFiles.nextName("stock-edit1.bin", setOf("stock.bin", "stock-edit1.bin")))
        assertEquals("rom-edit1.bin", RomFiles.nextName("../..", emptySet()))
    }

    @Test fun theListOfChangesSaysWhatWas() {
        val s = session(); val t = s.t("Rev Limit"); s.set(t, listOf(0), 7000.0)
        val text = s.changesText()
        assertTrue(text, "Rev Limit" in text && "6700" in text && "7000" in text && "TEST0001" in text)
    }

    // ---- what is picked in the table

    @Test fun aRectangleIsPicked() {
        // 4 columns: 5 is the second of the second row, 10 the third of the third
        assertEquals(listOf(5, 6, 9, 10), RomSelection(5, 10).cells(4)); assertEquals(listOf(5, 6, 9, 10), RomSelection(9, 6).cells(4))
        assertEquals(RomSelection(5, 5), RomSelection.tap(null, 5, area = true)); assertEquals(RomSelection(5, 10), RomSelection.tap(RomSelection(5, 5), 10, area = true))
        assertEquals(RomSelection(10, 10), RomSelection.tap(RomSelection(5, 5), 10, area = false))
        // the same cell again lets go of it
        assertNull(RomSelection.tap(RomSelection(5, 5), 5, area = false))
    }

    /** Off until the driver switches it on, also at an update. */
    @Test fun theEditorIsOffByDefault() {
        val a = kg.forester.sg.addons.AddonCatalog.registry["rom_editor"]!!
        assertFalse(a.defaultForExisting); assertTrue(a.id !in kg.forester.sg.addons.AddonCatalog.registry.profile(kg.forester.sg.addons.AddonProfile.STANDARD))
        assertTrue("Эксперимент" in a.description && "Эксперимент" in a.lead)
    }
}

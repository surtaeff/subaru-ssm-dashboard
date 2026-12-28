package kg.forester.sg

import kg.forester.sg.rom.RomChecksum
import kg.forester.sg.rom.RomDefParser
import kg.forester.sg.rom.RomDefs
import kg.forester.sg.rom.RomFiles
import kg.forester.sg.rom.RomCells
import kg.forester.sg.rom.RomSelection
import kg.forester.sg.rom.RomWay
import kg.forester.sg.rom.RomSession
import kg.forester.sg.rom.RomTable
import kg.forester.sg.rom.RomStorage
import org.junit.Assert.assertSame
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
        s.interpolate(t, listOf(t.cell(0, 0), t.cell(1, 0), t.cell(2, 0)), RomWay.BOTH)
        assertEquals(0.4, s.grid(t)[1, 0], 1e-3)
    }

    /** Three by three with a different slope in every line and column: the three ways of interpolating part here. */
    private fun map3(): Pair<RomSession, RomTable> {
        val d = RomDefParser.parse("""<rom><romid><xmlid>TEST0001</xmlid><internalidaddress>2000</internalidaddress><internalidstring>TEST0001</internalidstring></romid>
            <scaling name="N" units="" toexpr="x" frexpr="x" format="%.1f" storagetype="float"/>
            <table name="Map" type="3D" scaling="N" address="c0100"><table name="A" type="X Axis" elements="3" scaling="N" address="c0000"/><table name="B" type="Y Axis" elements="3" scaling="N" address="c0020"/></table></rom>""")!!
        val b = rom(); put(b, 0xC0000, 0f, 1f, 4f); put(b, 0xC0020, 0f, 3f, 4f)
        put(b, 0xC0100, 0f, 9f, 40f, 8f, 9f, 16f, 80f, 9f, 0f)
        return RomSession("x", b, RomDefs.resolve(d, listOf(d)).def).let { it to it.tables.single() }
    }

    /** As ECUFlash's: across, each line between its own ends, by the axis; the ends stay. */
    @Test fun interpolatedAcross() {
        val (s, t) = map3(); s.interpolate(t, (0..8).toList(), RomWay.ACROSS)
        assertArrayEquals(doubleArrayOf(0.0, 10.0, 40.0, 8.0, 10.0, 16.0, 80.0, 60.0, 0.0), s.grid(t).v, 1e-3)
        s.undo(); assertFalse(s.canUndo); assertArrayEquals(s.original, s.bytes)
    }

    /** Down: each column between its own ends, whatever the other columns hold. */
    @Test fun interpolatedDown() {
        val (s, t) = map3(); s.interpolate(t, (0..8).toList(), RomWay.DOWN)
        assertArrayEquals(doubleArrayOf(0.0, 9.0, 40.0, 60.0, 9.0, 10.0, 80.0, 9.0, 0.0), s.grid(t).v, 1e-3)
    }

    /** Both: from the four corners alone. */
    @Test fun interpolatedBothWays() {
        val (s, t) = map3(); s.interpolate(t, (0..8).toList(), RomWay.BOTH)
        assertArrayEquals(doubleArrayOf(0.0, 10.0, 40.0, 60.0, 47.5, 10.0, 80.0, 60.0, 0.0), s.grid(t).v, 1e-3)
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

    /** Only the ways that change something: between two neighbours there is nothing to put. */
    @Test fun whichWaysApply() {
        assertEquals(listOf(RomWay.BOTH, RomWay.ACROSS, RomWay.DOWN), RomSelection(0, 10).ways(4))
        assertEquals(listOf(RomWay.ACROSS), RomSelection(0, 2).ways(4)); assertEquals(listOf(RomWay.ACROSS), RomSelection(6, 0).ways(4))
        assertEquals(listOf(RomWay.DOWN), RomSelection(1, 9).ways(4)); assertEquals(listOf(RomWay.DOWN), RomSelection(0, 9).ways(4))
        assertTrue(RomSelection(0, 5).ways(4).isEmpty()); assertTrue(RomSelection(3, 3).ways(4).isEmpty())
    }

    /** The cell under a finger that is drawn over the table; past the edge it is the last one, so a corner is easy to reach. */
    @Test fun theCellUnderAFinger() {
        fun at(x: Float, y: Float) = RomSelection.under(x, y, 72f, 48f, 4, 3)
        assertEquals(0, at(0f, 0f)); assertEquals(5, at(73f, 49f)); assertEquals(11, at(287f, 143f))
        assertEquals(8, at(-20f, 900f)); assertEquals(3, at(5000f, -5f))
    }

    // ---- a piece copied

    /** So many cells across and down are picked, as many land from the cell pointed at, whatever the axes say there. */
    @Test fun aPieceLandsWhereItIsPointedAt() {
        val (s, t) = map3(); val p = s.copy(t, listOf(t.cell(1, 0), t.cell(2, 0), t.cell(1, 1), t.cell(2, 1)))
        assertEquals(2, p.cols); assertEquals(2, p.rows)
        assertEquals(0, s.paste(t, t.cell(0, 1), p))
        assertArrayEquals(doubleArrayOf(0.0, 9.0, 40.0, 9.0, 40.0, 16.0, 9.0, 16.0, 0.0), s.grid(t).v, 1e-3)
        s.undo(); assertFalse(s.canUndo); assertArrayEquals(s.original, s.bytes)
    }

    @Test fun aPieceOverTheEdgeIsCut() {
        val (s, t) = map3(); val p = s.copy(t, listOf(1, 2, 4, 5))
        assertEquals(3, s.paste(t, t.cell(2, 2), p))
        assertArrayEquals(doubleArrayOf(0.0, 9.0, 40.0, 8.0, 9.0, 16.0, 80.0, 9.0, 9.0), s.grid(t).v, 1e-3)
    }

    /** Into another ROM's table of another storage: the values go, not the bytes, and the first ROM stays as it was. */
    @Test fun aPieceGoesIntoAnotherRom() {
        val (s, t) = map3(); val o = session(); val b = o.t("Base Timing")
        assertEquals(0, o.paste(b, b.cell(1, 0), s.copy(t, listOf(0, 3))))
        assertEquals(0.0, o.value(b, b.cell(1, 0)), .3); assertEquals(8.0, o.value(b, b.cell(1, 1)), .3)
        assertEquals(setOf(b.cell(1, 0), b.cell(1, 1)), o.changed(b)); assertArrayEquals(s.original, s.bytes)
    }

    // ---- axes

    /** An axis is a line of values like any other: set, taken back, counted among the changes. */
    @Test fun anAxisIsEditedAsATable() {
        val s = session(); val t = s.t("Target Boost"); val a = s.axis(t, true)!!; val down = s.axis(t, false)!!
        assertEquals(3, a.cols); assertEquals(1, a.rows); assertEquals(1, down.cols); assertEquals(2, down.rows)
        s.set(a, listOf(1), 60.0)
        assertArrayEquals(doubleArrayOf(10.0, 60.0, 100.0), s.grid(t).x, 1e-3); assertArrayEquals(s.grid(t, s.original).v, s.grid(t).v, 0.0)
        assertEquals(listOf(a), s.changedTables()); assertTrue(s.changesText(), "\n  2: 50 -> 60\n" in s.changesText())
        assertSame(a, s.axis(t, true)); assertEquals(listOf(t), s.owners(a)); assertEquals(emptyList<RomTable>(), s.owners(t))
        assertSame(a, s.undo()); assertArrayEquals(s.original, s.bytes)
        // names in place of values: there is nothing in the ROM to edit
        assertNull(s.axis(s.t("Rev Limit"), false)); assertNull(s.axis(s.t("Fine"), true))
    }

    /** Two maps on one axis: an edit moves both, so both are named, and it is one change. */
    @Test fun aSharedAxisNamesItsTables() {
        fun map(n: String, at: String) = """<table name="$n" type="3D" scaling="N" address="$at"><table name="Load" type="X Axis" elements="3" scaling="N" address="c0000"/><table name="B" type="Y Axis" elements="2" scaling="N" address="c0020"/></table>"""
        val d = RomDefParser.parse("""<rom><romid><xmlid>TEST0001</xmlid><internalidaddress>2000</internalidaddress><internalidstring>TEST0001</internalidstring></romid>
            <scaling name="N" units="" toexpr="x" frexpr="x" format="%.1f" storagetype="float"/>${map("One", "c0100")}${map("Two", "c0200")}</rom>""")!!
        val s = RomSession("x", rom(), RomDefs.resolve(d, listOf(d)).def); val (one, two) = s.tables
        assertSame(s.axis(one, true), s.axis(two, true)); assertEquals(listOf(one, two), s.owners(s.axis(two, true)!!))
        s.set(s.axis(two, true)!!, listOf(0), 5.0); assertEquals(1, s.changedTables().size)
    }

    /** The ECU looks for its place between neighbours: an axis that rose and no longer does is told, one that never did isn't. */
    @Test fun anAxisOutOfOrderIsTold() {
        val s = session(); val a = s.axis(s.t("Target Boost"), true)!!
        s.set(a, listOf(1), 60.0); assertEquals(emptyList<RomTable>(), s.disordered())
        s.set(a, listOf(1), 100.0); assertEquals(listOf(a), s.disordered())
        s.set(a, listOf(1), 200.0); assertEquals(listOf(a), s.disordered())
        val b = rom(); put(b, 0xC0000, 10f, 50f, 50f); val o = session(b)
        o.set(o.axis(o.t("Target Boost"), true)!!, listOf(0), 20.0); assertEquals(emptyList<RomTable>(), o.disordered())
    }

    /** Two ROMs that differ in an axis alone do differ. */
    @Test fun anotherAxisIsADifference() {
        val b = rom(); put(b, 0xC0000, 10f, 55f, 100f); val s = session()
        assertEquals(listOf(s.axis(s.t("Target Boost"), true) to 1), s.compare(b).tables)
    }

    /** A whole map on a phone: 17 by 18 in what is left of a low screen, as small as can still be read. */
    @Test fun aWholeTableFits() {
        val c = RomCells.whole(880f, 260f, 17, 18, 5)
        assertTrue("$c", c.head + 17 * c.w <= 880.5f && 19 * c.h <= 260.5f && c.font >= 8f)
        // on a phone lying on its side still less is left: closer lines, all of them there
        val p = RomCells.whole(560f, 215f, 17, 18, 5)
        assertTrue("$p", p.head + 17 * p.w <= 560.5f && 19 * p.h <= 215.5f && p.font >= 7f && p.font * 1.2f <= p.h - 1)
        // the text is no wider than its cell and no taller than its line
        assertTrue("$c", c.font * .58f * 5 <= c.w && c.font * 1.2f <= c.h)
        // a small table isn't blown up, a huge one stays readable and scrolls
        assertEquals(RomCells.zoomed(1f).w, RomCells.whole(1200f, 700f, 2, 3, 5).w, 0f)
        val huge = RomCells.whole(300f, 100f, 40, 40, 6); assertTrue("$huge", huge.w >= 28f && huge.h >= 11f && huge.font >= 6f)
    }

    /** Every cell is drawn in whole pixels: rounded up, eighteen of them would push the last column past the edge. */
    @Test fun aWholeTableFitsInPixels() {
        for (d in listOf(1f, 1.5f, 2.75f)) for (w in listOf(730f, 880f, 1057f)) {
            val c = RomCells.whole(w, 271f, 17, 18, 5, d)
            assertTrue("$d $w $c", 18 * Math.round(c.w * d) <= w * d + .01f && 19 * Math.round(c.h * d) <= 271f * d + .01f)
        }
    }

    @Test fun zoomKeepsItsLimits() {
        assertEquals(72f, RomCells.zoomed(1f).w, 0f); assertEquals(48f, RomCells.zoomed(1f).h, 0f); assertEquals(17f, RomCells.zoomed(1f).font, 0f)
        // a long figure is drawn smaller, not cut off
        for (n in 3..10) assertTrue("$n", RomCells.zoomed(1f, n).let { it.font * .58f * n <= it.w })
        assertEquals(36f, RomCells.zoomed(.5f).w, 0f); assertEquals(RomCells.zoomed(.01f), RomCells.zoomed(RomCells.MIN)); assertEquals(RomCells.zoomed(99f), RomCells.zoomed(RomCells.MAX))
    }

    /** Off until the driver switches it on, also at an update. */
    @Test fun theEditorIsOffByDefault() {
        val a = kg.forester.sg.addons.AddonCatalog.registry["rom_editor"]!!
        assertFalse(a.defaultForExisting); assertTrue(a.id !in kg.forester.sg.addons.AddonCatalog.registry.profile(kg.forester.sg.addons.AddonProfile.STANDARD))
        assertTrue("Эксперимент" in a.description && "Эксперимент" in a.lead)
    }
}

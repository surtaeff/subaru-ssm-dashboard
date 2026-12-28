package kg.forester.sg

import kg.forester.sg.rom.RomChecksum
import kg.forester.sg.rom.RomStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The ROM editor's files: picked ones copied in, the right definition found, the original never written over. */
class RomStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store by lazy { RomStore(File(tmp.root, "roms"), File(tmp.root, "cache")) }
    private val base = """<rom><romid><xmlid>32BITBASE</xmlid></romid>
        <scaling name="RPM" units="RPM" toexpr="x" frexpr="x" format="%.0f" storagetype="float" endian="big"/>
        <table name="Rev Limit" category="Limits" type="1D" scaling="RPM"/></rom>"""
    private fun def(id: String) = """<?xml version="1.0"?><rom><romid><xmlid>$id</xmlid><internalidaddress>2000</internalidaddress>
        <internalidstring>$id</internalidstring></romid><include>32BITBASE</include><table name="Rev Limit" address="c0300"/></rom>"""

    private fun rom(id: String = "TEST0001"): ByteArray {
        val b = ByteArray(0x100000)
        id.toByteArray().copyInto(b, 0x2000)
        val w = ByteBuffer.wrap(b)
        w.putFloat(0xC0300, 6700f)
        for (i in 0 until 51) w.putInt(0xFFB80 + i * 4, -1)
        w.putInt(0xFFB80, 0xC0000); w.putInt(0xFFB84, 0xC0FFF)
        RomChecksum.fix(b)
        return b
    }

    private fun zip(vararg f: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> f.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()

    private fun packed(vararg f: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> f.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } } }.toByteArray()

    /** As ROMs are sent in a chat: A2WD012B.bin.zip. A head unit has nothing to unpack it with. */
    @Test fun aRomIsTakenOutOfItsArchive() {
        val (f, no) = store.importRom(packed("__MACOSX/._stock.bin" to ByteArray(120), "readme.txt" to ByteArray(9), "roms/../stock.bin" to rom()).inputStream(), "stock.bin.zip")
        assertNull(no); assertEquals("stock.bin", f!!.name); assertArrayEquals(rom(), f.readBytes()); assertEquals(1, store.list().size)
        // two in one archive: both; the same one again: no second copy
        assertNull(store.importRom(packed("stock.bin" to rom(), "tune.bin" to rom("TEST0002")).inputStream(), "both.zip").second)
        assertEquals(setOf("stock.bin", "tune.bin"), store.list().map { it.name }.toSet())
    }

    @Test fun anArchiveWithoutARomSaysSo() {
        val (f, no) = store.importRom(packed("A2WD012B.xml" to def("TEST0001").toByteArray(), "short.bin" to ByteArray(100)).inputStream(), "defs.zip")
        assertNull(f); assertEquals("в архиве нет файла прошивки (.bin)", no); assertTrue(store.list().isEmpty())
        assertNull(store.importRom("PK broken".byteInputStream(), "x.zip").first)
    }

    @Test fun fromThePickedFilesToANewRom() {
        val (n, why) = store.importDefs((zip("SubaruDefs/ECUFlash/subaru metric/32BITBASE.xml" to base, "SubaruDefs/ECUFlash/subaru metric/TEST0001.xml" to def("TEST0001"),
            "SubaruDefs/ECUFlash/subaru standard/TEST0001.xml" to def("TEST0001").replace("c0300", "c0400"), "SubaruDefs/readme.md" to "x", "../../evil.xml" to def("EVIL0001"))).inputStream(), "d.zip")
        assertNull(why); assertEquals(3, n); assertEquals(3, store.defCount())
        // a name in an archive leads nowhere outside the folder
        assertEquals(setOf("32BITBASE.xml", "TEST0001.xml", "evil.xml"), store.defsDir.list()!!.toSet())

        val src = rom()
        val (f, no) = store.importRom((src).inputStream(), "stock.bin"); assertNull(no)
        val (o, bad) = store.open(f!!); assertNull(bad)
        val t = o!!.session.tables.single(); assertEquals("Rev Limit", t.name); assertEquals(0xC0300, t.addr); assertFalse(o.unsaved)
        o.session.set(t, listOf(0), 7000.0); assertTrue(o.unsaved)

        val (saved, err) = store.save(o); assertNull(err)
        assertEquals("stock-edit1.bin", saved!!.name); assertFalse(o.unsaved)
        assertArrayEquals(src, f.readBytes())
        val b = saved.readBytes()
        assertEquals(RomChecksum.State.OK, RomChecksum.state(b)); assertEquals(7000f, ByteBuffer.wrap(b).getFloat(0xC0300), 0f)
        assertTrue("7000" in File(saved.parentFile, "stock-edit1.txt").readText())
        // once more: the next number, the first copy stays
        o.session.set(t, listOf(0), 7100.0)
        assertEquals("stock-edit2.bin", store.save(o).first!!.name); assertArrayEquals(b, saved.readBytes())
        assertTrue(File(tmp.root, "roms").list()!!.none { it.endsWith(".part") })
    }

    @Test fun whyItDoesNotOpen() {
        val f = store.importRom((rom("TEST0002")).inputStream(), "a.bin").first!!
        assertEquals("сначала загрузите описания таблиц", store.open(f).second)
        store.importDefs((def("TEST0001").toByteArray()).inputStream(), "x.xml")
        assertEquals("нет описания для прошивки TEST0002", store.open(f).second)
        // the ROM's file without its base has no scaling: the base is named
        val own = store.importRom((rom()).inputStream(), "b.bin").first!!
        assertEquals("не хватает файла описаний 32BITBASE", store.open(own).second)
    }

    @Test fun anotherFileOfTheSameNameIsKept() {
        val a = store.importRom((rom()).inputStream(), "stock.bin").first!!
        assertEquals(a, store.importRom((rom()).inputStream(), "stock.bin").first)
        assertEquals("stock (2).bin", store.importRom((rom("TEST0002")).inputStream(), "stock.bin").first!!.name)
        assertArrayEquals(rom(), a.readBytes())
    }

    @Test fun whatIsNoRomOrDefinitionIsRefused() {
        assertNotNull(store.importRom((ByteArray(100)).inputStream(), "t.bin").second)
        assertNotNull(store.importRom((ByteArray(0x200001)).inputStream(), "big.bin").second)
        assertEquals(0, store.importDefs(("<logger/>".toByteArray()).inputStream(), "logger.xml").first)
        assertEquals(0, store.importDefs((zip("a.txt" to "x")).inputStream(), "z.zip").first)
        assertEquals(0, store.list().size); assertEquals(0, store.defCount())
    }
}

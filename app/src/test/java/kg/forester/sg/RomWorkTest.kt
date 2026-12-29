package kg.forester.sg

import kg.forester.sg.rom.RomDef
import kg.forester.sg.rom.RomOpen
import kg.forester.sg.rom.RomSession
import kg.forester.sg.rom.RomWork
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Several ROMs open side by side: an edit in one is not lost by looking at another. */
class RomWorkTest {
    private fun rom(n: String) = RomOpen(File("/roms/$n"), RomSession(n, ByteArray(64), RomDef("X", "X", null, "", "", "", emptyList())), emptyList())

    @After fun back() { RomWork.all.value.forEach { RomWork.close(it) }; RomWork.open.value = null; RomWork.table = null }

    @Test fun aSecondOneOpensBesideTheFirst() {
        val a = rom("a.bin"); val b = rom("b.bin")
        assertTrue(RomWork.show(a)); assertTrue(RomWork.show(b))
        assertEquals(listOf(a, b), RomWork.all.value)
        assertSame(b, RomWork.open.value)
        assertTrue(RomWork.show(a))
        assertEquals(listOf(a, b), RomWork.all.value)
        assertSame(a, RomWork.open.value)
    }

    @Test fun theSameFileIsNotOpenedTwice() {
        val a = rom("a.bin"); RomWork.show(a)
        assertSame(a, RomWork.of(File("/roms/a.bin")))
        assertNull(RomWork.of(File("/roms/b.bin")))
    }

    @Test fun closingOneLeavesTheOther() {
        val a = rom("a.bin"); val b = rom("b.bin"); RomWork.show(a); RomWork.show(b)
        RomWork.close(b)
        assertSame(a, RomWork.open.value); assertEquals(listOf(a), RomWork.all.value)
        RomWork.close(a)
        assertNull(RomWork.open.value); assertTrue(RomWork.all.value.isEmpty())
    }

    /** Closed from the list of files, nothing comes up over the list. */
    @Test fun closingOneFromTheListStaysThere() {
        val a = rom("a.bin"); val b = rom("b.bin"); RomWork.show(a); RomWork.show(b); RomWork.open.value = null
        RomWork.close(a)
        assertNull(RomWork.open.value); assertEquals(listOf(b), RomWork.all.value)
    }

    @Test fun thereIsAnEndToThem() {
        val l = (1..RomWork.MOST).map { rom("$it.bin") }; l.forEach { assertTrue(RomWork.show(it)) }
        val more = rom("more.bin")
        assertFalse(RomWork.show(more))
        assertEquals(l, RomWork.all.value); assertSame(l.last(), RomWork.open.value)
        assertTrue(RomWork.show(l.first()))
    }
}

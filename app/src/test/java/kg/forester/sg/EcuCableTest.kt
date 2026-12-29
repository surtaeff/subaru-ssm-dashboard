package kg.forester.sg

import kg.forester.sg.ecuflash.EcuFamily
import kg.forester.sg.ecuflash.FlashPick
import kg.forester.sg.ecuflash.FlashPick.Cable
import kg.forester.sg.ecuflash.FlashPick.Kind
import kg.forester.sg.rom.RomDefParser.Head
import kg.forester.sg.rom.RomStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which cable the ECU is read and written through, and what the driver's definitions know of it. */
class EcuCableTest {
    private fun pick(vararg c: Cable) = FlashPick.choose(c.toList())

    @Test fun theCableTheEcuAnsweredOnGoesFirst() {
        assertEquals("b", pick(Cable("a", Kind.OPENPORT2), Cable("b", Kind.KKL, current = true, answered = true)).first)
        assertEquals("a", pick(Cable("a", Kind.OPENPORT2), Cable("b", Kind.KKL, current = true)).first)
        assertEquals("b", pick(Cable("a", Kind.OPENPORT2, answered = true), Cable("b", Kind.KKL, current = true, answered = true)).first)
        assertEquals("b", pick(Cable("a", Kind.KKL), Cable("b", Kind.OPENPORT13)).first)
        assertEquals("a", pick(Cable("a", Kind.KKL), Cable("b", Kind.OTHER), Cable("c", Kind.ELM)).first)
    }

    /** Two alike and nothing to tell them apart: neither is written to. */
    @Test fun noGuessingBetweenTwo() {
        val (n, why) = pick(Cable("a", Kind.KKL), Cable("b", Kind.KKL))
        assertNull(n); assertTrue("несколько" in why!!)
    }

    @Test fun anElmIsNamedAsTheReason() {
        assertTrue("ELM327" in pick(Cable("a", Kind.ELM)).second!!)
        assertTrue("не найден" in pick(Cable("a", Kind.OTHER)).second!!)
        assertTrue("не найден" in pick().second!!)
    }

    @Test fun anEcuIsKnownByItsIdInTheDefinitions() {
        val h = listOf(Head("A2", "A2XX001B", 0x2000, "3F12594006", "sti04", "SH7055"), Head("A3", "A3XX001B", 0x2004, "4F12594006", "subarucan", "SH7058"),
            Head("16", "16BIT", 0x200, "5F12594006", "wrx02", "68HC16Y5"), Head("base", "BASE", null), Head("t1", "T1", 0x2000, "6F", "sti05", "SH7058"), Head("t2", "T2", 0x2000, "6F", "subarucan", "SH7058"))
        val k = RomStore.known(h, "3f12594006")!!
        assertEquals(EcuFamily.STI04, k.family); assertEquals(listOf("A2XX001B" to 0x2000), k.ids)
        assertEquals(EcuFamily.CAN, RomStore.known(h, "4F12594006")!!.family)
        // a 16-bit one, one never heard of, one of which two files say different things
        for (id in listOf("5F12594006", "0000000000", "", "6F")) assertNull(id, RomStore.known(h, id))
    }
}

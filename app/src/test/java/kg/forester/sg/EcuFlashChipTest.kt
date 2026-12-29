package kg.forester.sg

import kg.forester.sg.ecuflash.EcuFamily
import kg.forester.sg.ecuflash.KernelCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

/** Which ECUs are taken, how their flash is divided, what is sent into their RAM, and the frames of the program running there. */
class EcuFlashChipTest {
    private fun asset(f: EcuFamily) = File("src/main/assets/${f.asset}").readBytes()

    @Test fun onlyTheThreeKnownFamiliesAreTaken() {
        assertEquals(EcuFamily.STI04, EcuFamily.of("sti04", "SH7055"))
        assertEquals(EcuFamily.STI05, EcuFamily.of("sti05", "SH7058"))
        assertEquals(EcuFamily.CAN, EcuFamily.of("subarucan", "SH7058"))
        for ((m, c) in listOf("wrx02" to "68HC16Y5", "sti04" to "SH7058", "sti05" to "SH7055", "subarucan" to "SH7059", "subarucan" to "", "" to "SH7058", "subaruhitachi" to "SH7058"))
            assertNull("$m $c", EcuFamily.of(m, c))
    }

    /** The blocks lie one after another from 0 to the end of the ROM: a hole would be a part never compared. */
    @Test fun theBlocksCoverTheWholeRom() {
        for ((f, size) in listOf(EcuFamily.STI04 to 0x80000, EcuFamily.STI05 to 0x100000, EcuFamily.CAN to 0x100000)) {
            assertEquals(size, f.romSize)
            assertEquals(16, f.blocks.size)
            var at = 0
            for (b in f.blocks) { assertEquals("${f.name} %X".format(at), at, b.start); at = b.end }
            assertEquals(size, at)
            // the bootloader ends where a block does, and every block is made of whole 4 KB pieces
            assertTrue(f.blocks.any { it.start == EcuFamily.BOOT })
            assertTrue(f.blocks.all { it.size % 0x1000 == 0 })
        }
        assertEquals(0x8000, EcuFamily.BOOT)
        assertEquals(listOf(0x8000 to 0x8000, 0x10000 to 0x10000), EcuFamily.STI04.blocks.drop(8).take(2).map { it.start to it.size })
        assertEquals(listOf(0x8000 to 0x18000, 0x20000 to 0x20000), EcuFamily.CAN.blocks.drop(8).take(2).map { it.start to it.size })
    }

    /** The programs in the app are the original files, and a changed byte is noticed before anything is sent. */
    @Test fun theKernelsAreTheOriginalFiles() {
        for (f in EcuFamily.entries) {
            val k = asset(f)
            assertTrue(f.name, f.genuine(k))
            assertFalse(f.name, f.genuine(k.copyOf().also { it[100] = (it[100] + 1).toByte() }))
            assertFalse(f.name, f.genuine(k.copyOf(k.size - 1)))
        }
        for (f in EcuFamily.entries) assertTrue(f.name, String(asset(f), Charsets.ISO_8859_1).contains(f.kernelName + "\u0000"))
        assertEquals(listOf(0xFFFF6004.toInt(), 0xFFFF3000.toInt(), 0xFFFF3000.toInt()), EcuFamily.entries.map { it.loadAt })
    }

    /** Over the K-line the ECU adds up the words and wants 5AA5 in the low half. */
    @Test fun theKLinePayloadAddsUpForTheEcu() {
        for (f in listOf(EcuFamily.STI04, EcuFamily.STI05)) {
            val k = asset(f)
            val p = f.cipher.decrypt(f.payload(k))
            assertEquals(0, p.size % 4)
            assertArrayEquals(k, p.copyOf(k.size))
            val w = ByteBuffer.wrap(p)
            assertEquals(0x5AA5, (0 until p.size / 4).sumOf { w.getInt(it * 4) } and 0xFFFF)
            assertTrue(p.size - k.size in 2..5)
        }
    }

    /** Over CAN it goes in whole pieces of 128 bytes and all 32 bits must come to 5AA5A55A. */
    @Test fun theCanPayloadAddsUpForTheEcu() {
        val k = asset(EcuFamily.CAN)
        val p = EcuFamily.CAN.cipher.decrypt(EcuFamily.CAN.payload(k))
        assertEquals(0, p.size % 128)
        assertArrayEquals(k, p.copyOf(k.size))
        val w = ByteBuffer.wrap(p)
        assertEquals(0x5AA5A55A, (0 until p.size / 4).sumOf { w.getInt(it * 4) })
        assertTrue(p.size - k.size in 4..131)
    }

    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun aRequestIsFramedWithItsLengthAndSum() {
        assertArrayEquals(b(0xBE, 0xEF, 0, 1, 1, 0xAF), KernelCodec.frame(KernelCodec.ID, sum = true))
        assertArrayEquals(b(0xBE, 0xEF, 0, 1, 1), KernelCodec.frame(KernelCodec.ID, sum = false))
        val f = KernelCodec.frame(KernelCodec.BUFFER, ByteArray(0x204), sum = true)
        assertEquals(0x204 + 6, f.size)
        assertArrayEquals(b(0xBE, 0xEF, 2, 5, 0x22), f.copyOf(5))
    }

    @Test fun anAnswerIsFoundBehindNoiseAndOnlyWhole() {
        val f = KernelCodec.frame(0x41, "SH7058".toByteArray(), sum = true)
        val got = KernelCodec.find(b(0, 0xFF, 0xBE) + f + b(1, 2), sum = true)!!
        assertEquals(0x41, got.body[0].toInt())
        assertEquals("SH7058", String(got.body, 1, got.body.size - 1))
        assertEquals(3 + f.size, got.end)
        for (n in 0 until f.size) assertNull("$n bytes", KernelCodec.find(f.copyOf(n), sum = true))
    }

    /** A flipped bit anywhere makes it no answer: every byte counts in the sum, the length too. */
    @Test fun aDamagedAnswerIsNoAnswer() {
        val f = KernelCodec.frame(0x42, b(1, 2, 3, 4), sum = true)
        for (i in f.indices) for (bit in 0..7) {
            val d = f.copyOf().also { it[i] = (it[i].toInt() xor (1 shl bit)).toByte() }
            assertNull("byte $i bit $bit", KernelCodec.find(d, sum = true))
        }
    }

    /** Not the usual CRC-32: the program has a polynomial of its own. The figures are from the reference's code, compiled apart. */
    @Test fun theSumOfABlockIsTheProgramsOwn() {
        assertEquals(0x80C032AB.toInt(), KernelCodec.crc32("123456789".toByteArray()))
        assertEquals(0x80C032AB.toInt(), KernelCodec.crc32("xx123456789yy".toByteArray(), 2, 9))
        assertEquals(0xED3CE486.toInt(), KernelCodec.crc32(ByteArray(4096) { -1 }))
        assertEquals(0x859DA276.toInt(), KernelCodec.crc32(ByteArray(4096) { (it * 7 + (it shr 8)).toByte() }))
        // the program carries that polynomial in itself, and not the usual one
        for (f in EcuFamily.entries) {
            val k = kernelOf(f)
            fun has(v: Long) = (0..k.size - 4).any { i -> (0..3).all { k[i + it] == (v shr (24 - 8 * it)).toByte() } }
            assertTrue(f.name, has(0x5AA5A55A)); assertFalse(f.name, has(0xEDB88320))
        }
    }
}

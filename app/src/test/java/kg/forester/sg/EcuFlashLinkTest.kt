package kg.forester.sg

import kg.forester.sg.ecuflash.CanFlashLink
import kg.forester.sg.ecuflash.EcuFamily
import kg.forester.sg.ecuflash.EcuRefused
import kg.forester.sg.ecuflash.EcuSilent
import kg.forester.sg.ecuflash.FlashLink
import kg.forester.sg.ecuflash.FlashStep
import kg.forester.sg.ecuflash.FlashTrouble
import kg.forester.sg.ecuflash.KLineFlashLink
import kg.forester.sg.ecuflash.KernelCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The way into an ECU and the talk with the program in its RAM, against a made-up ECU that follows that program's source. */
class EcuFlashLinkTest {
    private class Car(val f: EcuFamily, echo: Boolean = true) {
        val clock = SimClock()
        val rom = simRom(f)
        val ecu = SimEcu(f, rom)
        val k = SimKLine(ecu, clock, echo)
        val c = SimCan(ecu, clock)
        val link: FlashLink = if (f.can) CanFlashLink(c, clock) else KLineFlashLink(k, clock)
        fun started() = also { assertEquals(f.kernelName, link.start(f, kernelOf(f))) }
    }

    private fun word(v: Int) = ByteArray(4) { (v ushr (24 - 8 * it)).toByte() }
    private fun trouble(what: () -> Unit): FlashTrouble? = try { what(); null } catch (e: FlashTrouble) { e }

    @Test fun theEcuNamesItselfWithItsRevsAndVoltage() {
        for (f in EcuFamily.entries) for (echo in listOf(true, false)) {
            val car = Car(f, echo)
            car.ecu.rpm = 812
            val s = car.link.identify()
            assertEquals("${f.name} $echo", "3F12594006", s.id)
            assertEquals(812, s.rpm)
            assertEquals(12.6, s.volts!!, .05)
        }
    }

    @Test fun theProgramGetsInAndNamesItself() {
        for (f in EcuFamily.entries) for (echo in listOf(true, false)) {
            val car = Car(f, echo)
            car.link.identify()
            var shown = 0f
            assertEquals(f.kernelName, car.link.start(f, kernelOf(f)) { assertTrue(it >= shown); shown = it })
            assertEquals(1f, shown, 1e-6f)
        }
    }

    /** After an interrupted write the ignition stays on and the program is still there: it is found, not loaded again. */
    @Test fun aRunningProgramIsFound() {
        for (f in EcuFamily.entries) {
            val car = Car(f)
            assertNull(f.name, car.link.kernel())
            // the question did the ECU's own ROM no harm
            assertEquals("3F12594006", car.link.identify().id)
            car.started()
            assertEquals(f.kernelName, car.link.kernel())
        }
    }

    /** An ECU with another key (locked by a tuner) refuses, and that is said as such: nothing is tried by force. */
    @Test fun aLockedEcuIsToldApart() {
        for (f in EcuFamily.entries) {
            val car = Car(f)
            car.ecu.locked = true
            val e = trouble { car.link.start(f, kernelOf(f)) }
            assertTrue("${f.name} $e", e is EcuRefused && e.step == FlashStep.KEY && e.code == 0x35)
            assertTrue(car.ecu.asked.count { it.startsWith("27 02") } <= 2)
        }
    }

    /** An ECU that knows the second pair of session numbers and is silent to the first. */
    @Test fun theOtherSessionIsTriedAfterASilenceToo() {
        val car = Car(EcuFamily.CAN)
        car.ecu.otherSessions = true
        assertEquals(EcuFamily.CAN.kernelName, car.link.start(EcuFamily.CAN, kernelOf(EcuFamily.CAN)))
        assertEquals(listOf("10 03", "10 43", "10 02", "10 42"), car.ecu.asked.filter { it.startsWith("10") })
    }

    /** What FastECU does not insist on: an answer to a piece of the program over CAN, and to the order to run it. */
    @Test fun theProgramRunsWithoutEveryAnswer() {
        for (f in EcuFamily.entries) for (quiet in listOf(0xB6, 0x31)) {
            if (quiet == 0xB6 && !f.can) continue
            val car = Car(f)
            car.ecu.silentTo = { it[0] == quiet.toByte() }
            assertEquals("${f.name} %02X".format(quiet), f.kernelName, car.link.start(f, kernelOf(f)))
            assertTrue("${car.clock.t} ms", car.clock.t < 30_000)
        }
    }

    /** FastECU ends the program with an empty piece over CAN, and so does this. */
    @Test fun theProgramEndsWithAnEmptyPiece() {
        val car = Car(EcuFamily.CAN)
        val sent = ArrayList<ByteArray>()
        car.c.there = { sent += it; true }
        car.started()
        val last = sent.last { it[0] == 4.toByte() && it[1] == 0xB6.toByte() }
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0x42, 0x80.toByte()), last.copyOfRange(2, 5))
    }

    @Test fun anAbsentEcuIsSilenceNotAName() {
        for (f in EcuFamily.entries) {
            val car = Car(f)
            car.ecu.dead = true
            assertTrue(trouble { car.link.identify() } is EcuSilent)
            assertNull(car.link.kernel())
        }
    }

    @Test fun commandsAndRefusalsComeThrough() {
        for (f in EcuFamily.entries) for (echo in listOf(true, false)) {
            val car = Car(f, echo).started()
            val sheet = car.link.ask(KernelCodec.READ, word(0x9400) + byteArrayOf(4, 0), 3000)
            assertArrayEquals(car.rom.copyOfRange(0x9400, 0x9800), sheet)
            assertArrayEquals(word(KernelCodec.crc32(car.rom, 0x8000, 0x8000)), car.link.ask(KernelCodec.CRC, word(0x8000) + word(0x8000), 6000))
            car.link.ask(KernelCodec.BUFFER, word(0) + car.rom.copyOf(KernelCodec.CHUNK), 1000)
            assertEquals(KernelCodec.CHUNK, car.ecu.kernel!!.index)
            assertTrue(trouble { car.link.ask(KernelCodec.ERASE, word(0x8001), 3000) } is kg.forester.sg.ecuflash.KernelRefused)
        }
    }

    /**
     * Over CAN the program waits for the rest of a cut-off command without end and takes whatever comes as that rest. So
     * after a silence an erase must not find its address in the next command.
     */
    @Test fun aCutOffCommandNeverTakesTheNextOneForItsRest() {
        for (f in EcuFamily.entries) {
            val commands = listOf(
                KernelCodec.ERASE to word(0x20000), KernelCodec.COMMIT to word(0x20000) + byteArrayOf(0x10, 0) + word(0x00080000),
                KernelCodec.BUFFER to word(0) + ByteArray(KernelCodec.CHUNK), KernelCodec.CRC to word(0x20000) + word(0x10000),
                KernelCodec.READ to word(0x20000) + byteArrayOf(4, 0), KernelCodec.VALIDATE to word(0x20000) + byteArrayOf(0x10, 0) + word(0x00080000))
            for ((cmd, data) in commands) {
                val frames = KernelCodec.frame(cmd, data, sum = !f.can)
                val pieces = if (f.can) 1 + frames.size / 7 else frames.size
                for (lost in 0 until minOf(pieces, 40)) {
                    val car = Car(f).started()
                    car.link.ask(KernelCodec.ENABLE, timeoutMs = 3000)
                    val before = car.rom.copyOf()
                    var n = 0
                    if (f.can) car.c.there = { n++ != lost } else car.k.there = { b -> if (n++ == lost) null else b }
                    val e = trouble { car.link.ask(cmd, data, 3000) }
                    car.c.there = { true }; car.k.there = { it }
                    val where = "${f.name} %02X lost $lost: $e".format(cmd)
                    if (e is EcuSilent) assertTrue(where, car.link.unjam())
                    // a question filled up must not become one about more than there is: that keeps the program busy for hours or kills it
                    if (f.can) assertEquals(where, 0, car.ecu.kernel!!.astray)
                    // the next question asks about another block, whose address must not be erased or programmed
                    val sum = car.link.ask(KernelCodec.CRC, word(0x40000) + word(0x10000), 6000)
                    assertArrayEquals(where, word(KernelCodec.crc32(before, 0x40000, 0x10000)), sum)
                    assertTrue(where, car.ecu.kernel!!.erased.all { it == 0x20000 } && car.ecu.kernel!!.written.all { it == 0x20000 })
                    if (cmd != KernelCodec.ERASE && cmd != KernelCodec.COMMIT) assertArrayEquals(where, before, car.rom)
                    assertFalse(where, car.c.stalled)
                }
            }
        }
    }

    /** Every block's own erase with any one piece of it lost: that block or none, and never the ECU's bootloader. */
    @Test fun noLostByteErasesAnotherBlock() {
        for (f in EcuFamily.entries) for (b in f.blocks.filter { it.start >= EcuFamily.BOOT }) {
            val n = if (f.can) 2 else 10
            for (lost in 0 until n) {
                val car = Car(f).started()
                car.link.ask(KernelCodec.ENABLE, timeoutMs = 3000)
                var i = 0
                if (f.can) car.c.there = { i++ != lost } else car.k.there = { v -> if (i++ == lost) null else v }
                val e = trouble { car.link.ask(KernelCodec.ERASE, word(b.start), 3000) }
                if (e is EcuSilent) assertTrue(car.link.unjam())
                assertTrue("${f.name} $b lost $lost: ${car.ecu.kernel!!.erased}", car.ecu.kernel!!.erased.all { it == b.start })
            }
        }
    }

    /** An answer that came too late belongs to its own question, not to the next of the same kind. */
    @Test fun aLateAnswerIsNotTakenForTheNextOne() {
        for (f in EcuFamily.entries) {
            val car = Car(f).started()
            assertTrue(trouble { car.link.ask(KernelCodec.CRC, word(0x40000) + word(0x20000), 20) } is EcuSilent)
            assertTrue(car.link.unjam())
            assertArrayEquals(f.name, word(KernelCodec.crc32(car.rom, 0x10000, 0x1000)), car.link.ask(KernelCodec.CRC, word(0x10000) + word(0x1000), 6000))
        }
    }

    /** What was cut off when the app itself was ended is not known to the next one: that must be as safe to fill up. */
    @Test fun aHalfCommandOfAnEarlierAppIsFilledUpAsSafely() {
        val f = EcuFamily.CAN
        for ((cmd, data) in listOf(KernelCodec.ERASE to word(0x20000), KernelCodec.COMMIT to word(0x20000) + byteArrayOf(0x10, 0) + word(0x00080000), KernelCodec.CRC to word(0x20000) + word(0x10000),
            KernelCodec.READ to word(0x20000) + byteArrayOf(4, 0), KernelCodec.VALIDATE to word(0x20000) + byteArrayOf(0x10, 0) + word(0x00080000))) {
            val car = Car(f).started()
            car.link.ask(KernelCodec.ENABLE, timeoutMs = 3000)
            val before = car.rom.copyOf()
            var n = 0
            car.c.there = { n++ == 0 }
            assertTrue(trouble { car.link.ask(cmd, data, 300) } is EcuSilent)
            car.c.there = { true }
            val next = CanFlashLink(car.c, car.clock)
            assertTrue("%02X".format(cmd), next.unjam())
            assertEquals("%02X".format(cmd), 0, car.ecu.kernel!!.astray)
            assertTrue("%02X".format(cmd), car.ecu.kernel!!.erased.isEmpty() && car.ecu.kernel!!.written.isEmpty())
            assertArrayEquals(before, car.rom)
        }
    }

    /** On the K-line the sum may happen to fit: a reading that lost its length and is filled up with FF would be one of 64 KB. */
    @Test fun aHalfQuestionOnTheKLineIsNotFilledUpIntoAHugeOne() {
        for (f in listOf(EcuFamily.STI04, EcuFamily.STI05)) {
            val car = Car(f).started()
            var n = 0
            car.k.there = { v -> if (n++ < 9) v else null }
            assertTrue(trouble { car.link.ask(KernelCodec.READ, word(0x24800) + byteArrayOf(4, 0), 300) } is EcuSilent)
            car.k.there = { it }
            assertTrue(f.name, car.link.unjam())
            assertEquals(f.name, 0, car.ecu.kernel!!.astray)
            assertArrayEquals(word(KernelCodec.crc32(car.rom, 0x10000, 0x1000)), car.link.ask(KernelCodec.CRC, word(0x10000) + word(0x1000), 6000))
        }
    }

    @Test fun aSwitchedOffEcuIsNotThereAnyMore() {
        for (f in EcuFamily.entries) {
            val car = Car(f).started()
            car.ecu.power(); car.ecu.dead = true
            assertTrue(trouble { car.link.ask(KernelCodec.ID, timeoutMs = 1000) } is EcuSilent)
            assertFalse(car.link.unjam())
        }
    }
}

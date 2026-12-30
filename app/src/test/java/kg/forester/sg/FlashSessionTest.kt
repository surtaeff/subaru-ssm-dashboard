package kg.forester.sg

import kg.forester.sg.ecuflash.CanFlashLink
import kg.forester.sg.ecuflash.EcuAsleep
import kg.forester.sg.ecuflash.EcuFamily
import kg.forester.sg.ecuflash.EcuKnown
import kg.forester.sg.ecuflash.EcuLost
import kg.forester.sg.ecuflash.FlashLink
import kg.forester.sg.ecuflash.FlashNote
import kg.forester.sg.ecuflash.FlashRules
import kg.forester.sg.ecuflash.FlashSession
import kg.forester.sg.ecuflash.FlashShelf
import kg.forester.sg.ecuflash.FlashTrouble
import kg.forester.sg.ecuflash.FlashWay
import kg.forester.sg.ecuflash.KLineFlashLink
import kg.forester.sg.ecuflash.KernelCodec
import kg.forester.sg.rom.RomChecksum
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A go with an ECU from end to end: what is refused, what is kept, and how an interrupted write is brought to its end. */
class FlashSessionTest {
    @get:Rule val tmp = TemporaryFolder()

    private val name = "A2XX001B"
    private val id = "3F12594006"

    private inner class Garage(val f: EcuFamily) {
        val clock = SimClock()
        val was = simRom(f)
        val ecu = SimEcu(f, was.copyOf())
        val k = SimKLine(ecu, clock)
        val c = SimCan(ecu, clock)
        val shelf = FlashShelf(tmp.newFolder())
        var volts: Double? = null
        var phone: Pair<Int?, Boolean> = 80 to false
        var known: EcuKnown? = EcuKnown(f, listOf("A2ZZ001B" to 0x2004, name to 0x2000))
        /** What the cable can: a KKL only the K-line. */
        var cans = listOf(false, true)

        private inner class Way(override val can: Boolean) : FlashWay {
            override fun open(): FlashLink {
                // the wrong way for this ECU leads to nobody
                val e = if (can == f.can) ecu else SimEcu(f, ecu.rom).also { it.dead = true }
                return if (can) CanFlashLink(if (e === ecu) c else SimCan(e, clock), clock) else KLineFlashLink(if (e === ecu) k else SimKLine(e, clock), clock)
            }
            override fun close() {}
            override fun volts() = volts
        }

        fun session(stop: () -> Boolean = { false }) = FlashSession(cans.map { Way(it) }, shelf, { if (it == id) known else null }, ::kernelOf, { phone }, stop = stop, time = { clock.t })
        /** Nothing gets through any more: the cable is out. */
        fun cut(yes: Boolean) { k.there = if (yes) { _ -> null } else { b -> b }; c.there = { !yes } }
        /** The cable goes out when the program has taken [n] of [cmd]. */
        fun cutAfter(cmd: Int, n: Int) {
            val now = { ecu.kernel?.commands?.count { it == cmd } ?: 0 }
            k.there = { b -> if (now() >= n) null else b }; c.there = { now() < n }
        }
    }

    private fun trouble(what: () -> Unit): FlashTrouble? = try { what(); null } catch (e: FlashTrouble) { e }

    @Test fun readTryWrite() {
        for (f in EcuFamily.entries) {
            val g = Garage(f); val s = g.session(); val to = edited(g.was)
            s.connect()
            val p = s.plan("new.bin", to)
            assertArrayEquals(g.was, p.copy)
            assertArrayEquals(g.was, g.shelf.load(g.shelf.copies(id).single().sha))
            s.tryOut(p)
            assertArrayEquals(g.was, g.ecu.rom)
            s.write(p)
            assertArrayEquals(f.name, to, g.ecu.rom)
            assertNull(g.shelf.note())
            // what is in there now is known without reading it again, and the first copy stays
            assertEquals(2, g.shelf.copies(id).size)
            val reads = g.ecu.kernel!!.commands.count { it == KernelCodec.READ }
            assertArrayEquals(to, s.copy())
            assertEquals(reads, g.ecu.kernel!!.commands.count { it == KernelCodec.READ })
        }
    }

    @Test fun noWriteWithoutATrialOfTheSameBytes() {
        val g = Garage(EcuFamily.STI04); val s = g.session(); s.connect()
        val p = s.plan("a.bin", edited(g.was)); val q = s.plan("b.bin", edited(g.was, 0x24010))
        assertNotNull(trouble { s.write(p) })
        s.tryOut(q)
        assertNotNull(trouble { s.write(p) })
        s.tryOut(p)
        // changed behind the plan's back after the trial
        p.rom[0x24000] = 1
        assertNotNull(trouble { s.write(p) })
        assertArrayEquals(g.was, g.ecu.rom)
        assertNull(g.shelf.note())
    }

    @Test fun theCarAndThePhoneMustBeReady() {
        val f = EcuFamily.STI05
        fun refused(set: Garage.() -> Unit): String {
            val g = Garage(f); g.set(); val s = g.session(); s.connect()
            val e = trouble { s.plan("a.bin", edited(g.was)) }
            assertArrayEquals(g.was, g.ecu.rom)
            return e!!.message!!
        }
        assertTrue("двигатель работает" in refused { ecu.rpm = 700 })
        assertTrue("11.6 В" in refused { ecu.volts = 11.6 })
        assertTrue("11.2 В" in refused { volts = 11.2 })
        assertTrue("29 %" in refused { phone = 29 to false })
        // on a charger, and a head unit that has no battery at all
        for (ok in listOf(5 to true, null to false)) { val g = Garage(f); g.phone = ok; val s = g.session(); s.connect(); s.plan("a.bin", edited(g.was)) }
        // the voltage is looked at once more right before the write
        val g = Garage(f); val s = g.session(); s.connect(); val p = s.plan("a.bin", edited(g.was)); s.tryOut(p); g.volts = 11.0
        assertTrue("11.0 В" in trouble { s.write(p) }!!.message!!)
        assertArrayEquals(g.was, g.ecu.rom)
    }

    @Test fun aFileThatIsNotForThisEcuIsRefused() {
        val f = EcuFamily.STI04; val was = simRom(f)
        fun no(rom: ByteArray, copy: ByteArray = was) = FlashRules.file(f, copy, rom, name, 0x2000)
        assertNull(no(edited(was)))
        assertTrue("размер" in no(ByteArray(0x100000))!!)
        assertTrue("версии" in no(edited(was).also { "A2YY001B".toByteArray().copyInto(it, 0x2000) })!!)
        assertTrue("32 КБ" in no(edited(was).also { it[0x7FFF] = (it[0x7FFF] + 1).toByte() })!!)
        assertTrue("не сходится" in no(edited(was).also { it[0x24000]++ })!!)
        assertTrue("не умеет" in no(edited(was).also { it.fill(1, it.size - 0x480, it.size - 0x100) })!!)
        assertTrue("уже точно такая" in no(was.copyOf())!!)
        assertTrue("пусто" in no(edited(was).also { it.fill(-1, 0x30000, 0x40000); RomChecksum.fix(it) })!!)
        assertTrue("не запустит" in no(edited(was).also { it.fill(-1, it.size - 4, it.size) })!!)
        val off = edited(was).also { b -> val w = java.nio.ByteBuffer.wrap(b); for (i in 0 until 17) { val at = b.size - 0x480 + i * 12; w.putInt(at, 0); w.putInt(at + 4, 0); w.putInt(at + 8, RomChecksum.TOTAL) } }
        assertEquals(RomChecksum.State.OFF, RomChecksum.state(off))
        assertTrue("отключена" in no(off)!!)
        assertNull(no(edited(off).also { it[0x24000] = 7 }, off))
        assertTrue("описании" in FlashRules.file(f, was, edited(was), "A2YY001B", 0x2000)!!)
    }

    @Test fun anUnknownEcuIsLeftAlone() {
        val g = Garage(EcuFamily.CAN); g.known = null
        assertTrue(id in trouble { g.session().connect() }!!.message!!)
        assertTrue(g.ecu.asked.none { it.startsWith("27") || it.startsWith("10") || it.startsWith("34") })
    }

    @Test fun aKLineCableIsNotEnoughForCan() {
        val g = Garage(EcuFamily.STI05); g.cans = listOf(false); g.known = EcuKnown(EcuFamily.CAN, listOf(name to 0x2000))
        assertTrue("OpenPort 2.0" in trouble { g.session().connect() }!!.message!!)
        assertTrue(g.ecu.asked.none { it.startsWith("27") })
    }

    /** «Switch the ignition off» is said only when our program may be in the ECU. */
    @Test fun theIgnitionMattersOnlyAfterOurProgram() {
        val g = Garage(EcuFamily.STI05); g.known = null
        val s = g.session(); assertNotNull(trouble { s.connect() }); assertFalse(s.entered)
        g.known = EcuKnown(g.f, listOf(name to 0x2000)); g.volts = 11.0
        val t = g.session(); t.connect(); assertTrue(t.entered)
        assertNotNull(trouble { t.plan("new.bin", edited(g.was)) }); assertTrue(t.entered)
    }

    /** What a try will be refused for anyway is said before our program goes in: the ignition can stay as it is. */
    @Test fun whatIsMissingIsSaidBeforeTheEcuIsEntered() {
        for (f in EcuFamily.entries) {
            fun refused(rom: (ByteArray) -> ByteArray = { edited(it) }, set: Garage.() -> Unit = {}): String {
                val g = Garage(f); g.set(); val s = g.session()
                val e = trouble { s.connect(rom(g.was)) }
                assertNotNull(f.name, e)
                assertFalse(f.name, s.entered)
                assertTrue(f.name, g.ecu.asked.none { it.startsWith("27") || it.startsWith("10") || it.startsWith("34") })
                return e!!.message!!
            }
            assertTrue("29 %" in refused { phone = 29 to false })
            assertTrue("11.6 В" in refused { ecu.volts = 11.6 })
            assertTrue("двигатель работает" in refused { ecu.rpm = 700 })
            assertTrue("не сходится" in refused({ was -> edited(was).also { it[0x24000]++ } }))
            // with everything in place it goes on, and reading asks for nothing of this
            val g = Garage(f); val s = g.session(); s.connect(edited(g.was)); assertTrue(s.entered)
            val r = Garage(f); r.phone = 5 to false; r.session().connect()
        }
    }

    /** The log of a write says what the power was like before it. */
    @Test fun theLogCarriesThePower() {
        val said = ArrayList<String>(); val was = kg.forester.sg.ecuflash.FlashLog.to
        kg.forester.sg.ecuflash.FlashLog.to = { said.add(it) }
        try {
            val g = Garage(EcuFamily.STI04); g.ecu.volts = 12.4; g.phone = 57 to true
            val s = g.session(); val to = edited(g.was); s.connect(to); val p = s.plan("a.bin", to); s.tryOut(p); g.volts = 12.3; s.write(p)
        } finally { kg.forester.sg.ecuflash.FlashLog.to = was }
        assertTrue(said.toString(), "ready? 12.4 V, phone 57 %, charging, 0 rpm" in said)
        assertTrue(said.toString(), "before the write: 12.3 V, phone 57 %, charging" in said)
    }

    /** The cable comes out at every stage of the write; put back, the write goes on, in a new run of the app too. */
    @Test fun anInterruptedWriteIsBroughtToItsEnd() {
        for (f in EcuFamily.entries) for ((cmd, n) in listOf(KernelCodec.ERASE to 3, KernelCodec.BUFFER to if (f == EcuFamily.STI04) 350 else 700, KernelCodec.COMMIT to 1, KernelCodec.COMMIT to 9, KernelCodec.ERASE to 4)) for (back in listOf(false, true)) {
            val g = Garage(f); val s = g.session(); val to = edited(g.was)
            s.connect()
            val p = s.plan("new.bin", to)
            s.tryOut(p)
            g.cutAfter(cmd, n)
            val where = "${f.name} %02X $n".format(cmd)
            assertTrue(where, trouble { s.write(p) } is EcuLost)
            assertTrue(where, s.touched)
            assertEquals(where, p.romSha, g.shelf.note()!!.rom)
            g.cut(false); g.clock.sleep(5000)
            g.session().resume(back)
            assertArrayEquals(where, if (back) g.was else to, g.ecu.rom)
            assertNull(g.shelf.note())
        }
    }

    /** The cable goes in the middle of a command: the program waits for its rest and does not answer, but it is there. */
    @Test fun aProgramStuckInHalfACommandIsFoundAgain() {
        for (f in EcuFamily.entries) {
            val g = Garage(f); val s = g.session(); val to = edited(g.was)
            s.connect(); val p = s.plan("new.bin", to); s.tryOut(p)
            var gone = false
            // the second real erase loses its last piece, and everything after it
            val second = { (g.ecu.kernel?.erased?.size ?: 0) == 1 }
            val head = ArrayDeque<Int>()
            g.c.there = { x -> if (second() && x[0].toInt() and 0xF0 == 0x10 && x[6] == KernelCodec.ERASE.toByte()) { gone = true; true } else !gone }
            g.k.there = { b -> head.addLast(b); if (head.size > 5) head.removeFirst(); if (gone) null else { if (second() && head.toList() == listOf(0xBE, 0xEF, 0, 5, KernelCodec.ERASE)) gone = true; b } }
            assertTrue(f.name, trouble { s.write(p) } is EcuLost)
            assertTrue(f.name, !f.can || g.c.stalled)
            g.k.there = { it }; g.c.there = { true }
            g.session().resume(false)
            assertArrayEquals(f.name, to, g.ecu.rom)
        }
    }

    @Test fun anErasedEcuAfterTheIgnitionIsToldPlainly() {
        val g = Garage(EcuFamily.STI04); val s = g.session(); s.connect()
        val p = s.plan("new.bin", edited(g.was)); s.tryOut(p); g.cutAfter(KernelCodec.COMMIT, 2)
        assertTrue(trouble { s.write(p) } is EcuLost)
        g.cut(false); g.ecu.power(); g.ecu.dead = true
        assertTrue(trouble { g.session().resume(false) } is EcuAsleep)
        assertNotNull("still to be finished", g.shelf.note())
        // it did wake up after all: its own ROM answers, and the write goes on from the beginning
        g.ecu.dead = false
        g.session().resume(false)
        assertArrayEquals(p.rom, g.ecu.rom)
    }

    /** Without a whole ROM the ECU does not say its ID any more, but its bootloader still lets the program in: the write goes on. */
    @Test fun anErasedEcuIsWrittenThroughItsBootloader() {
        for (f in EcuFamily.entries) {
            val g = Garage(f); val s = g.session(); s.connect()
            val p = s.plan("new.bin", edited(g.was)); s.tryOut(p); g.cutAfter(KernelCodec.COMMIT, 2)
            assertTrue(trouble { s.write(p) } is EcuLost)
            g.cut(false); g.ecu.power()
            if (f.can) g.ecu.silentTo = { it[0] == 0xAA.toByte() } else assertTrue(g.ecu.boot)
            g.session().resume(false)
            assertArrayEquals(f.name, p.rom, g.ecu.rom)
            assertNull(g.shelf.note())
        }
    }

    /** A K-line ECU that keeps quiet about its ID only, but goes the usual way in: that way is tried as well. */
    @Test fun aQuietEcuIsWrittenTheUsualWay() {
        for (f in EcuFamily.entries.filter { !it.can }) {
            val g = Garage(f); val s = g.session(); s.connect()
            val p = s.plan("new.bin", edited(g.was)); s.tryOut(p); g.cutAfter(KernelCodec.COMMIT, 2)
            assertTrue(trouble { s.write(p) } is EcuLost)
            g.cut(false); g.was.copyInto(g.ecu.rom); g.ecu.power()
            g.ecu.silentTo = { it[0] in listOf(0xBF.toByte(), 0xA8.toByte()) }
            g.session().resume(false)
            assertArrayEquals(f.name, p.rom, g.ecu.rom)
        }
    }

    /**
     * The power goes at any stage of the write: the ECU must never take the half of a ROM for a whole one and run it, or
     * nothing gets in any more. Its bootloader waits instead, and the write goes on.
     */
    @Test fun withoutPowerTheEcuStaysInItsBootloader() {
        for (f in EcuFamily.entries.filter { !it.can }) for ((cmd, n) in listOf(KernelCodec.ERASE to 3, KernelCodec.ERASE to 4, KernelCodec.ERASE to 5, KernelCodec.COMMIT to 1, KernelCodec.COMMIT to 5, KernelCodec.COMMIT to if (f == EcuFamily.STI04) 20 else 40)) {
            val g = Garage(f); val s = g.session(); s.connect()
            val p = s.plan("new.bin", edited(g.was)); s.tryOut(p); g.cutAfter(cmd, n)
            val where = "${f.name} %02X $n".format(cmd)
            assertTrue(where, trouble { s.write(p) } is EcuLost)
            g.cut(false); g.ecu.power()
            assertFalse("$where: it runs half a ROM", g.ecu.dead)
            assertTrue(where, g.ecu.boot)
            g.session().resume(false)
            assertArrayEquals(where, p.rom, g.ecu.rom)
        }
    }

    /** Without the green connectors a K-line ECU lets nothing in: the driver is told which, and nothing has changed. */
    @Test fun theTestConnectorsAreAskedFor() {
        for (f in EcuFamily.entries.filter { !it.can }) {
            val g = Garage(f); g.ecu.joined = false
            val s = g.session()
            assertTrue(f.name, "зелёные разъёмы" in trouble { s.connect() }!!.message!!)
            assertTrue(s.entered)
            g.ecu.joined = true; g.ecu.power()
            val t = g.session(); t.connect(); val p = t.plan("new.bin", edited(g.was)); t.tryOut(p); g.cutAfter(KernelCodec.COMMIT, 2)
            assertTrue(trouble { t.write(p) } is EcuLost)
            // and the same in the bootloader
            g.cut(false); g.ecu.joined = false; g.ecu.power()
            assertTrue(f.name, "зелёные разъёмы" in trouble { g.session().resume(false) }!!.message!!)
            assertNotNull(g.shelf.note())
            g.ecu.joined = true; g.ecu.power()
            g.session().resume(false)
            assertArrayEquals(f.name, p.rom, g.ecu.rom)
        }
    }

    /** The same silence from another ECU: its own bootloader gives it away, and nothing in it is erased. */
    @Test fun aSilentStrangerIsNotErased() {
        for (f in EcuFamily.entries) {
            val g = Garage(f)
            g.shelf.begin(FlashNote(id, f, "x.bin", g.shelf.put(simRom(f, 2)), g.shelf.put(simRom(f, 3)), 1))
            g.ecu.silentTo = { it[0] == 0xAA.toByte() }
            if (!f.can) { g.ecu.rom.fill(-1, f.romSize - 4, f.romSize); g.ecu.power() }
            val held = g.ecu.rom.copyOf()
            assertTrue(f.name, "другой блок" in trouble { g.session().resume(false) }!!.message!!)
            assertArrayEquals(f.name, held, g.ecu.rom)
            assertTrue(g.ecu.kernel!!.erased.isEmpty())
        }
    }

    /** Either switch of the writing puts the chip's programming voltage on: a mere copy goes without both. */
    @Test fun readingTouchesNothingOfTheWriting() {
        for (f in EcuFamily.entries) {
            val g = Garage(f); val s = g.session(); s.connect()
            assertArrayEquals(g.was, s.copy())
            assertTrue(f.name, g.ecu.kernel!!.commands.none { it >= KernelCodec.ENABLE })
        }
    }

    /** Another car's ECU on the cable: the write begun in the first one is not finished in it. */
    @Test fun theWriteGoesOnOnlyInItsOwnEcu() {
        val g = Garage(EcuFamily.STI05); val other = Garage(EcuFamily.STI05)
        val sha = g.shelf.put(simRom(g.f, 2)); val copy = g.shelf.put(simRom(g.f, 3))
        g.shelf.begin(FlashNote("AAAAAAAAAA", g.f, "x.bin", sha, copy, 1))
        assertTrue("другой блок" in trouble { g.session().resume(false) }!!.message!!)
        // its program already running, so it cannot say its ID: the bootloader tells it apart
        other.shelf.begin(FlashNote(id, other.f, "x.bin", other.shelf.put(simRom(g.f, 2)), other.shelf.put(simRom(g.f, 3)), 1))
        other.session().connect()
        assertTrue("другой блок" in trouble { other.session().resume(false) }!!.message!!)
        assertArrayEquals(other.was, other.ecu.rom)
    }

    @Test fun aProgramLeftFromBeforeIsNotBuiltUpon() {
        val g = Garage(EcuFamily.STI04); g.session().connect()
        assertTrue("осталась программа" in trouble { g.session().connect() }!!.message!!)
    }

    /** The program writes although it was told not to: the driver is not told that nothing changed, and the copy goes back. */
    @Test fun aTrialThatWroteIsMended() {
        val g = Garage(EcuFamily.STI04); val s = g.session(); s.connect()
        val p = s.plan("new.bin", edited(g.was))
        g.ecu.kernel!!.deaf = true
        assertTrue("изменила" in trouble { s.tryOut(p) }!!.message!!)
        assertTrue(s.touched)
        assertNotNull(g.shelf.note())
        assertNotNull("and no write after it", trouble { s.write(p) })
        g.session().resume(true)
        assertArrayEquals(g.was, g.ecu.rom)
        assertNull(g.shelf.note())
    }

    @Test fun aDamagedCopyIsNoCopy() {
        val dir = tmp.newFolder(); val shelf = FlashShelf(dir); val rom = simRom(EcuFamily.STI04)
        val sha = shelf.keep(id, rom, 5)
        assertArrayEquals(rom, shelf.load(sha))
        java.io.RandomAccessFile(java.io.File(dir, "$sha.bin"), "rw").use { it.seek(1000); it.write(1); it.write(2) }
        assertNull(shelf.load(sha))
        // and it is put there anew when the same is read again
        shelf.keep(id, rom, 6)
        assertArrayEquals(rom, shelf.load(sha))
        assertEquals(1, shelf.copies(id).size)
    }
}

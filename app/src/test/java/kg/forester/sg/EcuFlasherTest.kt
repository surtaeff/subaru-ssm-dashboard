package kg.forester.sg

import kg.forester.sg.ecuflash.CanFlashLink
import kg.forester.sg.ecuflash.EcuFamily
import kg.forester.sg.ecuflash.EcuFlasher
import kg.forester.sg.ecuflash.FlashLink
import kg.forester.sg.ecuflash.FlashPhase
import kg.forester.sg.ecuflash.FlashRules
import kg.forester.sg.ecuflash.FlashStopped
import kg.forester.sg.ecuflash.FlashTrouble
import kg.forester.sg.ecuflash.KLineFlashLink
import kg.forester.sg.ecuflash.Kernel
import kg.forester.sg.ecuflash.KernelCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading, the trial and the writing, on a line that loses and bends what goes over it. */
class EcuFlasherTest {
    private class Bench(val f: EcuFamily, val stop: () -> Boolean = { false }) {
        val clock = SimClock()
        val was = simRom(f)
        val rom = was.copyOf()
        val ecu = SimEcu(f, rom)
        val k = SimKLine(ecu, clock)
        val c = SimCan(ecu, clock)
        val link: FlashLink = if (f.can) CanFlashLink(c, clock) else KLineFlashLink(k, clock)
        val phases = ArrayList<FlashPhase>()
        val flasher = EcuFlasher(f, Kernel(link), { p, d -> assertTrue("$p $d", d in 0f..1.0001f); if (phases.lastOrNull() != p) phases += p }, stop)
        val ram get() = ecu.kernel!!
        init { link.start(f, kernelOf(f)); flasher.prepare() }

        /** One in [n] pieces gets lost or bent (a CAN frame only lost). */
        fun noise(seed: Int, n: Int) {
            val r = java.util.Random(seed.toLong())
            val byte = { b: Int -> when (r.nextInt(n)) { 0 -> null; 1 -> b xor (1 shl r.nextInt(8)); else -> b } }
            k.there = byte; k.back = byte
            c.there = { r.nextInt(n) != 0 }; c.back = { r.nextInt(n) != 0 }
        }
    }

    private fun trouble(what: () -> Unit): FlashTrouble? = try { what(); null } catch (e: FlashTrouble) { e }

    @Test fun theRomIsReadAsItIs() {
        for (f in EcuFamily.entries) { val b = Bench(f); assertArrayEquals(f.name, b.was, b.flasher.read()); assertTrue(b.ram.erased.isEmpty()) }
    }

    @Test fun aNoisyLineOnlyMakesTheReadingLonger() {
        for (f in listOf(EcuFamily.STI04, EcuFamily.CAN)) { val b = Bench(f); b.noise(7, if (f.can) 4000 else 20000); assertArrayEquals(f.name, b.was, b.flasher.read()) }
    }

    /** Bent so that the message's own sum still fits, every time in the same place: only the block's sum shows it. */
    @Test fun aWrongReadingIsNotTakenForTheRom() {
        val b = Bench(EcuFamily.STI04)
        var of = 0; var n = 0
        b.k.back = { v ->
            if (b.ram.commands.size != of) { of = b.ram.commands.size; n = 0 }
            n++
            if (b.ram.commands.last() != KernelCodec.READ) v else when (n) { 100 -> v + 1 and 0xFF; 101 -> v - 1 and 0xFF; else -> v }
        }
        assertTrue("по-разному" in trouble { b.flasher.read() }!!.message!!)
    }

    /** One piece lost, one answer lost, one order to program lost: each costs a page sent again, never a second erase. */
    @Test fun aLostPieceDoesNotCostAnErase() {
        for (f in EcuFamily.entries) for (nth in 1..3) {
            val b = Bench(f)
            val to = edited(b.was); val blocks = FlashRules.blocks(f, b.was, to)
            fun taken(cmd: Int) = b.ram.commands.count { it == cmd }
            val lost = HashSet<String>(); var piece = 0
            // the [nth] byte (a frame on CAN) of what is being sent then
            fun gone(what: String, now: Boolean, n: Int = nth): Boolean { if (!now || what in lost) return false; if (++piece < n) return false; piece = 0; lost += what; return true }
            val there = { gone("piece", taken(KernelCodec.BUFFER) == 60) || gone("order", taken(KernelCodec.VALIDATE) == taken(KernelCodec.COMMIT) + 1 && taken(KernelCodec.COMMIT) == 5) }
            val back = { gone("answer", taken(KernelCodec.BUFFER) == 30, if (f.can) 1 else nth) }
            b.k.there = { if (there()) null else it }; b.c.there = { !there() }
            b.k.back = { if (back()) null else it }; b.c.back = { !back() }
            b.flasher.write(to, blocks) {}
            assertEquals("${f.name} $nth", setOf("piece", "order", "answer"), lost)
            assertArrayEquals("${f.name} $nth", to, b.rom)
            assertEquals("${f.name} $nth", listOf(blocks.last().start) + blocks.map { it.start }, b.ram.erased)
        }
    }

    /** Sums that happen to stay the same change nothing in the last block: it goes with the others all the same, for the ROM's last word. */
    @Test fun theLastBlockIsAlwaysAmongThem() {
        val f = EcuFamily.STI04; val was = simRom(f)
        val to = was.copyOf().also { for (i in 0..3) { it[0x24000 + i] = was[0x24004 + i]; it[0x24004 + i] = was[0x24000 + i] } }
        assertEquals(kg.forester.sg.rom.RomChecksum.State.OK, kg.forester.sg.rom.RomChecksum.state(to))
        assertEquals(listOf(0x20000, f.blocks.last().start), FlashRules.blocks(f, was, to).map { it.start })
        assertTrue(FlashRules.blocks(f, was, was).isEmpty())
    }

    /** A cell of a block already done changes while the next one is written: the last look finds it, and that block is written again. */
    @Test fun whatWentWrongAfterwardsIsFoundAtTheEnd() {
        val b = Bench(EcuFamily.STI05)
        val to = edited(b.was); val blocks = FlashRules.blocks(b.f, b.was, to)
        // once only: the last block is written after the others in each round
        var bent = false
        b.ram.programmed = { at -> if (at == blocks.last().start && !bent) { bent = true; b.rom[0x25000] = (b.rom[0x25000].toInt() xor 1).toByte() } }
        b.flasher.write(to, blocks) {}
        assertArrayEquals(to, b.rom)
        assertEquals(2, b.ram.erased.count { it == 0x20000 })
    }

    /** What cannot be put right in the end is not left looking like a whole ROM: its last word is gone again. */
    @Test fun aRomThatDoesNotAddUpIsNotLeftToRun() {
        for (f in EcuFamily.entries) {
            val b = Bench(f)
            val to = edited(b.was); val blocks = FlashRules.blocks(f, b.was, to)
            b.ram.programmed = { at -> if (at == blocks.last().start) b.rom[0x25000] = (b.rom[0x25000].toInt() xor 1).toByte() }
            val e = trouble { b.flasher.write(to, blocks) {} }
            assertTrue("$e", e != null && "части 020000-" in e.message!! && "${blocks.last()}" !in e.message!!)
            assertTrue(f.name, b.rom.takeLast(4).all { it == (-1).toByte() })
        }
    }

    @Test fun onlyWhatDiffersIsWritten() {
        for (f in EcuFamily.entries) {
            val b = Bench(f)
            val to = edited(b.was)
            val blocks = FlashRules.blocks(f, b.was, to)
            // the block with the cell and the last one, where the sums are kept
            assertEquals(listOf(0x20000, f.blocks.last().start), blocks.map { it.start })
            var begun = 0
            b.flasher.write(to, blocks) { begun++; assertTrue("before the first erase", b.ram.erased.isEmpty()) }
            assertArrayEquals(f.name, to, b.rom)
            // the last word of the ROM tells the ECU that there is one: gone before anything else, and back after everything else
            assertEquals(listOf(f.blocks.last().start, 0x20000, f.blocks.last().start), b.ram.erased)
            assertEquals(f.romSize - KernelCodec.PAGE, b.ram.written.last())
            assertEquals(1, begun)
            assertTrue(b.flasher.touched)
            assertFalse("left as it was found: no writing", b.ram.enabled)
        }
    }

    @Test fun theTrialChangesNothing() {
        for (f in EcuFamily.entries) {
            val b = Bench(f)
            val to = edited(b.was)
            b.flasher.tryOut(to, FlashRules.blocks(f, b.was, to))
            assertArrayEquals(f.name, b.was, b.rom)
            assertTrue(b.ram.erased.isEmpty() && b.ram.written.isEmpty() && KernelCodec.COMMIT !in b.ram.commands)
            assertFalse(b.flasher.touched)
        }
    }

    /** Whatever the line does, there are two ends: the file is in the ECU to the last byte, or it is said that it is not. */
    @Test fun onABadLineItIsDoneOrSaidNotToBe() {
        var done = 0; var not = 0
        for (f in EcuFamily.entries) for (seed in 1..10) {
            val b = Bench(f)
            val to = edited(b.was, at = 0x8100)
            val blocks = FlashRules.blocks(f, b.was, to).take(1)
            val half = b.was.copyOf().also { to.copyInto(it, blocks[0].start, blocks[0].start, blocks[0].end) }
            b.noise(seed, if (f.can) listOf(300, 3000, 20000)[seed % 3] else listOf(2000, 20000, 100000)[seed % 3])
            val e = trouble { b.flasher.write(half, blocks) {} }
            if (e == null) { done++; assertArrayEquals("${f.name} $seed", half, b.rom) } else not++
            assertArrayEquals("${f.name} $seed bootloader", b.was.copyOf(EcuFamily.BOOT), b.rom.copyOf(EcuFamily.BOOT))
            assertTrue("${f.name} $seed ${b.ram.erased}", b.ram.erased.all { it == blocks[0].start })
            assertTrue("${f.name} $seed", b.ram.written.all { it in blocks[0].start until blocks[0].end })
            assertArrayEquals("${f.name} $seed other blocks", b.was.copyOfRange(blocks[0].end, b.was.size), b.rom.copyOfRange(blocks[0].end, b.was.size))
        }
        assertTrue("$done done, $not not", done >= 15)
    }

    @Test fun aWornCellIsNotCalledDone() {
        for (f in EcuFamily.entries) {
            val b = Bench(f)
            val to = edited(b.was)
            b.ram.stuck = 0x24000
            to[0x24000] = 0
            val e = trouble { b.flasher.write(to, FlashRules.blocks(f, b.was, to)) {} }
            assertTrue("$e", e != null && "020000" in e.message!!)
            assertEquals(EcuFlasher.TRIES, b.ram.erased.count { it == 0x20000 })
            // the ECU waits in its bootloader after the ignition, wherever the cell is
            assertTrue(f.name, b.rom.takeLast(4).all { it == (-1).toByte() })
            val c = Bench(f); val near = f.romSize - 0x2000
            c.ram.stuck = near; val other = edited(c.was).also { it[near] = 0 }
            assertTrue(trouble { c.flasher.write(other, FlashRules.blocks(f, c.was, other)) {} } != null)
            assertTrue(f.name, c.rom.takeLast(4).all { it == (-1).toByte() })
        }
    }

    /** The block with the bootloader cannot even be asked for. */
    @Test fun theBootloaderIsNeverGivenToErase() {
        val b = Bench(EcuFamily.STI04)
        val e = runCatching { b.flasher.write(b.was, listOf(b.f.blocks[7])) {} }.exceptionOrNull()
        assertTrue("$e", e is IllegalArgumentException)
        assertTrue(b.ram.erased.isEmpty())
    }

    @Test fun stoppingIsPossibleUntilTheFirstErase() {
        for (f in EcuFamily.entries) {
            var stop = false
            val b = Bench(f) { stop }
            val to = edited(b.was); val blocks = FlashRules.blocks(f, b.was, to)
            stop = true
            assertTrue(trouble { b.flasher.read() } is FlashStopped)
            assertTrue(trouble { b.flasher.tryOut(to, blocks) } is FlashStopped)
            assertTrue(trouble { b.flasher.write(to, blocks) {} } is FlashStopped)
            assertArrayEquals(b.was, b.rom)
            stop = false
            b.flasher.write(to, blocks) { stop = true }
            assertArrayEquals("begun, it goes to its end", to, b.rom)
        }
    }

    /** A note that could not be saved: nothing is erased. */
    @Test fun withoutTheNoteNothingBegins() {
        val b = Bench(EcuFamily.STI05)
        val to = edited(b.was)
        assertTrue(trouble { b.flasher.write(to, FlashRules.blocks(b.f, b.was, to)) { throw FlashTrouble("no room") } } != null)
        assertArrayEquals(b.was, b.rom)
        assertFalse(b.flasher.touched)
    }
}

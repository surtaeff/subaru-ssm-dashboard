package kg.forester.sg

import kg.forester.sg.data.EcuCaps
import kg.forester.sg.service.HandBits
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.RrExpr
import kg.forester.sg.ssm.RrParam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * S-05: capability bits set by hand on addresses the ECU lacks. Z259PJUQ (bit 12.5 by hand): the fuel sender read
 * 0xFF = 5.10 V on all 1231 reads; MGHQMW3K (bit 10.6): the MAF voltage 0xFF = 5.10 V on all 111.
 */
class HandBitsTest {
    private fun caps(vararg bits: Pair<Int, Int>) = ByteArray(48).also { b ->
        bits.forEach { (byte, bit) -> b[byte - 8] = (b[byte - 8].toInt() or (1 shl bit)).toByte() }
    }
    private fun init(vararg bits: Pair<Int, Int>) = EcuInit("A41009", "2F04207006", caps(*bits))

    // the ECU's own: coolant 8.6, rpm 8.0, timing 9.6, MAF 9.4; by hand: the fuel sender 12.5
    private val own = arrayOf(8 to 6, 8 to 0, 9 to 6, 9 to 4)
    private val raw = init(*own)
    private val base = intArrayOf(EcuParams.COOLANT, EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.TIMING, EcuParams.MAF_H, EcuParams.MAF_L)

    private fun std(id: String, addr: Int, capByte: Int, capBit: Int, f: String, len: Int = 1, gauge: Pair<Float, Float>? = null) =
        RrParam(id, RrParam.Kind.STD, 1, id, id, "", addr, len, -1, "", "0.00", "", RrExpr.parse(f), emptyList(), emptyMap(),
            capByte = capByte, capBit = capBit, gauge = gauge)

    private val mafV = std("P18", 0x1D, 10, 6, "x/50")

    private fun read(h: HandBits, addrs: IntArray, vararg values: Int, from: Long = 0L, n: Int = 10, stepMs: Long = 250L) {
        repeat(n) { i -> h.see(addrs, ByteArray(values.size) { values[it].toByte() }, from + i * stepMs) }
    }

    @Test fun aFuelSenderThatAnswersOnly0xFFIsLeftOutAndTold() {
        val logs = mutableListOf<String>()
        val h = HandBits { logs += it }
        val list = base + EcuParams.FUEL_LEVEL_V
        h.setup(raw, init(*own, 12 to 5), list, emptyList(), emptyList())
        val skip = h.skipping(emptySet())
        // hidden from the first read on: no 5.10 V on the screen or in the log while it is looked at
        assertTrue(h.hides(EcuParams.FUEL_LEVEL_V))
        read(h, intArrayOf(EcuParams.FUEL_LEVEL_V), 0xFF, n = 9)
        assertTrue(logs.isEmpty())
        read(h, intArrayOf(EcuParams.FUEL_LEVEL_V), 0xFF, from = 9 * 250L, n = 1)
        assertTrue(h.hides(EcuParams.FUEL_LEVEL_V))
        assertEquals(HandBits.State.JUNK, h.state(12 to 5))
        assertEquals(1, logs.size)
        assertTrue(logs[0], logs[0].startsWith("bit 12.5 set by hand, the ECU answers 0xFF at 2E"))
        val snap = EcuParams.decode(list, byteArrayOf(0x5A, 0, 0x30, 0x90.toByte(), 0, 0x50, -1), 0, skip)
        assertNull(snap.fuelSensorV)
        assertEquals(50, snap.coolantC)
        // the ECU's own bits stay as they are
        assertFalse(h.hides(EcuParams.COOLANT))
        // told once a run, not at every reconnect
        h.setup(raw, init(*own, 12 to 5), list, emptyList(), emptyList())
        read(h, intArrayOf(EcuParams.FUEL_LEVEL_V), 0xFF, from = 10_000L)
        assertEquals(1, logs.size)
        assertEquals(setOf(12 to 5), HandBits.junkBits.value)
    }

    @Test fun aRealSensorBehindAHandSetBitIsLetThroughAtItsFirstOtherAnswer() {
        val h = HandBits { }
        val list = base + EcuParams.FUEL_LEVEL_V
        h.setup(raw, init(*own, 12 to 5), list, emptyList(), emptyList())
        read(h, intArrayOf(EcuParams.FUEL_LEVEL_V), 0xFF, n = 3)
        assertTrue(h.hides(EcuParams.FUEL_LEVEL_V))
        read(h, intArrayOf(EcuParams.FUEL_LEVEL_V), 0x80, from = 1000L, n = 1)
        assertFalse(h.hides(EcuParams.FUEL_LEVEL_V))
        assertEquals(HandBits.State.OK, h.state(12 to 5))
        assertEquals(2.56f, EcuParams.decode(intArrayOf(EcuParams.FUEL_LEVEL_V), byteArrayOf(0x80.toByte()), 0, h.skipping(emptySet())).fuelSensorV!!, 0.001f)
    }

    @Test fun zeroCountsAsJunkOnlyWhereItIsOutOfRange() {
        val logs = mutableListOf<String>()
        val h = HandBits { logs += it }
        // timing and coolant by hand this time: raw 0 is −64° (junk) but −40 °C (a cold morning, kept)
        val ownLess = init(8 to 0, 9 to 4)
        h.setup(ownLess, init(8 to 0, 9 to 4, 8 to 6, 9 to 6), base, emptyList(), emptyList())
        read(h, intArrayOf(EcuParams.COOLANT, EcuParams.TIMING), 0, 0)
        assertFalse(h.hides(EcuParams.COOLANT))
        assertTrue(h.hides(EcuParams.TIMING))
        assertTrue(logs.single(), logs.single().startsWith("bit 9.6 set by hand, the ECU answers 0x00 at 11"))
    }

    @Test fun readsCloserThanTheGapCountOnce() {
        val h = HandBits { }
        h.setup(raw, init(*own, 12 to 5), base + EcuParams.FUEL_LEVEL_V, emptyList(), emptyList())
        // a round's base read and the watched read of the same byte, 40 ms apart: 10 sightings, 5 reads
        read(h, intArrayOf(EcuParams.FUEL_LEVEL_V), 0xFF, n = 10, stepMs = 50L)
        assertEquals(HandBits.State.PROBING, h.state(12 to 5))
        read(h, intArrayOf(EcuParams.FUEL_LEVEL_V), 0xFF, from = 1000L, n = 5, stepMs = 200L)
        assertEquals(HandBits.State.JUNK, h.state(12 to 5))
    }

    @Test fun theMafVoltageOfMGHQMW3KIsHiddenFromTheWatchedValues() {
        val h = HandBits { }
        h.setup(raw, init(*own, 10 to 6), base, listOf(mafV), listOf(mafV))
        assertEquals(setOf("P18"), h.hiddenIds())
        // a RomRaider value is not a base address: the base skip is untouched
        assertFalse(h.hides(0x1D))
        read(h, intArrayOf(0x1D), 0xFF)
        assertEquals(HandBits.State.JUNK, h.state(10 to 6))
        assertEquals(setOf("P18"), h.hiddenIds())
        // the same parameter where the ECU itself lists it: nothing looked at
        val h2 = HandBits { }
        h2.setup(init(*own, 10 to 6), init(*own, 10 to 6), base, listOf(mafV), listOf(mafV))
        assertTrue(h2.hiddenIds().isEmpty())
        assertNull(h2.state(10 to 6))
    }

    @Test fun aValueOfSeveralBytesIsJudgedAsAWhole() {
        val h = HandBits { }
        // a signed 16-bit value just under zero: 0xFF in its high byte on every read, the low byte moving
        val two = std("P200", 0x60, 20, 1, "x", len = 2)
        h.setup(raw, init(*own, 20 to 1), base, listOf(two), listOf(two))
        repeat(10) { i -> h.see(intArrayOf(0x60, 0x61), byteArrayOf(-1, (0xF0 + i).toByte()), i * 250L) }
        assertEquals(HandBits.State.OK, h.state(20 to 1))
        assertTrue(h.hiddenIds().isEmpty())
        // both bytes 0xFF on every read: junk
        val h2 = HandBits { }
        h2.setup(raw, init(*own, 20 to 1), base, listOf(two), listOf(two))
        repeat(10) { i -> h2.see(intArrayOf(0x60, 0x61), byteArrayOf(-1, -1), i * 250L) }
        assertEquals(HandBits.State.JUNK, h2.state(20 to 1))
    }

    @Test fun aReadWithoutTheWholeValueDoesNotCount() {
        val h = HandBits { }
        // the MAF (bit 9.4, two bytes) by hand this time
        h.setup(init(8 to 6, 8 to 0, 9 to 6), raw, base, emptyList(), emptyList())
        assertTrue(h.hides(EcuParams.MAF_H) && h.hides(EcuParams.MAF_L))
        read(h, intArrayOf(EcuParams.MAF_H), 0xFF, n = 20)
        assertEquals(HandBits.State.PROBING, h.state(9 to 4))
        read(h, intArrayOf(EcuParams.MAF_H, EcuParams.MAF_L), 0x01, 0x20, from = 10_000L, n = 1)
        assertFalse(h.hides(EcuParams.MAF_H) || h.hides(EcuParams.MAF_L))
    }

    @Test fun anAfCorrectionsZeroIsOutOfItsGauge() {
        assertTrue(HandBits.zeroOutOfRange(std("P5", 0x0B, 8, 3, "(x-128)*100/128", gauge = -20f to 20f)))
        assertFalse(HandBits.zeroOutOfRange(std("P47", 0x3B, 13, 0, "x*100/255", gauge = 0f to 100f)))
        assertFalse(HandBits.zeroOutOfRange(mafV))
    }

    @Test fun byHandIsOnlyABitTheEcuItselfLeavesOff() {
        assertTrue(EcuCaps.byHand(raw, mafV))
        assertFalse(EcuCaps.byHand(init(*own, 10 to 6), mafV))
        assertFalse(EcuCaps.byHand(null, mafV))
        // a capability byte past the init's: nothing ruled out, nothing by hand
        assertFalse(EcuCaps.byHand(EcuInit("A", "B", ByteArray(2)), mafV))
    }

    @Test fun wiring() {
        val svc = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        // every decode of the engine unit's read goes past HandBits
        assertEquals(1, Regex("""EcuParams\.decode\(""").findAll(svc).count())
        assertTrue(svc.contains("handBits.setup(answer, init, addrs, ecuAvail"))
        assertTrue(svc.contains("val skip = handBits.skipping(unsupported)"))
        // both ways a read's values get on the screens leave its junk out (beta28: written by show, and only while linked)
        assertEquals(2, Regex("""show\(was, withoutHandJunk\(was\.with\(""").findAll(svc).count())
        val guard = File("src/main/java/kg/forester/sg/service/EngineGuard.kt").readText()
        // the misfire and MAF-voltage alerts never read a value a hand-set bit let in
        assertNotNull(Regex("""pick\("mf\$\{i \+ 1\}", id\)\?\.takeIf \{ !byHand\(it\) \}""").find(guard))
        assertTrue(guard.contains("""pick("mafV", "P18")?.takeIf { Repo.carTurbo.value && !byHand(it) }"""))
    }
}

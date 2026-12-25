package kg.forester.sg

import kg.forester.sg.ssm.SsmClient
import kg.forester.sg.ssm.SsmTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An engine unit that never answers a request with more than [limit] addresses (a Legacy GT 2004 and 64). */
private class LimitedEcu(private val limit: Int) : SsmTransport {
    override val name = "fake"
    override val isCan = false
    var requests = 0
    override fun exchange(dest: Int, body: ByteArray): ByteArray? {
        requests++
        val n = (body.size - 2) / 3
        if (n > limit) return null
        return byteArrayOf(0xE8.toByte()) + ByteArray(n) { (body[4 + it * 3].toInt() and 0xFF).toByte() }
    }
    override fun close() {}
}

class ReadSplitTest {
    private val addrs = IntArray(64) { it + 1 }

    @Test fun longRequestsSplitAfterTwoSilentOnes() {
        val ecu = LimitedEcu(40)
        val c = SsmClient(ecu)
        assertNull(c.read(addrs)) // one miss can be a lost answer
        val r = c.read(addrs)!!   // the second: half as many per request
        assertArrayEquals(ByteArray(64) { (it + 1).toByte() }, r)
        assertEquals(32, c.ecuReadLimit)
        ecu.requests = 0
        c.read(addrs)!!
        assertEquals(2, ecu.requests)
    }

    @Test fun aUnitThatTakesAllKeepsOneRequest() {
        val ecu = LimitedEcu(64)
        val c = SsmClient(ecu)
        repeat(3) { c.read(addrs)!! }
        assertEquals(0, c.ecuReadLimit)
        assertEquals(3, ecu.requests)
    }

    /** Every two-byte value and [values] of [list] in one part of [cuts]; parts of at most [step], nothing left out. */
    private fun whole(list: IntArray, step: Int, values: List<IntArray>) {
        val ends = SsmClient.cuts(list, step, values)
        assertEquals(list.size, ends.last())
        val starts = listOf(0) + ends.dropLast(1)
        starts.zip(ends).forEach { (a, b) -> assertTrue("$ends by $step", b - a in 1..step) }
        for (v in values) {
            val at = v.map { list.indexOf(it) }.filter { it >= 0 }
            if (at.isNotEmpty()) assertEquals("${v.toList()} cut at $ends by $step", 1, at.map { i -> ends.indexOfFirst { i < it } }.distinct().size)
        }
    }

    private val pairs = listOf(intArrayOf(0x0E, 0x0F), intArrayOf(0x13, 0x14), intArrayOf(0x16, 0x17), intArrayOf(0x18, 0x19), intArrayOf(0x1A, 0x1B))
    /** What Z259PJUQ (2F04207006) was asked by 8, 2026-12-10: the first request ended on MAF_H (0x13), MAF_L opened the next. */
    private val base = intArrayOf(0x08, 0x0E, 0x0F, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x1C, 0x20, 0x22, 0x23, 0x24, 0x09, 0x0A, 0x46, 0x30, 0x29, 0x0D, 0x3C, 0x3A, 0xFA)

    @Test fun aValueIsNeverCutBetweenTwoRequests() {
        val e51 = IntArray(4) { 0xFF64C8 + it }
        val e39 = IntArray(4) { 0xFF739C + it }
        val e82 = IntArray(2) { 0xFF697C + it }
        for (step in 8..32) {
            for (n in 9..base.size) whole(base.copyOf(n), step, pairs)
            whole(base + e51 + e39 + e82, step, pairs + listOf(e51, e39, e82))
            for (n in 9..base.size) whole(base.copyOf(n) + e39 + e51, step, pairs + listOf(e51, e39))
        }
    }

    @Test fun thatListTakesNoMoreRequestsThanBefore() {
        assertEquals(listOf(8, 15, 23), SsmClient.cuts(base, 8, pairs))
        for (n in 9..base.size) for (step in 8..12) assertEquals("$n by $step", (n + step - 1) / step, SsmClient.cuts(base.copyOf(n), step, pairs).size)
    }

    @Test fun oneAddressPerRequestAndOverlapsStillReadAll() {
        assertEquals((1..5).toList(), SsmClient.cuts(IntArray(5) { 0x0E + it }, 1, pairs))
        // values laid over one another for longer than a request: whole can't be had, everything is read all the same
        val chain = (0 until 20).map { intArrayOf(it, it + 1) }
        val ends = SsmClient.cuts(IntArray(21) { it }, 8, chain)
        assertEquals(21, ends.last())
        assertTrue((listOf(0) + ends).zipWithNext().all { (a, b) -> b - a in 1..8 })
    }

    @Test fun theWatchedValuesGoIntoTheReadWhole() {
        val asked = ArrayList<List<Int>>()
        val ecu = object : SsmTransport {
            override val name = "fake"
            override val isCan = false
            override fun exchange(dest: Int, body: ByteArray): ByteArray? {
                val a = List((body.size - 2) / 3) { i -> (0..2).fold(0) { v, k -> (v shl 8) or (body[2 + i * 3 + k].toInt() and 0xFF) } }
                asked.add(a)
                return byteArrayOf(0xE8.toByte()) + ByteArray(a.size) { a[it].toByte() }
            }
            override fun close() {}
        }
        val c = SsmClient(ecu)
        c.presetReadLimit(8, reprobe = false)
        val e51 = IntArray(4) { 0xFF64C8 + it }
        c.wholeValues = { listOf(e51) }
        val list = base.copyOf(22) + e51
        assertArrayEquals(ByteArray(list.size) { list[it].toByte() }, c.read(list))
        for (v in pairs.take(2) + listOf(e51)) assertEquals(1, asked.count { r -> v.any { it in r } })
    }

    @Test fun theTransmissionIsNotSplit() {
        val c = SsmClient(LimitedEcu(4))
        repeat(3) { assertNull(c.read(IntArray(10) { it }, SsmClient.TCU)) }
        assertEquals(0, c.ecuReadLimit)
    }
}

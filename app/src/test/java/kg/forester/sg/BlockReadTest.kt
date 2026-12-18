package kg.forester.sg

import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.KLineTransport
import kg.forester.sg.ssm.LearnedValues
import kg.forester.sg.ssm.RrExpr
import kg.forester.sg.ssm.RrParam
import kg.forester.sg.ssm.SsmClient
import kg.forester.sg.ssm.SsmTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SSM2 block reads (A0): the frame, its answer, the fallback to A8, and the FLKC table read with them. */
class BlockReadTest {
    /** An ECU with RAM [mem] (unset bytes 0) that answers A8 always and A0 when [blocks]; never a write. */
    private class Ram(val mem: Map<Int, Int>, val blocks: Boolean, override val maxReadAddrs: Int = 64, override val isCan: Boolean = false) : SsmTransport {
        override val name = "test"
        var a8 = 0
        var a0 = 0
        val bodies = ArrayList<ByteArray>()
        override fun exchange(dest: Int, body: ByteArray): ByteArray? {
            bodies += body
            fun addr(o: Int) = ((body[o].toInt() and 0xFF) shl 16) or ((body[o + 1].toInt() and 0xFF) shl 8) or (body[o + 2].toInt() and 0xFF)
            return when (body[0]) {
                0xA8.toByte() -> {
                    a8++
                    val n = (body.size - 2) / 3
                    ByteArray(1 + n) { i -> if (i == 0) 0xE8.toByte() else (mem[addr(2 + (i - 1) * 3)] ?: 0).toByte() }
                }
                0xA0.toByte() -> {
                    a0++
                    if (!blocks) return null
                    val at = addr(2)
                    val n = (body[5].toInt() and 0xFF) + 1
                    ByteArray(1 + n) { i -> if (i == 0) 0xE0.toByte() else (mem[at + i - 1] ?: 0).toByte() }
                }
                else -> throw AssertionError("only reads: %02X".format(body[0]))
            }
        }
        override fun close() {}
    }

    @Test fun theFrameOnTheLine() {
        val p = KLineTransport.packet(SsmClient.ECU, SsmClient.blockBody(0xFF2538, 128))
        val want = intArrayOf(0x80, 0x10, 0xF0, 0x06, 0xA0, 0x00, 0xFF, 0x25, 0x38, 0x7F)
        assertArrayEquals(want.map { it.toByte() }.toByteArray(), p.copyOf(10))
        assertEquals(want.sum().toByte(), p[10])
        assertEquals(0x00.toByte(), SsmClient.blockBody(0x1234, 1)[5])
    }

    @Test fun theAnswer() {
        assertArrayEquals(byteArrayOf(1, 2, 3), SsmClient.blockAnswer(byteArrayOf(0xE0.toByte(), 1, 2, 3), 3))
        assertNull("short", SsmClient.blockAnswer(byteArrayOf(0xE0.toByte(), 1, 2), 3))
        assertNull("an A8 answer", SsmClient.blockAnswer(byteArrayOf(0xE8.toByte(), 1, 2, 3), 3))
        assertNull(SsmClient.blockAnswer(null, 3))
    }

    @Test fun twoMissesAndItReadsByAddresses() {
        val ram = Ram(mapOf(0x1000 to 7), blocks = false)
        val c = SsmClient(ram)
        assertTrue(c.blockReads)
        assertNull(c.readBlock(0x1000, 16))
        assertTrue("one miss may be a fluke", c.blockReads)
        assertNull(c.readBlock(0x1000, 16))
        assertFalse(c.blockReads)
        assertNull(c.readBlock(0x1000, 16))
        assertEquals("no third try", 2, ram.a0)
        assertNull("over the frame", SsmClient(Ram(emptyMap(), true)).readBlock(0, SsmClient.BLOCK_MAX + 1))
        assertFalse("an ELM327's one-address frame", SsmClient(Ram(emptyMap(), true, maxReadAddrs = 1)).blockReads)
        assertFalse("CAN", SsmClient(Ram(emptyMap(), true, isCan = true)).blockReads)
        val ok = SsmClient(Ram(mapOf(0x1000 to 7, 0x1003 to 9), blocks = true))
        assertArrayEquals(byteArrayOf(7, 0, 0, 9), ok.readBlock(0x1000, 4))
    }

    private fun param(id: String, addr: Int, len: Int, storage: String, expr: String) = RrParam(
        id = id, kind = RrParam.Kind.EXT, target = 1, name = id, nameEn = id, desc = "", addr = addr, len = len, bit = -1,
        units = "", format = "0.00", storage = storage, expr = RrExpr.parse(expr), deps = emptyList(), conversions = emptyMap(),
    )

    private fun MutableMap<Int, Int>.float(addr: Int, v: Float) {
        val b = java.lang.Float.floatToIntBits(v)
        for (k in 0 until 4) this[addr + k] = (b shr (24 - 8 * k)) and 0xFF
    }

    /** A2UI000A's layout (LearnedValuesTest): IAM, the FLKC table 0x14 on with a check copy after every float. */
    private fun table(): Triple<Map<Int, Int>, Map<String, RrParam>, LearnedValues.Axes> {
        val iam = 0xFF2538
        val mem = HashMap<Int, Int>()
        mem.float(iam, 0.875f)
        listOf(2000f, 2800f, 3600f, 4400f, 5200f, 6000f).forEachIndexed { i, v -> mem.float(821940 + i * 4, v) }
        listOf(1.15f, 1.5f, 1.9f, 4.0f).forEachIndexed { i, v -> mem.float(821924 + i * 4, v) }
        for (cell in 0 until 35) { mem.float(iam + 0x14 + cell * 8, -0.35f * (cell % 3)); mem.float(iam + 0x14 + cell * 8 + 4, 0.35f * (cell % 3)) }
        val axes = LearnedValues.Axes("A2UI000A", 32, null, LearnedValues.Axis(821940, 6, "float", 1.0), LearnedValues.Axis(821924, 4, "float", 1.0))
        return Triple(mem, mapOf("E31" to param("E31", iam, 4, "float", "x")), axes)
    }

    @Test fun theTableInBlocks() {
        val (mem, params, axes) = table()
        val ram = Ram(mem, blocks = true)
        val r = LearnedValues.read(SsmClient(ram), EcuInit("A00000", "4B04505BB7", ByteArray(0)), params, axes)
        val t = r.flkc!!
        assertEquals(7, t.size)
        for (cell in 0 until 35) assertEquals(-0.35 * (cell % 3), t[cell / 5][cell % 5], 1e-6)
        // 35 floats 8 bytes apart: 276 bytes in 3 blocks, the axes (24 and 16 bytes) one each
        assertEquals(5, ram.a0)
        assertEquals("IAM alone by A8", 1, ram.a8)
        assertTrue(ram.bodies.filter { it[0] == 0xA0.toByte() }.all { (it[5].toInt() and 0xFF) + 1 <= SsmClient.BLOCK_MAX })
    }

    @Test fun anEcuWithoutBlocksGetsTheSameTableByAddresses() {
        val (mem, params, axes) = table()
        val rom = "4B04505CC7"
        val ram = Ram(mem, blocks = false)
        val r = LearnedValues.read(SsmClient(ram), EcuInit("A00000", rom, ByteArray(0)), params, axes)
        val t = r.flkc!!
        for (cell in 0 until 35) assertEquals(-0.35 * (cell % 3), t[cell / 5][cell % 5], 1e-6)
        assertEquals("two misses, then A8 only", 2, ram.a0)
        // the next reading on another connection: this ROM goes by A8 from the start
        val again = Ram(mem, blocks = false)
        LearnedValues.read(SsmClient(again), EcuInit("A00000", rom, ByteArray(0)), params, axes)
        assertEquals(0, again.a0)
    }
}

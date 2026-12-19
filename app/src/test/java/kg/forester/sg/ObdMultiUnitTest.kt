package kg.forester.sg

import kg.forester.sg.ssm.ElmObd
import kg.forester.sg.ssm.Obd2
import kg.forester.sg.ssm.ObdLink
import kg.forester.sg.ssm.ObdPids
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** OBD-II with the engine and the gearbox both answering, and a unit silent for a while. */
class ObdMultiUnitTest {
    private fun b(vararg x: Int) = ByteArray(x.size) { x[it].toByte() }

    @Test fun aGearboxFrameBeforeTheLongAnswerIsAFrameOfItsOwn() {
        // the gearbox's 41 0D 32 first, then the engine's 8-byte answer to 01 0C 0D 05 in two segments
        val f = ElmObd.frames("410D32\r008\r0:410C0FA00D32\r1:055A0000000000")!!
        assertEquals(2, f.size)
        assertArrayEquals(b(0x41, 0x0D, 0x32), f[0])
        assertArrayEquals(b(0x41, 0x0C, 0x0F, 0xA0, 0x0D, 0x32, 0x05, 0x5A), f[1])
        // the old way read «410D32» as the length and lost the whole answer
    }

    @Test fun twoLongAnswersStayApart() {
        val f = ElmObd.frames("008\r0:410C0FA00D32\r1:055A0000000000\r007\r0:410C0FA00D30\r1:05000000000000")!!
        assertEquals(2, f.size)
        assertArrayEquals(b(0x41, 0x0C, 0x0F, 0xA0, 0x0D, 0x32, 0x05, 0x5A), f[0])
        assertArrayEquals(b(0x41, 0x0C, 0x0F, 0xA0, 0x0D, 0x30, 0x05), f[1])
        // single frames as before
        assertEquals(2, ElmObd.frames("410C0FA0\r410C0F9C")!!.size)
        // a long answer cut short gives nothing of it, the rest stays
        assertEquals(1, ElmObd.frames("410D32\r014\r0:490201314734")!!.size)
        assertNull(ElmObd.frames("SEARCHING..."))
    }

    /** Engine and gearbox on one bus: [order] who answers first; [multi] whether the engine takes six PIDs a request. */
    private class Bus(val gearboxFirst: Boolean = true, val multi: Boolean = true) : ObdLink {
        override val name = "test"
        override val isCan = true
        var silent = false
        val sizes = ArrayList<Int>()
        override fun request(req: ByteArray): List<ByteArray>? {
            if (silent) return null
            val pids = req.drop(1).map { it.toInt() and 0xFF }
            if (req[0].toInt() == 0x01 && pids == listOf(0x00)) {
                // the gearbox has 01 and 0D only; the engine 01, 03-07, 0B-0F, 11, 13-15, 1C, 20
                val tcu = byteArrayOf(0x41, 0x00, 0x80.toByte(), 0x08, 0x00, 0x00)
                val ecu = byteArrayOf(0x41, 0x00, 0xBE.toByte(), 0x3E, 0xB8.toByte(), 0x11)
                return if (gearboxFirst) listOf(tcu, ecu) else listOf(ecu, tcu)
            }
            if (req[0].toInt() == 0x01 && pids == listOf(0x20)) return listOf(byteArrayOf(0x41, 0x20, 0x00, 0x00, 0x00, 0x00))
            if (req[0].toInt() == 0x01 && pids == listOf(0x01)) {
                // the gearbox: no light, one code of its own; the engine: the light, two codes, its monitors
                val tcu = byteArrayOf(0x41, 0x01, 0x01, 0x00, 0x00, 0x00)
                val ecu = byteArrayOf(0x41, 0x01, 0x82.toByte(), 0x07, 0x65, 0x00)
                return if (gearboxFirst) listOf(tcu, ecu) else listOf(ecu, tcu)
            }
            if (req[0].toInt() != 0x01) return null
            sizes += pids.size
            if (!multi && pids.size > 1) return null
            val out = ArrayList<Byte>(); out += 0x41
            for (p in pids) when (p) {
                0x0C -> { out += 0x0C; out += 0x0F; out += 0xA0.toByte() }
                0x0D -> { out += 0x0D; out += 0x32 }
                else -> ObdPids.LEN[p]?.let { n -> out += p.toByte(); repeat(n) { out += 0x40 } }
            }
            return listOf(out.toByteArray())
        }
        override fun close() {}
    }

    @Test fun theEnginesPidsWhoeverAnswersFirst() {
        for (first in listOf(true, false)) {
            val o = Obd2(Bus(gearboxFirst = first))
            assertTrue(o.init())
            assertTrue("rpm, gearbox first = $first", 0x0C in o.supported)
            assertTrue(0x0D in o.supported)
            assertTrue(0x20 in o.supported)
        }
    }

    @Test fun theLightIfAnyUnitHasItOn() {
        val r = Obd2(Bus(gearboxFirst = true)).readiness()!!
        assertTrue(r.mil)
        assertEquals(3, r.dtcCount)
        // the engine's monitors, not the gearbox's empty list
        assertTrue(r.monitors.isNotEmpty())
        assertNull(ObdPids.merge(emptyList()))
    }

    @Test fun aSilentPollKeepsSixPidsARequest() {
        val bus = Bus()
        val o = Obd2(bus)
        o.init()
        bus.silent = true
        assertNull(o.poll(1_000L))
        bus.silent = false
        bus.sizes.clear()
        val e = o.poll(2_000L)
        assertNotNull(e)
        assertEquals(1000, e!!.rpm)
        // still several PIDs a request after the cranking's silence (it fell back to one each for good)
        assertTrue(bus.sizes.any { it > 1 })
    }

    @Test fun aUnitThatTakesOnePidAtATimeIsAskedSo() {
        val bus = Bus(multi = false)
        val o = Obd2(bus)
        o.init()
        assertEquals(1000, o.poll(1_000L)!!.rpm)
        bus.sizes.clear()
        assertEquals(1000, o.poll(2_000L)!!.rpm)
        assertFalse(bus.sizes.any { it > 1 })
    }

    @Test fun pid87ForTheManifoldWhereThereIsOne() {
        assertEquals(250f, Obd2.map87(b(0x01, 0x1F, 0x40))!!, 1e-3f) // 8000 / 32
        assertNull(Obd2.map87(b(0x02, 0x1F, 0x40))) // sensor A not there
        assertNull(Obd2.map87(b(0x01, 0x1F)))
        assertEquals(listOf(0x0C, 0x87), Obd2.fastPids(setOf(0x0C, 0x0B, 0x87)))
        assertEquals(listOf(0x0C, 0x0B), Obd2.fastPids(setOf(0x0C, 0x0B)))
    }
}

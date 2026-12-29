package kg.forester.sg

import kg.forester.sg.service.NoAnswerText
import kg.forester.sg.ssm.EngineAddr
import kg.forester.sg.ssm.KLineTransport
import kg.forester.sg.ssm.Obd2
import kg.forester.sg.ssm.ObdLink
import kg.forester.sg.ssm.SsmClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A Hitachi unit on a bench (a log of 2026-12-30): silent to 80 10 F0 01 BF 40 at every level of the cable's lines, it
 * answered the KWP2000 init from address 01 and listed PID 01 alone. The app said «ЭБУ молчит».
 */
class EngineAddrTest {
    /** A cable with the echo, and on its line one unit that hears its own address only. */
    private class Line(private val at: Int) : KLineTransport() {
        override val name = "fake KKL"
        override val quickAnswers get() = true
        val asked = ArrayList<Int>()

        override fun writeRaw(packet: ByteArray) {
            onBytes(packet)
            asked += packet[1].toInt() and 0xFF
            if ((packet[1].toInt() and 0xFF) != at) return
            val body = packet.copyOfRange(4, packet.size - 1)
            when {
                body[0] == 0xBF.toByte() -> onBytes(answer(byteArrayOf(0xFF.toByte()) + ByteArray(8) { (it + 1).toByte() } + ByteArray(8) { 0x20 }))
                body[0] == 0xA8.toByte() && body.size >= 5 -> onBytes(answer(byteArrayOf(0xE8.toByte()) + ByteArray((body.size - 2) / 3) { k -> body[4 + k * 3] }))
            }
        }

        private fun answer(body: ByteArray): ByteArray {
            val f = byteArrayOf(0x80.toByte(), 0xF0.toByte(), at.toByte(), body.size.toByte()) + body + 0
            f[f.size - 1] = checksum(f, f.size - 1)
            return f
        }

        override fun close() {}
    }

    @Test fun aUnitAtAnotherAddressIsFoundAndReadThere() {
        val line = Line(0x01)
        val c = SsmClient(line)
        assertNull("10 stays silent", c.init())
        assertTrue(line.heardEcho)
        val init = c.initAt(EngineAddr.others(line.engine, known = false, echo = line.heardEcho, round = 0))
        assertEquals("0405060708", init!!.romId)
        assertEquals(0x01, line.engine)
        // the callers still say ECU
        line.asked.clear()
        assertArrayEquals(byteArrayOf(0x0E, 0x0F), c.read(intArrayOf(0x0E, 0x0F)))
        assertNotNull(c.init())
        assertEquals(setOf(0x01), line.asked.toSet())
    }

    @Test fun itsStreamComesAndStopsAtThatAddress() {
        val line = Line(0x02).apply { engine = 0x02 }
        val got = ArrayList<ByteArray>()
        assertTrue(line.startStream(SsmClient.ECU, byteArrayOf(0xA8.toByte(), 0x01, 0, 0, 0x0E)) { got += it })
        assertEquals(1, got.size)
        assertTrue(line.stopStream())
        assertEquals(setOf(0x02), line.asked.toSet())
    }

    @Test fun nobodyElsewhereLeavesItAsItWas() {
        val line = Line(0x18)
        assertNull(SsmClient(line).initAt(listOf(0x01, 0x02)))
        assertEquals(listOf(0x01, 0x02), line.asked)
        assertEquals(SsmClient.ECU, line.engine)
        // the transmission keeps its own address wherever the engine's is
        line.engine = 0x01; line.asked.clear()
        assertNotNull(line.exchange(SsmClient.TCU, byteArrayOf(0xBF.toByte())))
        assertEquals(listOf(0x18), line.asked)
    }

    @Test fun whenTheOthersAreAsked() {
        assertEquals(listOf(0x01, 0x02), EngineAddr.others(0x10, known = false, echo = true, round = 0))
        assertEquals(listOf(0x01, 0x02), EngineAddr.others(0x10, known = false, echo = true, round = 3))
        assertTrue(EngineAddr.others(0x10, known = false, echo = true, round = 1).isEmpty())
        assertTrue("nothing on the line", EngineAddr.others(0x10, known = false, echo = false, round = 0).isEmpty())
        assertTrue("a car that answers at 10: its silence is the ignition", EngineAddr.others(0x10, known = true, echo = true, round = 0).isEmpty())
        // but the phone may be on another car by now: they are asked a round later, and now and then after it
        assertEquals(listOf(1, 5, 9), (0..11).filter { EngineAddr.others(0x10, known = true, echo = true, round = it) == listOf(0x01, 0x02) })
        assertTrue("no Subaru at all", (0..11).all { EngineAddr.others(0x10, known = true, echo = true, round = it, otherMake = true).isEmpty() })
        // the cable went from that unit to a usual car
        assertEquals(listOf(0x10, 0x02), EngineAddr.others(0x01, known = true, echo = true, round = 0))
    }

    @Test fun anAnswerWithNothingInItIsNoSilence() {
        val link = object : ObdLink {
            override val name = "fake"
            override val isCan = false
            override fun request(req: ByteArray): List<ByteArray>? =
                if (req.contentEquals(byteArrayOf(1, 0))) listOf(byteArrayOf(0x41, 0, 0x80.toByte(), 0, 0, 0)) else null
            override fun close() {}
        }
        val obd = Obd2(link)
        assertTrue(obd.init())
        assertEquals(setOf(1), obd.supported)
        assertEquals(0, obd.polledCount)
        val t = NoAnswerText.of("KKL", echo = true, obdFailed = false, obdBare = true)
        assertTrue(t, t.startsWith("Блок отвечает по стандартному OBD-II") && "SSM" in t)
        assertTrue("the cable off the line again is the cable's matter", NoAnswerText.of("KKL", false, false, true).startsWith("Кабель"))
    }
}

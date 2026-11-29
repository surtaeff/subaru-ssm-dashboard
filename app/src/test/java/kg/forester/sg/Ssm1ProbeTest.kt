package kg.forester.sg

import com.hoho.android.usbserial.driver.UsbSerialPort
import kg.forester.sg.ssm.KklTransport
import kg.forester.sg.ssm.SsmP1Client
import kg.forester.sg.ssm.SsmP1Probe
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.Collections

/**
 * The SSM1 probe on a cable whose port already has a reader (the SSM2 transport's): Kit22Rus's FT232R on 1.0-beta14
 * failed every probe with «Waiting for USB request failed», a second reader next to the first. Here a fake port and
 * a fake pre-1999 unit on the other end of it.
 */
class Ssm1ProbeTest {

    private fun b(vararg x: Int) = ByteArray(x.size) { x[it].toByte() }

    /** What the port was told: parameters and line levels, and every write. */
    private class FakePort(private val onWrite: (ByteArray) -> Unit = {}) {
        val params = Collections.synchronizedList(mutableListOf<List<Int>>())
        val writes = Collections.synchronizedList(mutableListOf<ByteArray>())
        val lines = Collections.synchronizedList(mutableListOf<String>())
        val port: UsbSerialPort = Proxy.newProxyInstance(
            UsbSerialPort::class.java.classLoader, arrayOf(UsbSerialPort::class.java),
        ) { _, m, args ->
            when (m.name) {
                "setParameters" -> { params += (args!!.map { it as Int }); null }
                "write" -> { val d = (args!![0] as ByteArray).copyOf(); writes += d; onWrite(d); null }
                "setDTR" -> { lines += "DTR ${args!![0]}"; null }
                "setRTS" -> { lines += "RTS ${args!![0]}"; null }
                else -> when (m.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    else -> null
                }
            }
        } as UsbSerialPort
    }

    /**
     * A 1997-98 JECS unit (A30117, Forester SF5) on pins 12/13: no echo, takes commands only at 1953 baud with even
     * parity (8N1 bytes come out garbled on its side), streams `hi lo data` after `78 hi lo 00`, sends its id once then
     * data after `00 46 48 49`, stops on `12 00 00 00`.
     */
    private class FakeEcu(val memory: Map<Int, Int> = mapOf(0x0000 to 0x3C, 0x0009 to 0x20), val answersId: Boolean = true) {
        @Volatile var sink: ((ByteArray) -> Unit)? = null
        @Volatile var evenParity = false
        @Volatile private var stream: ByteArray? = null
        @Volatile private var once: ByteArray? = null
        @Volatile private var running = true
        val fake = FakePort { cmd -> command(cmd) }

        private val pump = Thread {
            while (running) {
                Thread.sleep(6)
                val s = sink ?: continue
                once?.let { once = null; s(it) }
                stream?.let { s(it) }
            }
        }.apply { isDaemon = true; start() }

        private fun command(c: ByteArray) {
            val p = fake.params.lastOrNull() ?: return
            if (p[0] != SsmP1Client.BAUD || p[3] != UsbSerialPort.PARITY_EVEN) return // garbled on its side
            if (c.size != 4) return
            val op = c[0].toInt() and 0xFF
            val addr = ((c[1].toInt() and 0xFF) shl 8) or (c[2].toInt() and 0xFF)
            when (op) {
                0x78 -> stream = b3(c[1].toInt(), c[2].toInt(), memory[addr] ?: 0)
                0x12 -> stream = null
                0x00 -> if (answersId) { once = byteArrayOf(0xA3.toByte(), 0x01, 0x17); stream = b3(0x00, 0x00, 0x3C) }
            }
        }

        private fun b3(a: Int, b: Int, c: Int) = byteArrayOf(a.toByte(), b.toByte(), c.toByte())

        /** The lent reader of the SSM2 transport, as the probe gets it. */
        inner class LentFeed : SsmP1Client.Feed {
            val lends: MutableList<Boolean> = Collections.synchronizedList(mutableListOf<Boolean>())
            override fun lend(sink: ((ByteArray) -> Unit)?) { lends += sink != null; this@FakeEcu.sink = sink }
            override val readError: Exception? = null
        }
        val feed = LentFeed()

        fun stop() { running = false }
    }

    private val ecus = mutableListOf<FakeEcu>()
    private fun ecu(e: FakeEcu) = e.also { ecus += it }
    @After fun stopEcus() = ecus.forEach { it.stop() }

    @Test fun theProbeTalks1953Baud8E1OnTheLentReaderAndGetsTheRomId() {
        val e = ecu(FakeEcu())
        val log = mutableListOf<String>()
        val client = SsmP1Client(e.fake.port, e.feed).apply { trace = { log += it } }
        assertEquals("A30117", SsmP1Probe.run(client))
        // FreeSSM's SerialPassThroughDiagInterface: 1953, 8, 'E', 1 (1.0-beta14 sent 8N1)
        assertEquals(listOf(1953, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_EVEN), e.fake.params.first())
        // the SSM2 transport's reader lent and given back: no reader of its own next to it
        assertEquals(listOf(true, false), e.feed.lends)
        // the Select Monitor's query after a read, and the stop at the end
        assertTrue(e.fake.writes.any { it.contentEquals(b(0x78, 0x00, 0x00, 0x00)) })
        assertTrue(e.fake.writes.any { it.contentEquals(b(0x00, 0x46, 0x48, 0x49)) })
        assertArrayEquals(b(0x12, 0x00, 0x00, 0x00), e.fake.writes.last())
        // what the next log shows: the quiet line, the stream of address 0000, the answer to the query
        assertTrue(log.joinToString("\n"), log.any { it.startsWith("SSM1 line before any request") })
        assertTrue(log.joinToString("\n"), log.any { it.startsWith("SSM1 78 00 00 00 →") && it.endsWith("the unit streams address 0000") })
        assertTrue(log.joinToString("\n"), log.any { it.startsWith("SSM1 00 46 48 49 →") && it.endsWith("id A30117") })
    }

    @Test fun aUnitThatStreamsButSendsNoIdIsLoggedAsSuch() {
        val e = ecu(FakeEcu(answersId = false))
        val log = mutableListOf<String>()
        val client = SsmP1Client(e.fake.port, e.feed).apply { trace = { log += it } }
        assertEquals("", SsmP1Probe.run(client))
        // its stream of address 0000 (00 00 3C …) is no id, but the log says an SSM1 unit is there
        assertTrue(log.joinToString("\n"), log.any { it.endsWith("the unit streams address 0000") })
        assertEquals(listOf(true, false), e.feed.lends)
    }

    @Test fun readingAByteSwitchesTheStream() {
        val e = ecu(FakeEcu())
        val client = SsmP1Client(e.fake.port, e.feed)
        client.open()
        try {
            assertEquals(0x20, client.readByte(0x0009))
            assertEquals(0x3C, client.readByte(0x0000))
        } finally { client.close() }
    }

    @Test fun aBrokenReaderFailsTheProbeQuietly() {
        val fake = FakePort()
        val feed = object : SsmP1Client.Feed {
            override fun lend(sink: ((ByteArray) -> Unit)?) {}
            override val readError: Exception = IOException("Waiting for USB request failed")
        }
        val t0 = System.currentTimeMillis()
        assertEquals("", SsmP1Probe.run(SsmP1Client(fake.port, feed).apply { trace = {} }))
        assertTrue(System.currentTimeMillis() - t0 < 1000)
        assertTrue(fake.writes.isEmpty())
    }

    @Test fun theSsm2TransportLendsItsReaderAndTakesTheLineBack() {
        val fake = FakePort()
        val kkl = KklTransport(fake.port)
        val got = mutableListOf<ByteArray>()
        kkl.lend { got += it }
        kkl.received(b(0x00, 0x00, 0x3C))
        assertEquals(1, got.size)
        kkl.lend(null)
        // back to the K-line: its own speed and line levels, and the bytes its own again
        assertEquals(listOf(4800, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE), fake.params.last())
        assertEquals(listOf("DTR true", "RTS true"), fake.lines.takeLast(2))
        kkl.received(b(0x00))
        assertEquals(1, got.size)
        // the probes take the cable's DTR/RTS combinations in turn
        assertEquals(true to true, kkl.lines(0))
        assertEquals(false to false, kkl.lines(1))
        assertEquals(true to true, kkl.lines(4))
    }

    @Test fun afterThreeProbesWithoutEchoOnlyEveryFifthRound() {
        val p = SsmP1Probe.Policy
        // an ordinary car with the ignition off gives no echo either: three probes a round each, then every fifth round
        assertTrue(p.due(3, roundEcho = false, ecuSpoke = false, listenOnly = false, probes = 2))
        assertFalse(p.due(4, roundEcho = false, ecuSpoke = false, listenOnly = false, probes = 3))
        assertTrue(p.due(5, roundEcho = false, ecuSpoke = false, listenOnly = false, probes = 3))
        assertFalse(p.due(6, roundEcho = false, ecuSpoke = false, listenOnly = false, probes = 4))
        assertTrue(p.due(10, roundEcho = false, ecuSpoke = false, listenOnly = false, probes = 4))
        // a live K-line keeps its own rule
        assertTrue(p.due(10, roundEcho = true, ecuSpoke = false, listenOnly = false, probes = 9))
        assertFalse(p.due(11, roundEcho = true, ecuSpoke = false, listenOnly = false, probes = 9))
    }

    @Test fun probesComeEverySilentRoundOnALineWithoutEcho() {
        val p = SsmP1Probe.Policy
        // Kit22Rus's log: echo false round after round, one probe in 40 s and only once a session
        assertTrue(p.due(1, roundEcho = false, ecuSpoke = false, listenOnly = false, probes = 0))
        assertTrue(p.due(2, roundEcho = false, ecuSpoke = false, listenOnly = false, probes = 0))
        assertTrue(p.due(7, roundEcho = false, ecuSpoke = false, listenOnly = false, probes = 0))
        // a live K-line: now and then only
        assertFalse(p.due(1, roundEcho = true, ecuSpoke = false, listenOnly = false, probes = 0))
        assertTrue(p.due(2, roundEcho = true, ecuSpoke = false, listenOnly = false, probes = 0))
        assertFalse(p.due(3, roundEcho = true, ecuSpoke = false, listenOnly = false, probes = 0))
        assertTrue(p.due(5, roundEcho = true, ecuSpoke = false, listenOnly = false, probes = 0))
        // an SSM2 unit has answered on this cable, the line is another device's, or no full round yet
        assertFalse(p.due(3, roundEcho = false, ecuSpoke = true, listenOnly = false, probes = 0))
        assertFalse(p.due(3, roundEcho = false, ecuSpoke = false, listenOnly = true, probes = 0))
        assertFalse(p.due(0, roundEcho = false, ecuSpoke = false, listenOnly = false, probes = 0))
    }

    @Test fun theWireHelpers() {
        // the stream of the address read last is no 7x id, however it repeats
        assertNull(SsmP1Client.extractId(b(0x75, 0x00, 0x00, 0x75, 0x00, 0x00, 0x75), streamed = 0x0000))
        assertArrayEquals(b(0x72, 0x34, 0x25), SsmP1Client.extractId(b(0x72, 0x34, 0x25, 0x72, 0x34, 0x25), streamed = 0x0000)!!.first)
        // a stream, and zeros that only look like one (a line held low)
        assertTrue(SsmP1Client.streams(b(0x00, 0x3C, 0x00, 0x00, 0x3C, 0x00, 0x00, 0x3C, 0x00, 0x00), 0x0000))
        assertFalse(SsmP1Client.streams(ByteArray(12), 0x0000))
        assertFalse(SsmP1Client.streams(b(0x00, 0x00, 0x3C, 0x00, 0x00), 0x0000))
        assertEquals("nothing", SsmP1Client.heard(ByteArray(0)))
        assertTrue(SsmP1Client.heard(ByteArray(3)).endsWith("(zeros only: a line held low or floating?)"))
        assertEquals("2 bytes: A3 01", SsmP1Client.heard(b(0xA3, 0x01)))
        // 4 bytes of 11 bits at 1953 baud
        assertEquals(23L, SsmP1Client.txMs(4))
        assertEquals(0x3C, SsmP1Client.value(b(0x55, 0x00, 0x00, 0x3C, 0x00, 0x00, 0x3C), 0x0000))
    }
}

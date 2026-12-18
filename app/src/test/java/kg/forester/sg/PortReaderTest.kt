package kg.forester.sg

import com.hoho.android.usbserial.driver.UsbSerialPort
import kg.forester.sg.ssm.KklTransport
import kg.forester.sg.ssm.PortReader
import kg.forester.sg.ssm.SsmP1Client
import kg.forester.sg.ssm.UsbKLinePort
import kg.forester.sg.ssm.UsbStreams
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy

/**
 * One reader per open port (see [PortReader]): CH340 units crashed natively when the reader of the session before
 * was still parked in requestWait next to a new one on the same port.
 */
class PortReaderTest {

    /** A reading thread that is none: the test hands it the bytes and the failure. */
    private class FakePump : PortReader.Pump {
        var onData: ((ByteArray) -> Unit)? = null
        var onError: ((Exception) -> Unit)? = null
        var stopped = false
        var running = true
        override fun start(onData: (ByteArray) -> Unit, onError: (Exception) -> Unit) { this.onData = onData; this.onError = onError }
        override fun stop() { stopped = true }
        override fun join(ms: Long): Boolean = !running
    }

    private val pumps = mutableListOf<FakePump>()
    private val ports = mutableListOf<UsbSerialPort>()
    private lateinit var saved: (UsbSerialPort) -> PortReader.Pump

    private fun port(): UsbSerialPort = (Proxy.newProxyInstance(
        UsbSerialPort::class.java.classLoader, arrayOf(UsbSerialPort::class.java),
    ) { _, m, _ ->
        when (m.returnType) {
            java.lang.Boolean.TYPE -> false
            Integer.TYPE -> 0
            else -> null
        }
    } as UsbSerialPort).also { ports += it }

    @Before fun fakePumps() {
        saved = PortReader.pumps
        PortReader.pumps = { FakePump().also { pumps += it } }
    }

    @After fun realPumps() {
        pumps.forEach { it.running = false }
        ports.forEach { PortReader.release(it) }
        PortReader.pumps = saved
    }

    @Test fun usersInTurnShareOneReader() {
        val p = port()
        val first = mutableListOf<Int>()
        val second = mutableListOf<Int>()
        val r = PortReader.of(p)
        val a = r.attach({ first += it.size }) {}
        pumps.single().onData!!(ByteArray(3))
        // the next session's transport on the same port: the same reader, the bytes its own now
        val r2 = PortReader.of(p)
        assertSame(r, r2)
        r2.attach({ second += it.size }) {}
        pumps.single().onData!!(ByteArray(5))
        assertEquals(listOf(3), first)
        assertEquals(listOf(5), second)
        // the first user's late detach does not take the second one off
        a.detach()
        pumps.single().onData!!(ByteArray(7))
        assertEquals(listOf(5, 7), second)
        assertEquals(1, pumps.size)
    }

    @Test fun bytesWithNobodyAttachedAreDropped() {
        val p = port()
        val r = PortReader.of(p)
        val got = mutableListOf<Int>()
        r.attach({ got += it.size }) {}.detach()
        pumps.single().onData!!(ByteArray(14))
        assertEquals(14L, r.dropped)
        assertTrue(got.isEmpty())
    }

    @Test fun aFailureReachesTheUserAndANewReaderReplacesTheBrokenOne() {
        val p = port()
        val r = PortReader.of(p)
        val errors = mutableListOf<Exception>()
        r.attach({}) { errors += it }
        pumps.single().onError!!(IOException("USB get_status request failed"))
        assertEquals(1, errors.size)
        assertFalse(r.alive)
        // a user attaching to the broken reader hears of it at once
        val late = mutableListOf<Exception>()
        r.attach({}) { late += it }
        assertEquals(1, late.size)
        // its thread has left the request (the error woke it): a new one may start
        val r2 = PortReader.of(p)
        assertNotSame(r, r2)
        assertEquals(2, pumps.size)
    }

    @Test fun releaseStopsAndWaitsForTheThread() {
        val p = port()
        PortReader.of(p)
        val pump = pumps.single()
        // still parked (a CH340 with nothing to send and the request not cancelled): reported
        assertFalse(PortReader.release(p, 10))
        assertTrue(pump.stopped)
        // released is released: the next pass's port gets its own
        PortReader.of(p)
        assertEquals(2, pumps.size)
        pumps.last().running = false
        assertTrue(PortReader.release(p, 10))
        assertTrue(PortReader.release(port(), 10))
    }

    @Test fun theKLineTheObdTryTheSsm1ProbeAndTheElmTakeTheSameReader() {
        val p = port()
        val kkl = KklTransport(p).also { it.open() }
        kkl.close()
        val obd = UsbKLinePort(p).also { it.open() }
        pumps.single().onData!!(byteArrayOf(0x55))
        assertEquals(0x55, obd.read(10))
        obd.close()
        val ssm1 = SsmP1Client(p).also { it.open() }
        ssm1.close()
        UsbStreams(p).close()
        KklTransport(p).also { it.open() }.close()
        assertEquals(1, pumps.size)
    }
}

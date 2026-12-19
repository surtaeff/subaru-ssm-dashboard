package kg.forester.sg

import com.hoho.android.usbserial.driver.UsbSerialPort
import kg.forester.sg.ssm.KklTransport
import kg.forester.sg.ssm.PortReader
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * BK7Y68V2 (1.0-beta19, the unit's home app), three times on 2026-12-04: the process starts, opens the CH340, the unit
 * re-enumerates USB and the device is gone within a second (USB_DEVICE_DETACHED), «usb: closing», and the process dies.
 * The crash of DMHB8RKL/NTKFT86J: a reader still parked in UsbDeviceConnection.requestWait when the connection under it
 * is closed, or a second reader next to it. This runs that sequence with a reader on a thread of its own, parked the
 * way usb-serial's is, and checks the order the session's finally keeps: the port closed, the reader gone, and only
 * then the connection.
 */
class PortDetachTest {
    /** A device that can vanish; its port's close() cancels the parked request, like usb-serial's. */
    private class Device {
        val gone = CountDownLatch(1)
        val closed = CountDownLatch(1)
        fun detach() = gone.countDown()
    }

    /** usb-serial's reader as it behaves: parked in requestWait until a byte, the device going (an error) or the close. */
    private inner class ParkedPump(private val dev: Device) : PortReader.Pump {
        @Volatile var parked = false
        @Volatile private var stop = false
        private var thread: Thread? = null

        override fun start(onData: (ByteArray) -> Unit, onError: (Exception) -> Unit) {
            thread = Thread {
                val port = portOf[dev]!!
                val n = parkedOn.computeIfAbsent(port) { AtomicInteger() }.incrementAndGet()
                maxParked.accumulateAndGet(n) { a, b -> maxOf(a, b) }
                parked = true
                try {
                    while (!stop) {
                        if (dev.closed.await(5, TimeUnit.MILLISECONDS)) break // the close cancelled the request: leaves
                        if (dev.gone.count == 0L) { onError(IOException("USB get_status request failed")); break }
                    }
                } finally {
                    parked = false
                    parkedOn[port]!!.decrementAndGet()
                }
            }.apply { isDaemon = true; start() }
        }

        override fun stop() { stop = true }

        override fun join(ms: Long): Boolean {
            val t = thread ?: return true
            t.join(ms)
            return !t.isAlive
        }
    }

    private val portOf = ConcurrentHashMap<Device, UsbSerialPort>()
    private val pumpOf = ConcurrentHashMap<UsbSerialPort, ParkedPump>()
    private val parkedOn = ConcurrentHashMap<UsbSerialPort, AtomicInteger>()
    private val maxParked = AtomicInteger()
    private lateinit var saved: (UsbSerialPort) -> PortReader.Pump
    private val devOf = ConcurrentHashMap<UsbSerialPort, Device>()

    private fun port(dev: Device): UsbSerialPort = (Proxy.newProxyInstance(
        UsbSerialPort::class.java.classLoader, arrayOf(UsbSerialPort::class.java),
    ) { _, m, _ ->
        if (m.name == "close") dev.closed.countDown()
        when (m.returnType) {
            java.lang.Boolean.TYPE -> false
            Integer.TYPE -> 0
            else -> null
        }
    } as UsbSerialPort).also { portOf[dev] = it; devOf[it] = dev }

    @Before fun parkedPumps() {
        saved = PortReader.pumps
        PortReader.pumps = { p -> ParkedPump(devOf[p]!!).also { pumpOf[p] = it } }
    }

    @After fun realPumps() {
        portOf.values.forEach { PortReader.release(it, 100) }
        PortReader.pumps = saved
    }

    /** The session's finally (EcuService): the transport lets go, the port closes, the reader is waited for, the connection closes. */
    private fun finallyOfTheSession(kkl: KklTransport, p: UsbSerialPort): Boolean {
        kkl.close()
        p.close()
        val left = PortReader.release(p)
        // conn.close() comes here: no reader may be in requestWait on it any more
        assertFalse("a reader parked on a closed connection: the JNI abort", pumpOf[p]!!.parked)
        return left
    }

    @Test fun theDeviceGoesRightAfterTheOpen() {
        val dev = Device()
        val p = port(dev)
        val errors = mutableListOf<Exception>()
        val kkl = KklTransport(p).also { it.open() }
        PortReader.of(p).attach({}) { synchronized(errors) { errors += it } }
        // re-enumerated 300 ms after the open
        Thread.sleep(300)
        dev.detach()
        val until = System.currentTimeMillis() + 1000
        while (synchronized(errors) { errors.isEmpty() } && System.currentTimeMillis() < until) Thread.sleep(5)
        assertEquals("the session hears of it", 1, synchronized(errors) { errors.size })
        assertTrue("the reader left within the 500 ms the close waits", finallyOfTheSession(kkl, p))
        assertEquals(0, PortReader.count)
    }

    @Test fun closedBeforeTheReaderWokeOnAQuietCh340() {
        // a CH340 sends nothing on an idle line: the reader is still parked when the session closes the port
        val dev = Device()
        val p = port(dev)
        val kkl = KklTransport(p).also { it.open() }
        Thread.sleep(50)
        assertTrue(pumpOf[p]!!.parked)
        assertTrue(finallyOfTheSession(kkl, p))
        assertEquals(0, PortReader.count)
    }

    @Test fun theDetachAndTheCloseAtOnce() {
        val dev = Device()
        val p = port(dev)
        val kkl = KklTransport(p).also { it.open() }
        dev.detach()
        assertTrue(finallyOfTheSession(kkl, p))
    }

    @Test fun aUnitThatRestartsItsUsbTwentyTimesNeverHasTwoReadersOnAPort() {
        repeat(20) { i ->
            val dev = Device()
            val p = port(dev)
            val kkl = KklTransport(p).also { it.open() }
            // the next session's transports on the same port before the close: still the one reader
            KklTransport(p).also { it.open() }.close()
            if (i % 2 == 0) { Thread.sleep(2); dev.detach() }
            assertTrue("pass $i", finallyOfTheSession(kkl, p))
        }
        assertEquals("one reader per port at any time", 1, maxParked.get())
        assertEquals(0, PortReader.count)
    }
}

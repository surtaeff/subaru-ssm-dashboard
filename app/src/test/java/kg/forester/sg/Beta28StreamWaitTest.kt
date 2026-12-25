package kg.forester.sg

import kg.forester.sg.service.UsbArrival
import kg.forester.sg.ssm.KLineTransport
import kg.forester.sg.ssm.SsmClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The time between two requests that was only waiting: the look every 15 ms, the stop's quiet, the search's pause. */
class Beta28StreamWaitTest {
    /**
     * Answers each read [answerMs] after it was sent, from the reader's thread as a cable does, and streams a frame every
     * 20 ms until the next request; nothing while [silent].
     */
    private class Late(private val answerMs: Long, private val quietMs: Long = KLineTransport.STREAM_QUIET_MS) : KLineTransport() {
        override val name = "late"
        override val quickAnswers = true
        override val streamQuietMs get() = quietMs
        @Volatile var silent = false
        @Volatile var writtenAt = 0L
        override fun writeRaw(packet: ByteArray) {
            onBytes(packet)
            val mine = System.nanoTime()
            writtenAt = mine
            val body = packet.copyOfRange(4, packet.size - 1)
            if (silent || body.size < 5) return
            val n = (body.size - 2) / 3
            val f = byteArrayOf(0x80.toByte(), 0xF0.toByte(), SsmClient.ECU.toByte(), (n + 1).toByte(), 0xE8.toByte()) + ByteArray(n) { body[4 + it * 3] } + 0
            f[f.size - 1] = checksum(f, f.size - 1)
            Thread {
                Thread.sleep(answerMs)
                // in two pieces, as a chip hands them over
                onBytes(f.copyOf(3))
                answeredAt = System.nanoTime()
                onBytes(f.copyOfRange(3, f.size))
                while (body[1] == 0x01.toByte()) {
                    Thread.sleep(20)
                    if (writtenAt != mine) break
                    onBytes(f)
                }
            }.start()
        }
        @Volatile var answeredAt = 0L
        override fun close() {}
    }

    @Test fun theAnswerIsTakenWhenItComes() {
        val line = Late(answerMs = 47)
        val c = SsmClient(line)
        // looked at every 15 ms, an answer after 47 ms was always taken 13 ms late
        val late = List(12) {
            assertArrayEquals(byteArrayOf(0x0E, 0x0F), c.read(intArrayOf(0x0E, 0x0F)))
            (System.nanoTime() - line.answeredAt) / 1e6
        }.sorted()
        assertTrue("$late", late.first() < 8.0)
        c.close()
    }

    @Test fun aReadWithNoAnswerStillEnds() {
        val line = Late(answerMs = 5)
        val c = SsmClient(line)
        c.read(intArrayOf(0x0E))
        line.silent = true
        val t0 = System.nanoTime()
        assertNull(c.read(intArrayOf(0x0E)))
        // two tries of the wire time and 400 ms
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("$ms ms", ms in 800..2500)
        c.close()
    }

    @Test fun theStopWaitsForTheQuietOnly() {
        val line = Late(answerMs = 1, quietMs = KLineTransport.FTDI_QUIET_MS)
        val c = SsmClient(line)
        // the quickest of a few: the machine the tests run on may be busy
        fun stopped(ranMs: Long) = List(4) {
            assertEquals(true, c.startStream(intArrayOf(0x0E)) { })
            Thread.sleep(ranMs)
            assertEquals(true, c.stopStream())
            (System.nanoTime() - line.writtenAt) / 1_000_000
        }.sorted()
        stopped(90).let { assertTrue("$it", it.first() in 55..115) }
        // a start the ECU let pass: the line has been quiet for long, only the stop's own bytes are waited for
        line.silent = true
        stopped(100).let { assertTrue("$it", it.first() in 25..55) }
        c.close()
        // the quiet is longer than what a chip keeps back in the middle of a stream
        assertTrue(KLineTransport.FTDI_QUIET_MS > 6 + 4 * KLineTransport.FTDI_LATENCY_MS)
        assertTrue("32 bytes of a CH340", KLineTransport.CHIP_QUIET_MS > 32 * 10_000 / 4800 + 6)
    }

    @Test fun aCableIsLookedForWhenItIsPluggedIn() = runBlocking {
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000
        launch { delay(50); UsbArrival.came() }
        assertTrue(UsbArrival.waitFor(2000))
        assertTrue("${ms()} ms", ms() in 190..1500)
        assertFalse("nothing plugged in: the pause", UsbArrival.waitFor(60))
        val wake = File("src/main/java/kg/forester/sg/service/WakeWatch.kt").readText()
        assertTrue(wake.contains("if (a == android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED) UsbArrival.came()"))
    }

    @Test fun aReleasedAdapterIsNotTakenBackAndLostValuesStayLost() {
        val svc = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        val again = svc.substringAfter("private fun reconnectAdapter()").substringBefore("private val idle = IdlePolicy()")
        val start = again.indexOf("pollJob = scope.launch { pollLoop() }")
        assertTrue(again.indexOf("if (Repo.adapterReleased.value) return@launch") in 1 until start)
        assertTrue(again.indexOf("if (Repo.adapterReleased.value) { pollJob?.cancel(); return@launch }") > start)
        assertTrue(svc.contains("Repo.rrValues.update { if (Repo.link.value == LinkState.CONNECTED) it + put - drop else it }"))
        // no other write of the poll puts back a map it read before
        assertFalse(svc.contains("Repo.rrValues.value = withoutHandJunk(") || svc.contains("Repo.rrValues.value = Repo.rrValues.value"))
    }
}

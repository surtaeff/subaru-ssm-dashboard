package kg.forester.sg

import kg.forester.sg.ssm.KLineTransport
import kg.forester.sg.ssm.SsmClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * NTKFT86J and WX55SX7S (CH340) got 0 bytes back for a dozen requests, not even their own echo, and were taken for an
 * ECU mute on a live line: the K-line held low and the 55 ms gap switched on for that ROM. A cable that stops echoing
 * has lost its power or its USB side; the ECU mute is told only while our requests still come back.
 */
class EchoGoneTest {
    /** A plain cable: echoes while [echo]; the ECU answers a read while [answers]. */
    private class Cable(private val echoes: Boolean = true) : KLineTransport() {
        override val name = "fake KKL"
        override val quickAnswers get() = true
        @Volatile var echo = echoes
        @Volatile var answers = true

        override fun writeRaw(packet: ByteArray) {
            if (echo) onBytes(packet)
            if (!answers) return
            val body = packet.copyOfRange(4, packet.size - 1)
            if (body[0] != 0xA8.toByte()) return
            val f = byteArrayOf(0x80.toByte(), 0xF0.toByte(), SsmClient.ECU.toByte(), (1 + (body.size - 2) / 3).toByte(), 0xE8.toByte()) +
                ByteArray((body.size - 2) / 3) { body[4 + it * 3] } + 0
            f[f.size - 1] = checksum(f, f.size - 1)
            onBytes(f)
        }

        override fun close() {}
    }

    @Before fun fresh() = KLineTransport.forgetOwn()

    private val later get() = kg.forester.sg.data.Mono.ms() + KLineTransport.ECU_MUTE_MS + 1000

    @Test fun aMuteWhileOurRequestsComeBack() {
        val line = Cable()
        val c = SsmClient(line)
        assertNotNull(c.read(intArrayOf(0x08)))
        line.answers = false
        repeat(3) { assertNull(c.read(intArrayOf(0x08))) }
        assertTrue("the last request came back", line.echoedLately())
        assertFalse(line.echoGone())
        assertTrue("an ECU mute on a live line", line.ecuMute(later))
    }

    @Test fun theCableGoneQuietIsNoMute() {
        val line = Cable()
        val c = SsmClient(line)
        assertNotNull(c.read(intArrayOf(0x08)))
        line.answers = false
        repeat(3) { assertNull(c.read(intArrayOf(0x08))) }
        // the cable loses its power: nothing at all back, not even our own request
        line.echo = false
        repeat(2) { assertNull(c.read(intArrayOf(0x08))) }
        assertTrue(line.echoGone())
        assertFalse(line.echoedLately())
        assertFalse("not a mute: no line held low, no long gap", line.ecuMute(later))
        // the echo back: a mute again
        line.echo = true
        assertNull(c.read(intArrayOf(0x08)))
        assertFalse(line.echoGone())
        assertTrue(line.ecuMute(later))
    }

    @Test fun aCableThatNeverEchoedIsNeverGone() {
        // a head unit's own serial chip, or a cable off the line: nothing comes back, ever; not «gone», it never was
        val line = Cable(echoes = false)
        line.answers = false
        val c = SsmClient(line)
        repeat(3) { assertNull(c.read(intArrayOf(0x08))) }
        assertFalse(line.echoGone())
        assertFalse(line.echoedLately())
    }
}

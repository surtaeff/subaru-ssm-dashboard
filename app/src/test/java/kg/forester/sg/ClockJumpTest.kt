package kg.forester.sg

import kg.forester.sg.data.LinkLoss
import kg.forester.sg.data.LinkState
import kg.forester.sg.data.Mono
import kg.forester.sg.ssm.KLineTransport
import kg.forester.sg.ssm.SsmClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * NTKFT86J boots with its clock at 01-01 and sets it to 11-30 a minute later: by the wall clock every interval across
 * that is 330 days long. The mute's 2.5 s, the silence's length, the codes' 5 min and the link's 2 s go by [Mono].
 */
class ClockJumpTest {
    private var t = 1_000L
    private lateinit var saved: () -> Long

    @Before fun fakeClock() { saved = Mono.clock; Mono.clock = { t }; KLineTransport.forgetOwn() }
    @After fun realClock() { Mono.clock = saved }

    private class Cable : KLineTransport() {
        override val name = "fake KKL"
        override val quickAnswers get() = true
        @Volatile var answers = true
        override fun writeRaw(packet: ByteArray) {
            onBytes(packet)
            if (!answers) return
            val body = packet.copyOfRange(4, packet.size - 1)
            if (body[0] != 0xA8.toByte()) return
            val f = byteArrayOf(0x80.toByte(), 0xF0.toByte(), packet[1], (1 + (body.size - 2) / 3).toByte(), 0xE8.toByte()) +
                ByteArray((body.size - 2) / 3) { body[4 + it * 3] } + 0
            f[f.size - 1] = checksum(f, f.size - 1)
            onBytes(f)
        }
        override fun close() {}
    }

    @Test fun theMuteGoesByTheClockThatNeverJumps() {
        val line = Cable()
        val c = SsmClient(line)
        assertNotNull(c.read(intArrayOf(0x08)))
        line.answers = false
        t += 300
        repeat(3) { assertNull(c.read(intArrayOf(0x08))) }
        // whatever the wall clock did meanwhile (a year forward on NTKFT86J): 300 ms of silence is no mute
        assertEquals(300L, line.ecuSilentForMs())
        assertFalse(line.ecuMute())
        t += KLineTransport.ECU_MUTE_MS
        assertTrue(line.ecuMute())
        assertEquals(300L + KLineTransport.ECU_MUTE_MS, line.ecuSilentForMs())
    }

    /** The pause before a stream's restart counts from the last answer of any unit: the transmission's turn comes right before it. */
    @Test fun theLineIsNotQuietWhileTheTransmissionAnswers() {
        val line = Cable()
        val c = SsmClient(line)
        assertNotNull(c.read(intArrayOf(0x08)))
        t += 1_500
        assertEquals(1_500L, line.unitsSilentForMs())
        assertNotNull(c.read(intArrayOf(0x4A), SsmClient.TCU))
        assertEquals(0L, line.unitsSilentForMs())
        assertEquals("the engine unit itself said nothing", 1_500L, line.ecuSilentForMs())
    }

    @Test fun neverAnsweredIsNoSilence() {
        assertEquals(0L, Cable().unitsSilentForMs())
        assertEquals(0L, Cable().ecuSilentForMs())
    }

    @Test fun theLinksTwoSeconds() {
        val loss = LinkLoss()
        assertFalse(loss.lost(LinkState.NO_ECU, Mono.ms()))
        t += 1000
        assertFalse(loss.lost(LinkState.NO_ECU, Mono.ms()))
        t += 1000
        assertTrue(loss.lost(LinkState.NO_ECU, Mono.ms()))
    }

    /**
     * The device's clock is elapsedRealtime, which runs on through deep sleep like UnitPower's: the silence it gives
     * UnitPower.keyOff then lines up with the screen going off. By System.nanoTime a 60 s suspend after the key turned
     * the screen off (silent at 1 s, screen off at 2 s) made the silence end up 60 s after the screen, not 1 s before it.
     */
    @Test fun theDevicesClockCountsTheSleep() {
        assertEquals(42L, Mono.pick({ 42L }, { 7L })())
        assertEquals("the JVM's SystemClock stub gives 0", 7L, Mono.pick({ 0L }, { 7L })())
        assertEquals(7L, Mono.pick({ throw RuntimeException("Stub!") }, { 7L })())
        // the case itself: elapsed 1 s silent, 2 s screen off, a 60 s suspend, now at 70 s
        var elapsed = 70_000L
        val power = kg.forester.sg.service.UnitPower { elapsed }
        elapsed = 2_000L; power.screenOff(); elapsed = 70_000L
        val silentByElapsed = 70_000L - 1_000L
        val silentByNano = silentByElapsed - 60_000L
        assertTrue("silence by the clock that counts the sleep: the key", power.keyOff(silentByElapsed))
        assertFalse("by nanoTime the screen was no longer next to it", power.keyOff(silentByNano))
    }

    @Test fun theIntervalsInTheServiceGoByIt() {
        val svc = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        fun body(name: String): String { val i = svc.indexOf(name); return svc.substring(i, svc.indexOf("\n    }\n", i)) }
        for (f in listOf("private suspend fun linkLossWatch()", "private suspend fun checkCodes(", "private fun engineRanBefore(")) {
            val b = body(f)
            assertTrue(f, b.contains("Mono.ms()"))
            assertFalse(f, b.contains("System.currentTimeMillis()"))
        }
        assertFalse(svc.contains("codeWatch.newConnection(System.currentTimeMillis()"))
        assertTrue(File("src/main/java/kg/forester/sg/ui/Components.kt").readText().contains("watch.lost(kg.forester.sg.data.Repo.link.value, kg.forester.sg.data.Mono.ms()"))
    }
}

package kg.forester.sg

import kg.forester.sg.service.LostRequests
import kg.forester.sg.service.RestartPause
import kg.forester.sg.service.StreamExtras
import kg.forester.sg.service.StreamPlan
import kg.forester.sg.ssm.KLineTransport
import kg.forester.sg.ssm.SsmClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow
import kotlin.random.Random

/**
 * The start of the stream on an ECU that loses about 0.5 % of the bytes we send it (the A41009, 6544 requests of four
 * cars): sent again at once, waited for as long as its bytes take, and not counted against the ECU.
 */
class Beta28StreamStartTest {
    private val fragile = "2F04207406"
    private val turbo = "3C04504316"

    /** An ECU that lets the requests numbered in [lose] pass (1 is the first), and always one with an address it doesn't have. */
    private class LossyLine(private val lose: Set<Int>) : KLineTransport() {
        override val name = "lossy"
        override val quickAnswers = true
        var reads = 0
        override fun writeRaw(packet: ByteArray) {
            onBytes(packet) // the cable's echo
            val body = packet.copyOfRange(4, packet.size - 1)
            if (body[0] != 0xA8.toByte() || body.size < 5) return
            reads++
            val n = (body.size - 2) / 3
            val unknown = (0 until n).any { body[2 + it * 3].toInt() != 0 }
            if (reads in lose || unknown) return
            val f = byteArrayOf(0x80.toByte(), 0xF0.toByte(), SsmClient.ECU.toByte(), (n + 1).toByte(), 0xE8.toByte()) +
                ByteArray(n) { body[4 + it * 3] } + 0
            f[f.size - 1] = checksum(f, f.size - 1)
            onBytes(f)
        }
        override fun close() {}
    }

    @Test fun aFrameIsWaitedForAsLongAsItsBytesTake() {
        // 31 addresses: 100 bytes out, 37 back at 480 a second, and 200 ms
        assertEquals(485L, StreamPlan.frameWaitMs(31, run = 0, tries = 0, seen = true, lossy = false))
        assertEquals(393L, StreamPlan.frameWaitMs(20, run = 0, tries = 0, seen = true, lossy = false))
        assertEquals(349L, StreamPlan.frameWaitMs(31, run = 5, tries = 0, seen = true, lossy = false))
        assertEquals("the dyno's short list", StreamPlan.NEXT_FRAME_MIN_MS, StreamPlan.frameWaitMs(4, run = 5, tries = 0, seen = true, lossy = false))
        // an ECU never seen to stream gets its 1.5 s all the same, on the last try
        assertEquals(485L, StreamPlan.frameWaitMs(31, run = 0, tries = 0, seen = false, lossy = false))
        assertEquals(1500L, StreamPlan.frameWaitMs(31, run = 0, tries = StreamPlan.RESENDS, seen = false, lossy = false))
        assertEquals(485L, StreamPlan.frameWaitMs(31, run = 0, tries = StreamPlan.RESENDS, seen = false, lossy = true))
    }

    @Test fun aLostStartIsSentAgain() {
        assertTrue(StreamPlan.startAgain(tries = 0, lossy = false, carried = true))
        assertFalse("any other ECU: once", StreamPlan.startAgain(tries = 1, lossy = false, carried = true))
        assertTrue(StreamPlan.startAgain(tries = 3, lossy = true, carried = true))
        assertFalse(StreamPlan.startAgain(tries = 4, lossy = true, carried = true))
        assertFalse("our echo did not come back: the cable, not the ECU", StreamPlan.startAgain(tries = 0, lossy = true, carried = false))
        assertEquals(listOf(false, false, false, true, true), (0..4).map { StreamPlan.shortStart(it) })
    }

    /** Ten thousand restarts of a 31-address stream with a byte in 200 lost: how long until its first frame. */
    @Test fun theHoleOfARestartWithALostByteInTwoHundred() {
        val rnd = Random(28)
        fun lost(addrs: Int) = rnd.nextDouble() < 1 - 0.995.pow(3 * addrs + 7)
        fun firstFrame(addrs: Int) = StreamPlan.frameWaitMs(addrs, 0, 0, seen = true, lossy = true) - StreamPlan.FIRST_FRAME_MARGIN_MS
        val stop = 120L
        var silent = 0
        val now = List(10_000) {
            var t = 0L; var tries = 0; var addrs = 31
            while (true) {
                if (StreamPlan.shortStart(tries)) addrs = StreamPlan.SHORT_STREAM
                if (!lost(addrs)) { t += firstFrame(addrs); break }
                t += StreamPlan.frameWaitMs(addrs, 0, tries, seen = true, lossy = true) + stop
                if (!StreamPlan.startAgain(tries, lossy = true, carried = true)) { silent++; break }
                tries++
            }
            t
        }.sorted()
        // beta27: 1.5 s for every frame, the learnt 2 s before every start
        val old = List(10_000) {
            var t = 2000L
            while (lost(31)) t += 1500 + stop + 2000
            t + firstFrame(31)
        }.sorted()
        assertTrue("mean ${now.average()}", now.average() < 800)
        assertTrue("90 of 100: ${now[9000]}", now[9000] < 1600)
        assertTrue("95 of 100: ${now[9500]}", now[9500] < 2100)
        assertTrue("beta27's mean ${old.average()}", old.average() > 4000)
        // all five lost: one in two hundred; only those are counted as the ECU's silence
        assertTrue("$silent", silent in 20..100)
    }

    @Test fun anEcuThatLosesRequestsIsKnownByItsOwnDrive() {
        var t = 0L
        val l = LostRequests { t }
        assertTrue("the A41009 from the start", l.lossy(fragile))
        // UPS9HPYF: 15 of 176
        var told = 0
        for (i in 1..176) if (l.answered(turbo, if (i % 12 == 0) 1 else 0)) told++
        assertTrue(l.lossy(turbo))
        assertEquals("told once", 1, told)
        // for the drive, not for good
        t += 31 * 60_000L
        assertFalse(l.lossy(turbo))
        // MM4VK3FK: 3 of 1021
        for (i in 1..1021) l.answered("4D42594006", if (i % 340 == 0) 1 else 0)
        assertFalse(l.lossy("4D42594006"))
        // a mute is not a lost byte
        repeat(10) { l.answered("4244307006", 6) }
        assertFalse(l.lossy("4244307006"))
    }

    @Test fun onlyARequestTheEcuCouldAnswerCountsAsLost() {
        val line = LossyLine(lose = setOf(2))
        val client = SsmClient(line)
        val passed = ArrayList<Int>()
        client.onAnswered = { passed += it }
        val list = IntArray(20) { it + 1 }
        assertArrayEquals(ByteArray(20) { (it + 1).toByte() }, client.read(list))
        assertArrayEquals("sent again at once", ByteArray(20) { (it + 1).toByte() }, client.read(list))
        assertEquals(listOf(0, 1), passed)
        // an address this ECU doesn't have: refused every time, nothing lost
        assertNull(client.read(intArrayOf(1, 0x10000)))
        client.read(intArrayOf(5))
        assertEquals(listOf(0, 1, 0), passed)
        client.close()
    }

    @Test fun theWatchedListComesBackAfterAShortStart() {
        val e = StreamExtras()
        e.shorten()
        assertTrue(e.dropped)
        e.shortUp()
        assertTrue("again with the list soon", StreamPlan.fullAgainDue(e.shortRun, StreamPlan.FULL_AGAIN_MS))
        assertFalse(StreamPlan.fullAgainDue(e.shortRun, StreamPlan.FULL_AGAIN_MS - 1))
        e.freshStart()
        assertFalse("three lost starts are chance: the list is tried again", e.dropped)
        // twice up only without it, never with it: the list is what the ECU lets pass
        e.shorten(); e.shortUp()
        assertFalse(StreamPlan.fullAgainDue(e.shortRun, 600_000L))
        e.freshStart()
        assertTrue(e.dropped)
        // one that has streamed always comes back
        val p = StreamExtras()
        p.framed(withExtras = true)
        repeat(5) { p.shorten(); p.shortUp(); p.freshStart(); assertFalse(p.dropped) }
        // the short list lost as well: nothing said about the watched one
        val m = StreamExtras()
        repeat(5) { m.shorten(); m.freshStart(); assertFalse(m.dropped) }
    }

    /** MM4VK3FK: 300 ms became 1000 over one key-off, the app killed with the unit before anything could take it back. */
    @Test fun aPauseIsSavedOnlyOnceTheEcuIsBack() {
        var saved = ""
        val rom = "4D42594006"
        val p = RestartPause(load = { "$rom=300" }, save = { saved = it })
        assertEquals(1000L, p.silent(rom))
        assertEquals("nothing saved while the ECU is silent", "", saved)
        assertEquals(300L, RestartPause(load = { "$rom=300" }).pauseMs(rom))
        // another ROM saved meanwhile: this one goes in as it was
        p.silent(turbo); p.kept(turbo)
        assertEquals(setOf("$rom=300", "$turbo=300"), saved.split(',').toSet())
        p.kept(rom)
        assertEquals(setOf("$rom=1000", "$turbo=300"), saved.split(',').toSet())
    }
}

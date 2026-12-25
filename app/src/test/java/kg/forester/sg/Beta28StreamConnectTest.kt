package kg.forester.sg

import kg.forester.sg.service.CodeWatch
import kg.forester.sg.ssm.KLineTransport
import kg.forester.sg.ssm.SsmClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * From the cable to the running stream: the first number from the read that chooses the addresses, everything that would
 * stop the stream asked before it starts, once.
 */
class Beta28StreamConnectTest {
    private val svc by lazy { File("src/main/java/kg/forester/sg/service/EcuService.kt").readText() }

    // ---- the codes before the stream

    @Test fun anyEcuIsAskedForItsCodesBeforeItsStream() {
        val w = CodeWatch()
        w.newConnection(1_000)
        assertFalse(w.due(1_500))
        w.beforeStream(1_500)
        assertTrue(w.due(1_500))
        w.done(1_500)
        assertFalse("no codes before the start-up checks are over is not known yet", w.found(1_600, codes = false))
        assertFalse("the stream starts", w.holdsStream(1_600))
        // the look again: with the transmission's turn, when the stream is down anyway …
        val due = 1_000 + CodeWatch.FIRST_MS
        assertFalse(w.due(due - 1, streaming = false))
        assertTrue(w.due(due, streaming = false, moving = true))
        // … and never by stopping it at once, as at 8 s until beta27 (a hole of 2.5 s)
        assertFalse(w.due(due, streaming = true))
        assertFalse(w.due(due + CodeWatch.AGAIN_MS - 1, streaming = true))
        assertTrue("a manual car standing: a minute later", w.due(due + CodeWatch.AGAIN_MS, streaming = true))
        assertFalse("not on the move", w.due(due + CodeWatch.AGAIN_MS, streaming = true, moving = true))
        w.done(due + 100)
        assertTrue("that one is the ECU's word", w.found(due + 100, codes = false))
        assertTrue(w.due(due + 100 + CodeWatch.EVERY_MS, streaming = true))
    }

    @Test fun codesFoundEarlyAreLookedAtAgain() {
        val w = CodeWatch()
        w.newConnection(0)
        w.beforeStream(400); w.done(400)
        assertFalse(w.found(500, codes = true))
        assertFalse("only a fragile ECU's stream waits for it", w.holdsStream(500))
        assertTrue(w.due(CodeWatch.FIRST_MS, streaming = true))
        val f = CodeWatch()
        f.newConnection(0, fragile = true)
        f.beforeStream(400); f.done(400); f.found(500, codes = true)
        assertTrue(f.holdsStream(500))
        // a reconnect two minutes after a settled look that says the same: nothing to look at again
        w.done(CodeWatch.FIRST_MS); w.found(CodeWatch.FIRST_MS, codes = false)
        val back = CodeWatch.FIRST_MS + 120_000
        w.newConnection(back); w.beforeStream(back + 300); w.done(back + 300)
        assertTrue(w.found(back + 400, codes = false))
        assertFalse(w.due(back + CodeWatch.FIRST_MS + CodeWatch.AGAIN_MS, streaming = true))
    }

    @Test fun aLostEarlyLookIsMadeAgain() {
        val w = CodeWatch()
        w.newConnection(0)
        w.beforeStream(300); w.done(300); w.lost(900)
        assertFalse(w.due(CodeWatch.FIRST_MS - 1))
        assertTrue(w.due(CodeWatch.FIRST_MS))
        // later ones in their own turn: an ECU that never answers it is not asked twice as often
        w.done(CodeWatch.FIRST_MS); w.lost(CodeWatch.FIRST_MS)
        assertFalse(w.due(CodeWatch.FIRST_MS + CodeWatch.EVERY_MS - 1))
    }

    // ---- the order of the connection

    @Test fun theFirstSampleComesBeforeTheOtherQuestions() {
        val connect = svc.substring(svc.indexOf("val chosen = choosePollAddresses("), svc.indexOf("suspend fun muteEnds()"))
        val order = listOf("chosen.raw?.let", "connectChecks(client, init, ::beat)", "readRomIam(client, init)", "guard.pickRoles()",
            "ecuWatch.poll(client)", "codeWatch.beforeStream(", "checkCodes(streaming = false, fragile = fragileNow(), between = ::beat)", "pollTcu(client")
        val at = order.map { connect.indexOf(it) }
        assertTrue("$at", at.all { it >= 0 })
        assertEquals("the values, then the checks, then what would stop the stream", at.sorted(), at)
        assertFalse("the stream starts in the loop, after all of it", connect.contains("startStream("))
    }

    @Test fun anotherTesterIsStillListenedFor() {
        assertTrue(svc.contains("if (transport.heardAny || Repo.settings.testerHeard) delay(LISTEN_FIRST_MS - LISTEN_QUICK_MS)"))
        assertTrue(svc.contains("if (!shared) Repo.settings.testerHeard = true"))
        // his requests, several a second: the line is not silent, the whole second is listened and his line is known
        val line = Line()
        assertFalse(line.heardAny)
        val his = line.packet(byteArrayOf(0xA8.toByte(), 0x00, 0x00, 0x00, 0x0E))
        line.hear(his)
        assertTrue(line.heardAny)
        Thread.sleep(200)
        line.hear(his)
        assertTrue("not ours, twice: we fall silent", line.passive)
    }

    // ---- the init

    @Test fun anInitLetPassIsSentAgainAfterSixHundredMs() {
        val line = Line(silentInits = 1)
        val t0 = System.nanoTime()
        assertNotNull(SsmClient(line).init())
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("$ms ms", ms in 550..1500)
        assertEquals(2, line.inits)
    }

    private class Line(private val silentInits: Int = 0) : KLineTransport() {
        override val name = "line"
        override val quickAnswers = true
        var inits = 0
        fun hear(b: ByteArray) = onBytes(b)
        /** A request from a tester at F1. */
        fun packet(body: ByteArray): ByteArray = framed(byteArrayOf(0x80.toByte(), SsmClient.ECU.toByte(), 0xF1.toByte(), body.size.toByte()) + body)
        private fun framed(b: ByteArray): ByteArray = (b + 0).also { it[it.size - 1] = checksum(it, it.size - 1) }
        override fun writeRaw(packet: ByteArray) {
            onBytes(packet)
            if (packet[4] != 0xBF.toByte() || ++inits <= silentInits) return
            onBytes(framed(byteArrayOf(0x80.toByte(), 0xF0.toByte(), SsmClient.ECU.toByte(), 9, 0xFF.toByte()) + ByteArray(8) { 0x20 }))
        }
        override fun close() {}
    }
}

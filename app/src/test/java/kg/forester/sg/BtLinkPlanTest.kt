package kg.forester.sg

import kg.forester.sg.service.BtLinkPlan
import kg.forester.sg.service.BtSocketKind.CHANNEL1
import kg.forester.sg.service.BtSocketKind.INSECURE
import kg.forester.sg.service.BtSocketKind.SECURE
import kg.forester.sg.service.ElmOpenFailure.LINK_DROP
import kg.forester.sg.service.ElmOpenFailure.NOT_ELM
import kg.forester.sg.ssm.Elm327
import kg.forester.sg.ssm.ElmTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * A Bluetooth ELM327 whose link drops right after connecting (88UNQXJP, Allwinner K2401, 2026-12-20: Broken pipe on ATZ
 * every 37 s, taken for «not an ELM327»): which kind of socket goes next, and what a failure means.
 */
class BtLinkPlanTest {
    private val addr = "00:1D:A5:68:98:8B"

    @Test fun theUsualOrderAndTheKindThatWorkedFirst() {
        val p = BtLinkPlan()
        assertNull(p.preferred(addr))
        assertEquals(listOf(SECURE, INSECURE, CHANNEL1), p.order(addr))
        assertTrue(p.worked(addr, CHANNEL1))
        assertFalse("nothing new to save", p.worked(addr.lowercase(), CHANNEL1))
        assertEquals(listOf(CHANNEL1, SECURE, INSECURE), p.order(addr))
        assertTrue(p.worked(addr, INSECURE))
        assertEquals(listOf(INSECURE, SECURE, CHANNEL1), p.order(addr))
        assertEquals("another adapter is not touched", BtLinkPlan.DEFAULT, p.order("11:22:33:44:55:66"))
    }

    @Test fun afterADropOnlyTheKindsNotTriedYet() {
        // the log's case: the secure one did not connect, the insecure one did and dropped
        assertEquals(listOf(CHANNEL1), BtLinkPlan.after(BtLinkPlan.DEFAULT, INSECURE))
        assertEquals(listOf(INSECURE, CHANNEL1), BtLinkPlan.after(BtLinkPlan.DEFAULT, SECURE))
        // the remembered kind dropped: the others still get their turn, and the round ends
        var left = BtLinkPlan.order(CHANNEL1)
        val tried = ArrayList<Any>()
        while (left.isNotEmpty()) { tried += left.first(); left = BtLinkPlan.after(left, left.first()) }
        assertEquals(listOf(CHANNEL1, SECURE, INSECURE), tried)
    }

    @Test fun savedAndReadBackWithJunkSkipped() {
        val p = BtLinkPlan()
        p.worked(addr, INSECURE)
        p.worked("11:22:33:44:55:66", CHANNEL1)
        val q = BtLinkPlan().also { it.load(p.encode()) }
        assertEquals(INSECURE, q.preferred(addr))
        assertEquals(CHANNEL1, q.preferred("11:22:33:44:55:66"))
        q.load("junk;=SECURE;$addr=NOPE;;$addr")
        assertNull(q.preferred(addr))
        q.load("")
        assertEquals("", q.encode())
    }

    @Test fun aDropIsNotASilentLink() {
        assertEquals(LINK_DROP, BtLinkPlan.classify(IOException("Broken pipe")))
        assertEquals(LINK_DROP, BtLinkPlan.classify(IOException("bt socket closed, read return: -1")))
        assertEquals(LINK_DROP, BtLinkPlan.classify(IOException("ELM327: связь потеряна")))
        assertEquals(LINK_DROP, BtLinkPlan.classify(RuntimeException(IOException("Broken pipe"))))
        assertEquals(NOT_ELM, BtLinkPlan.classify(ElmTimeout("ELM327: нет ответа на «ATZ»")))
        assertEquals(NOT_ELM, BtLinkPlan.classify(java.net.SocketTimeoutException()))
        assertEquals(NOT_ELM, BtLinkPlan.classify(IllegalStateException()))
    }

    // ---- the same through a real Elm327.open() ----

    /** [writes]: how many lines go out before the pipe breaks; [answer]: what comes back for a line. */
    private class Link(val writes: Int, val endOfStream: Boolean = false, val answer: (String) -> String? = { null }) {
        private val out = ArrayDeque<Int>()
        private var sent = 0
        val lines = ArrayList<String>()
        val input = object : InputStream() {
            override fun read(): Int = out.removeFirstOrNull() ?: -1
            override fun available() = if (endOfStream) 1 else out.size
        }
        val output = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))
            override fun write(b: ByteArray) {
                if (sent++ >= writes) throw IOException("Broken pipe")
                val line = String(b).trim()
                lines += line
                answer(line)?.forEach { out.addLast(it.code) }
            }
        }
        fun openFailure() = BtLinkPlan.classify(runCatching { Elm327(input, output, Closeable { }).open() }.exceptionOrNull()!!)
    }

    @Test fun brokenPipeOnAtzIsADrop() = assertEquals(LINK_DROP, Link(writes = 1).openFailure())

    @Test fun endOfStreamIsADrop() = assertEquals(LINK_DROP, Link(writes = 9, endOfStream = true).openFailure())

    /** ATZ still went out, nothing ever came: only one more write shows that the other end is gone. */
    @Test fun aLinkGoneInSilenceIsADrop() = assertEquals(LINK_DROP, Link(writes = 2).openFailure())

    @Test fun aLiveLinkThatDoesNotSpeakElmIsNotADrop() {
        assertEquals(NOT_ELM, Link(writes = 99).openFailure())
        assertEquals("garbage without a prompt", NOT_ELM, Link(writes = 99) { "#@!" }.openFailure())
    }

    @Test fun anElmOpensAsBefore() {
        val l = Link(writes = 99) { if (it == "ATZ") "ELM327 v1.5\r\r>" else if (it.isEmpty()) ">" else "OK\r>" }
        val elm = Elm327(l.input, l.output, Closeable { })
        elm.open()
        assertEquals("ELM327 v1.5", elm.version)
        assertEquals(listOf("", "ATZ", "ATE0", "ATL0", "ATS0", "ATAT1", "ATST FF"), l.lines)
    }
}

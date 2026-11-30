package kg.forester.sg

import kg.forester.sg.ssm.Elm327
import kg.forester.sg.ssm.ElmCanTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

class ElmCountTest {
    /** An ELM327 on the other end of the streams: [answer] gives the reply to each command line. */
    private class FakeElm(val answer: (String) -> String?) {
        val sent = ArrayList<String>()
        private val out = ArrayDeque<Int>()
        private val line = StringBuilder()
        val input = object : InputStream() {
            override fun read(): Int = out.removeFirstOrNull() ?: -1
            override fun available() = out.size
        }
        val output = object : OutputStream() {
            override fun write(b: Int) {
                if (b == '\r'.code) {
                    val cmd = line.toString(); line.clear(); sent += cmd
                    answer(cmd)?.let { a -> (a + "\r>").forEach { out.addLast(it.code) } }
                } else line.append(b.toChar())
            }
        }
        fun transport() = ElmCanTransport(Elm327(input, output, Closeable { }))
    }

    private val read08 = byteArrayOf(0xA8.toByte(), 0, 0, 0, 0x08)
    private val e880 = byteArrayOf(0xE8.toByte(), 0x80.toByte())

    private fun reads(f: FakeElm) = f.sent.filter { it.startsWith("A8") }

    @Test fun theCountIsSentAndKept() {
        val f = FakeElm { if (it.startsWith("A8")) "E880" else "OK" }
        val t = f.transport()
        assertArrayEquals(e880, t.exchange(0x10, read08))
        assertArrayEquals(e880, t.exchange(0x10, read08))
        assertEquals(listOf("A800000008 1", "A800000008 1"), reads(f))
    }

    @Test fun aRefusedCountIsDroppedForGood() {
        val f = FakeElm { if (it == "A800000008 1") "?" else if (it.startsWith("A8")) "E880" else "OK" }
        val t = f.transport()
        assertArrayEquals(e880, t.exchange(0x10, read08))
        assertArrayEquals(e880, t.exchange(0x10, read08))
        assertEquals(listOf("A800000008 1", "A800000008", "A800000008"), reads(f))
    }

    @Test fun noDataOnlyWithTheCountDropsIt() {
        val f = FakeElm { if (it == "A800000008 1") "NO DATA" else if (it.startsWith("A8")) "E880" else "OK" }
        val t = f.transport()
        assertArrayEquals(e880, t.exchange(0x10, read08))
        t.exchange(0x10, read08)
        assertEquals(listOf("A800000008 1", "A800000008", "A800000008"), reads(f))
    }

    @Test fun aSilentEcuLeavesTheCountToTryAgain() {
        val f = FakeElm { if (it.startsWith("A8")) "NO DATA" else "OK" }
        val t = f.transport()
        assertNull(t.exchange(0x10, read08))
        assertNull(t.exchange(0x10, read08))
        assertEquals(listOf("A800000008 1", "A800000008", "A800000008 1", "A800000008"), reads(f))
    }

    @Test fun longerRequestsGoWithoutIt() {
        val f = FakeElm { if (it.startsWith("A8")) "E880" else if (it.startsWith("BF")) "0:E8A21010|1:0F" else "OK" }
        val t = f.transport()
        t.exchange(0x10, byteArrayOf(0xBF.toByte(), 0x40))
        assertEquals("BF40", f.sent.last())
    }

    @Test fun aCloneThatHangsOnTheCountGetsPlainRequests() {
        val f = FakeElm { if (it == "A800000008 1") null else if (it.startsWith("A8")) "E880" else "OK" }
        val t = f.transport()
        assertArrayEquals(e880, t.exchange(0x10, read08))
        assertArrayEquals(e880, t.exchange(0x10, read08))
        assertEquals(listOf("A800000008 1", "A800000008", "A800000008"), reads(f))
    }
}

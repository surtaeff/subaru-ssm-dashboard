package kg.forester.sg

import kg.forester.sg.data.Updater
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.security.MessageDigest

/**
 * The update over a mobile link that drops (Михаил Урунчиков, TG #901: «примерно до 40 процентов успевает скачать и
 * вылетает»; Enderold: only over Wi-Fi): the part stays, the next request asks for the rest.
 */
class UpdaterResumeTest {
    private val data = ByteArray(300 * 1024) { (it * 31 + it / 7).toByte() }
    private val sha = Updater.hex(MessageDigest.getInstance("SHA-256").digest(data))

    /** What one request asked for and how the server answered. */
    private class Seen(val path: String, val range: String?)

    /**
     * A tiny HTTP server on 127.0.0.1: /apk redirects to /file; /file serves [data], honours Range unless [ignoreRange],
     * and for the first [cuts] requests sends only [cutAt] bytes of what it promised before it closes the connection.
     */
    private fun serve(cuts: Int, cutAt: Int = 100 * 1024, ignoreRange: Boolean = false, run: (String, List<Seen>) -> Unit) {
        val ss = ServerSocket(0, 10, java.net.InetAddress.getByName("127.0.0.1"))
        val seen = java.util.Collections.synchronizedList(ArrayList<Seen>())
        var left = cuts
        val t = Thread {
            while (!ss.isClosed) {
                val c = runCatching { ss.accept() }.getOrNull() ?: break
                runCatching {
                    val inp = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val first = inp.readLine() ?: return@runCatching
                    var range: String? = null
                    while (true) { val h = inp.readLine() ?: break; if (h.isEmpty()) break; if (h.lowercase().startsWith("range:")) range = h.substringAfter(":").trim() }
                    val path = first.split(" ")[1]
                    seen += Seen(path, range)
                    val out = c.getOutputStream()
                    if (path == "/apk") {
                        out.write("HTTP/1.1 302 Found\r\nLocation: /file\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    } else {
                        val from = if (range != null && !ignoreRange) range.removePrefix("bytes=").substringBefore('-').toInt() else 0
                        val body = data.copyOfRange(from, data.size)
                        val head = if (from > 0) "HTTP/1.1 206 Partial\r\nContent-Range: bytes $from-${data.size - 1}/${data.size}\r\n"
                        else "HTTP/1.1 200 OK\r\n"
                        out.write((head + "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                        if (left > 0) { left--; out.write(body, 0, minOf(cutAt, body.size)) } else out.write(body)
                    }
                    out.flush()
                }
                runCatching { c.close() }
            }
        }
        t.isDaemon = true; t.start()
        try { run("http://127.0.0.1:${ss.localPort}/apk", seen) } finally { ss.close() }
    }

    private fun tmp() = File(System.getProperty("java.io.tmpdir"), "carpulse-upd-" + System.nanoTime() + ".part")

    @Test fun aCutDownloadGoesOnFromWhereItStopped() {
        serve(cuts = 2) { url, seen ->
            val part = tmp()
            var retries = 0
            val got = Updater.fetchResumable(url, part, data.size.toLong(), { false }, { _, _ -> },
                onRetry = { _, _, _ -> retries++ }, pause = {})
            assertEquals(2, retries)
            assertArrayEquals(data, part.readBytes())
            assertEquals(sha, got.sha)
            assertEquals(data.size.toLong(), got.total)
            assertNull(Updater.checkApk(part.length(), got.total, data.size.toLong(), got.sha, sha))
            // the first request whole, the next ones only for what was missing
            val files = seen.filter { it.path == "/file" }
            assertNull(files[0].range)
            assertEquals("bytes=${100 * 1024}-", files[1].range)
            assertEquals("bytes=${200 * 1024}-", files[2].range)
            part.delete()
        }
    }

    @Test fun aPartFromAnEarlierPressIsKeptAndTheChecksumCoversIt() {
        serve(cuts = 0) { url, seen ->
            val part = tmp()
            part.writeBytes(data.copyOfRange(0, 123_457))
            val got = Updater.fetchResumable(url, part, data.size.toLong(), { false }, { _, _ -> }, pause = {})
            assertArrayEquals(data, part.readBytes())
            assertEquals(sha, got.sha)
            assertEquals("bytes=123457-", seen.first { it.path == "/file" }.range)
            part.delete()
        }
    }

    @Test fun aServerThatIgnoresTheRangeStartsTheFileAgain() {
        serve(cuts = 1, ignoreRange = true) { url, _ ->
            val part = tmp()
            val got = Updater.fetchResumable(url, part, data.size.toLong(), { false }, { _, _ -> }, pause = {})
            assertArrayEquals(data, part.readBytes())
            assertEquals(sha, got.sha)
            part.delete()
        }
    }

    @Test fun afterAllTriesTheBytesStayForTheNextPress() {
        serve(cuts = 100, cutAt = 10 * 1024) { url, _ ->
            val part = tmp()
            var retries = 0
            val r = runCatching {
                Updater.fetchResumable(url, part, data.size.toLong(), { false }, { _, _ -> }, onRetry = { _, _, _ -> retries++ }, pause = {})
            }
            assertTrue(r.isFailure)
            assertTrue(Updater.resumable(r.exceptionOrNull()!!))
            assertEquals(Updater.MAX_TRIES - 1, retries)
            assertEquals(Updater.MAX_TRIES * 10L * 1024, part.length())
            part.delete()
        }
    }

    @Test fun aCancelIsNotRetried() {
        serve(cuts = 100) { url, _ ->
            val part = tmp()
            var retries = 0
            var cancel = false
            val r = runCatching {
                Updater.fetchResumable(url, part, data.size.toLong(), { cancel }, { done, _ -> if (done > 50_000) cancel = true },
                    onRetry = { _, _, _ -> retries++ }, pause = {})
            }
            assertTrue(r.isFailure)
            assertEquals(0, retries)
            part.delete()
        }
    }

    @Test fun whatIsWorthAnotherTry() {
        assertTrue(Updater.resumable(java.net.SocketTimeoutException()))
        assertTrue(Updater.resumable(java.io.EOFException("the stream ended")))
        assertTrue(Updater.resumable(java.net.ProtocolException("unexpected end of stream")))
        assertTrue(Updater.resumable(javax.net.ssl.SSLException("Read error: ssl=0x7: I/O error during system call, Connection reset by peer")))
        assertTrue(Updater.resumable(IllegalStateException("HTTP 503")))
        assertFalse(Updater.resumable(IllegalStateException("HTTP 404")))
        assertFalse(Updater.resumable(IllegalStateException("cancelled")))
        assertFalse(Updater.resumable(IllegalStateException("Мало места: для обновления нужно около 300 МБ")))
        assertFalse(Updater.resumable(java.io.IOException("write failed: ENOSPC (No space left on device)")))
    }

    @Test fun contentRangeIsRead() {
        assertEquals(100L to 1000L, Updater.contentRange("bytes 100-999/1000"))
        assertEquals(0L to -1L, Updater.contentRange("bytes 0-9/*"))
        assertNull(Updater.contentRange(null))
        assertNull(Updater.contentRange("items 1-2/3"))
    }

    @Test fun theTextsSayHowFarItGot() {
        val mb = 1024L * 1024
        assertEquals("Скачиваю… 57 из 141 МБ", Updater.downloadingText(57 * mb, 141 * mb))
        assertEquals("Скачиваю… 57 МБ", Updater.downloadingText(57 * mb, -1))
        assertTrue(Updater.stoppedText(57 * mb, 141 * mb).startsWith("Связь прервалась на 57 из 141 МБ. Скачанное сохранено"))
        assertTrue(Updater.retryText(2, 57 * mb, 141 * mb).contains("попытка 3 из ${Updater.MAX_TRIES}"))
        assertEquals(2000L, Updater.retryDelayMs(1))
        assertEquals(30_000L, Updater.retryDelayMs(9))
    }

    @Test fun thePartOfTheSameReleaseIsNotWipedAtTheStart() {
        val src = File("src/main/java/kg/forester/sg/data/Updater.kt").readText()
        assertTrue(src.contains("if (it.name != f.name && it.name != part.name) it.deleteRecursively()"))
        // the connection keeps the bytes it read; only the person's cancel and a broken file throw them away
        assertTrue(src.contains("if (cancelled() || !resumable(t)) part.delete()"))
        assertTrue(src.contains("PARTIAL_WAKE_LOCK"))
        // the bytes as they are on the server: a gzip would make the offsets of a Range meaningless
        assertTrue(src.contains("\"Accept-Encoding\", \"identity\""))
    }
}

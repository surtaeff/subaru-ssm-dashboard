package kg.forester.sg

import kg.forester.sg.data.Updater
import kg.forester.sg.packs.PackInfo
import kg.forester.sg.packs.PackInstaller
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Test 11: a pack is fetched, checked against the catalog's sha256, unpacked with its guards and swapped in whole. */
class PackInstallerTest {
    private val root = File(System.getProperty("java.io.tmpdir"), "carpulse-packs-" + System.nanoTime()).also { it.mkdirs() }

    @After fun clean() { root.deleteRecursively() }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return bo.toByteArray()
    }

    private fun sha(b: ByteArray) = Updater.hex(MessageDigest.getInstance("SHA-256").digest(b))

    private fun info(bytes: ByteArray, id: String = "car_sh", strip: Int = 0, unpacked: Long = 0, files: Int = 0, format: String = "zip", dir: String = "packs/$id", shaOf: ByteArray = bytes) =
        PackInfo(id, "body", "car3d", "Кузов SH", "$id-${sha(shaOf).take(12)}.zip", format, strip, bytes.size.toLong(), unpacked, files, sha(shaOf), dir)

    /** A fetch that hands over [served] (in place of a server), as the real one does: into the part, with its sha. */
    private fun served(vararg served: ByteArray): (String, File, Long, () -> Boolean, (Long, Long) -> Unit) -> Updater.Fetched {
        var n = 0
        return { _, part, _, _, _ ->
            val b = served[minOf(n++, served.size - 1)]
            part.parentFile?.mkdirs(); part.writeBytes(b)
            Updater.Fetched(b.size.toLong(), sha(b))
        }
    }

    private fun installer(fetch: (String, File, Long, () -> Boolean, (Long, Long) -> Unit) -> Updater.Fetched, beforeSwap: () -> Unit = {}, free: Long = Long.MAX_VALUE) =
        PackInstaller(root, 120, {}, { free }, fetch, { 30L * 24 * 3600_000 }, beforeSwap)

    @Test fun theRightBytesAreInstalledWithTheirMark() {
        val z = zip("meta.json" to "{}".toByteArray(), "car_000.webp" to ByteArray(1000) { 7 })
        val p = info(z)
        val inst = installer(served(z))
        assertEquals(PackInstaller.State.MISSING, inst.state(p))
        inst.install(p, listOf("https://example.invalid/x"))
        assertEquals(PackInstaller.State.INSTALLED, inst.state(p))
        assertArrayEquals(ByteArray(1000) { 7 }, File(root, "packs/car_sh/car_000.webp").readBytes())
        val mark = JSONObject(File(root, "packs/car_sh/${PackInstaller.MARK}").readText())
        assertEquals(p.sha256, mark.getString("sha256"))
        assertEquals(120, mark.getInt("app"))
        assertFalse(inst.part(p).exists())
        assertTrue(PackInstaller.present(p, inst.target(p)))
    }

    @Test fun wrongBytesAreRefusedAndThePartGoes() {
        val good = zip("a" to ByteArray(10))
        val p = info(good)
        val inst = installer(served(zip("a" to ByteArray(11))))
        try { inst.install(p, listOf("u1")); fail() } catch (e: PackInstaller.Failed) { assertTrue(e.message!!.contains("повреждённым")) }
        assertFalse(inst.part(p).exists())
        assertEquals(PackInstaller.State.MISSING, inst.state(p))
    }

    @Test fun aWrongFileIsFetchedOnceMoreThenItIsFine() {
        val good = zip("a" to ByteArray(10))
        val p = info(good)
        installer(served(zip("a" to ByteArray(11)), good)).install(p, listOf("u1"))
        assertTrue(File(root, "packs/car_sh/a").isFile)
    }

    @Test fun theNextAddressIsTriedWhenOneFails() {
        val good = zip("a" to ByteArray(10))
        val p = info(good)
        val asked = ArrayList<String>()
        installer({ url, part, _, _, _ ->
            asked += url
            if (url == "u1") error("HTTP 404")
            part.parentFile?.mkdirs(); part.writeBytes(good); Updater.Fetched(good.size.toLong(), sha(good))
        }).install(p, listOf("u1", "u2"))
        assertEquals(listOf("u1", "u2"), asked)
        assertTrue(File(root, "packs/car_sh/a").isFile)
    }

    @Test fun zipSlipIsRefused() {
        for (bad in listOf("../evil.txt", "/abs/evil.txt", "ok/../../evil.txt")) {
            val z = zip("fine" to ByteArray(3), bad to ByteArray(3))
            val p = info(z)
            try { installer(served(z)).install(p, listOf("u")); fail(bad) } catch (e: PackInstaller.Failed) { assertTrue(e.message!!.contains("путь")) }
            assertFalse(File(root.parentFile, "evil.txt").exists())
            assertFalse(File(root, "packs/evil.txt").exists())
            assertEquals(PackInstaller.State.MISSING, installer(served(z)).state(p))
            // nothing half-made is left
            assertTrue(root.resolve("packs").listFiles { f -> f.name.startsWith(".tmp-") }.isNullOrEmpty())
        }
    }

    @Test fun moreThanTheCatalogSaysIsRefused() {
        val z = zip("big" to ByteArray(50_000))
        try { installer(served(z)).install(info(z, unpacked = 10_000), listOf("u")); fail() } catch (e: PackInstaller.Failed) { assertTrue(e.message!!.contains("больше")) }
        val many = zip("a" to ByteArray(1), "b" to ByteArray(1), "c" to ByteArray(1))
        try { installer(served(many)).install(info(many, files = 2), listOf("u")); fail() } catch (e: PackInstaller.Failed) { assertTrue(e.message!!.contains("файлов")) }
    }

    @Test fun stripDropsTheZipsOwnFolder() {
        val z = zip("car_sh/meta.json" to "{}".toByteArray(), "car_sh/car_000.webp" to ByteArray(4))
        installer(served(z)).install(info(z, strip = 1), listOf("u"))
        assertTrue(File(root, "packs/car_sh/meta.json").isFile)
        assertFalse(File(root, "packs/car_sh/car_sh").exists())
    }

    @Test fun aCutBetweenUnpackingAndSwapKeepsTheOldVersion() {
        val v1 = zip("v" to "1".toByteArray())
        val p1 = info(v1)
        installer(served(v1)).install(p1, listOf("u"))
        val v2 = zip("v" to "2".toByteArray())
        val p2 = info(v2)
        try { installer(served(v2), beforeSwap = { error("power cut") }).install(p2, listOf("u")); fail() } catch (_: PackInstaller.Failed) {}
        assertEquals("1", File(root, "packs/car_sh/v").readText())
        val inst = installer(served(v2))
        assertEquals(PackInstaller.State.OUTDATED, inst.state(p2))
        assertTrue(PackInstaller.present(p2, inst.target(p2)))
        inst.install(p2, listOf("u"))
        assertEquals("2", File(root, "packs/car_sh/v").readText())
        assertEquals(PackInstaller.State.INSTALLED, inst.state(p2))
    }

    @Test fun anInstallCutBetweenItsRenamesGetsTheOldCopyBack() {
        // what a cut right after «old aside» leaves: the old copy under .old-, the target gone
        val old = File(root, "packs/.old-car_sh").also { it.mkdirs() }
        File(old, "v").writeText("1")
        File(root, "packs/.dest-car_sh").writeText("packs/car_sh")
        installer(served(ByteArray(0))).recover()
        assertEquals("1", File(root, "packs/car_sh/v").readText())
        assertFalse(old.exists())
    }

    @Test fun anOldModelWithoutAMarkCountsAsInstalled() {
        val dir = File(root, "vosk-ru").also { File(it, "am").mkdirs() }
        val p = info(ByteArray(100), id = "vosk-ru", dir = "vosk-ru")
        val inst = installer(served(ByteArray(0)))
        assertEquals(PackInstaller.State.LEGACY, inst.state(p))
        assertTrue(PackInstaller.present(p, dir))
    }

    @Test fun aFilePackIsStoredAsTheFile() {
        val fw = ByteArray(2048) { (it % 13).toByte() }
        val p = info(fw, id = "usbscreen-fw", format = "file", dir = "packs/usbscreen-fw/usbscreen.bin")
        val inst = installer(served(fw))
        inst.install(p, listOf("u"))
        assertArrayEquals(fw, File(root, "packs/usbscreen-fw/usbscreen.bin").readBytes())
        assertEquals(PackInstaller.State.INSTALLED, inst.state(p))
        inst.remove(p)
        assertEquals(PackInstaller.State.MISSING, inst.state(p))
    }

    @Test fun tooLittleRoomStopsBeforeTheDownload() {
        val z = zip("a" to ByteArray(10))
        var fetched = false
        try {
            installer({ _, _, _, _, _ -> fetched = true; error("no") }, free = 1024).install(info(z, unpacked = 10), listOf("u")); fail()
        } catch (e: PackInstaller.Failed) { assertTrue(e.message!!.contains("места")) }
        assertFalse(fetched)
    }

    @Test fun oldPartsAndLeftoversAreCleanedButNeverAPack() {
        val z = zip("a" to ByteArray(10))
        val p = info(z)
        val inst = installer(served(z))
        inst.install(p, listOf("u"))
        val stale = File(root, "packs/.dl/x.part").also { it.parentFile.mkdirs(); it.writeBytes(ByteArray(5)); it.setLastModified(0) }
        val tmp = File(root, "packs/.tmp-car_gd").also { it.mkdirs() }
        inst.cleanup()
        assertFalse(stale.exists())
        assertFalse(tmp.exists())
        assertEquals(PackInstaller.State.INSTALLED, inst.state(p))
    }

    @Test fun aCutDownloadResumesAgainstALocalServer() {
        val z = zip("car_000.webp" to ByteArray(200 * 1024) { (it * 7).toByte() })
        val ss = ServerSocket(0, 10, java.net.InetAddress.getByName("127.0.0.1"))
        val ranges = java.util.Collections.synchronizedList(ArrayList<String?>())
        var cut = true
        val t = Thread {
            while (!ss.isClosed) {
                val c = runCatching { ss.accept() }.getOrNull() ?: break
                runCatching {
                    val inp = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    inp.readLine() ?: return@runCatching
                    var range: String? = null
                    while (true) { val h = inp.readLine() ?: break; if (h.isEmpty()) break; if (h.lowercase().startsWith("range:")) range = h.substringAfter(":").trim() }
                    ranges += range
                    val from = range?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
                    val body = z.copyOfRange(from, z.size)
                    val head = if (from > 0) "HTTP/1.1 206 Partial\r\nContent-Range: bytes $from-${z.size - 1}/${z.size}\r\n" else "HTTP/1.1 200 OK\r\n"
                    val out = c.getOutputStream()
                    out.write((head + "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                    if (cut) { cut = false; out.write(body, 0, body.size / 2) } else out.write(body)
                    out.flush()
                }
                runCatching { c.close() }
            }
        }
        t.isDaemon = true; t.start()
        try {
            val p = info(z)
            PackInstaller(root, 1, {}, { Long.MAX_VALUE }, { url, part, size, c, pr ->
                Updater.fetchResumable(url, part, size, c, pr, pause = {})
            }).install(p, listOf("http://127.0.0.1:${ss.localPort}/p.zip"))
            assertEquals(2, ranges.size)
            assertEquals(null, ranges[0])
            assertTrue(ranges[1]!!.startsWith("bytes="))
            assertEquals(200 * 1024L, File(root, "packs/car_sh/car_000.webp").length())
        } finally { ss.close() }
    }

    /** A server that sends more than the catalog's size is cut off at it: the flash never fills before the sha says no. */
    @Test fun aBiggerFileIsCutOffAtTheCatalogsSize() {
        val z = zip("car_000.webp" to ByteArray(32 * 1024) { (it * 3).toByte() })
        val body = z + ByteArray(4 * 1024 * 1024)
        val ss = ServerSocket(0, 10, java.net.InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            while (!ss.isClosed) {
                val c = runCatching { ss.accept() }.getOrNull() ?: break
                runCatching {
                    val inp = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    while (true) { val h = inp.readLine() ?: break; if (h.isEmpty()) break }
                    val out = c.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(body)
                    out.flush()
                }
                runCatching { c.close() }
            }
        }
        t.isDaemon = true; t.start()
        try {
            val p = info(z)
            val inst = PackInstaller(root, 1, {}, { Long.MAX_VALUE }, { url, part, size, c, pr ->
                Updater.fetchResumable(url, part, size, c, pr, pause = {})
            })
            try { inst.install(p, listOf("http://127.0.0.1:${ss.localPort}/p.zip")); fail() } catch (e: PackInstaller.Failed) {
                assertTrue(e.message, e.message!!.contains("больше"))
            }
            assertFalse("too big is not a part to go on from", inst.part(p).exists())
            assertEquals(PackInstaller.State.MISSING, inst.state(p))
        } finally { ss.close() }
    }

    @Test fun aVerifiedArchiveThatCouldNotBeUnpackedIsNotFetchedAgain() {
        val z = zip("meta.json" to "{}".toByteArray(), "car_000.webp" to ByteArray(5000) { 3 })
        val p = info(z)
        // the sha passed, then the flash ran out while unpacking
        val first = installer(served(z), beforeSwap = { throw java.io.IOException("write failed: ENOSPC (No space left on device)") })
        try { first.install(p, listOf("u")); fail() } catch (e: PackInstaller.Failed) { assertEquals("Мало места на устройстве", e.message) }
        assertEquals("kept for the retry", z.size.toLong(), first.part(p).length())
        assertEquals(PackInstaller.State.MISSING, first.state(p))
        // the retry with the real fetch: it finds the part whole and only hashes it. An address nothing answers on
        // proves no byte came from a network
        val again = PackInstaller(root, 120, {}, { Long.MAX_VALUE },
            { url, part, size, c, pr -> Updater.fetchResumable(url, part, size, c, pr, pause = {}) }, { 0L })
        again.install(p, listOf("http://127.0.0.1:9/not-here"))
        assertEquals(PackInstaller.State.INSTALLED, again.state(p))
        assertArrayEquals(ByteArray(5000) { 3 }, File(root, "packs/car_sh/car_000.webp").readBytes())
        assertFalse(again.part(p).exists())
    }

    @Test fun anArchiveWhoseContentIsRefusedIsNotKept() {
        val z = zip("../outside" to ByteArray(4))
        val p = info(z)
        val inst = installer(served(z))
        try { inst.install(p, listOf("u")); fail() } catch (e: PackInstaller.Refused) { assertTrue(e.message!!.contains("чужой путь")) }
        assertFalse(inst.part(p).exists())
        assertFalse(File(root, "outside").exists())
    }

    @Test fun aFailedDownloadSaysWhatKindOfFailureItWas() {
        val z = zip("a" to ByteArray(4))
        val p = info(z)
        val inst = installer({ _, _, _, _, _ -> throw java.net.UnknownHostException("github.com") })
        try { inst.install(p, listOf("u")); fail() } catch (e: PackInstaller.Failed) {
            assertEquals("Нет интернета", e.message)
            // the voice assistant reads the kind from the cause: «модель скачается, когда он появится»
            assertEquals(kg.forester.sg.data.Failure.Kind.NO_NETWORK, kg.forester.sg.data.Failure.kind(e))
        }
    }
}

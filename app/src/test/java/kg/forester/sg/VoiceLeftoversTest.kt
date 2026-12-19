package kg.forester.sg

import kg.forester.sg.service.VoiceModel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/addons2 review: the speech model now comes through the packs; what the voice's own downloader left goes. */
class VoiceLeftoversTest {
    private val root = File(System.getProperty("java.io.tmpdir"), "carpulse-a2r-" + System.nanoTime()).also { it.mkdirs() }

    @After fun clean() { root.deleteRecursively() }

    // --- the speech model: what the voice's own downloader left -----------------------------------------------------

    @Test fun theOldDownloadersLeftoversGoAtTheNextFetch() {
        val files = File(root, "files").apply { mkdirs() }
        val cache = File(root, "cache").apply { mkdirs() }
        File(files, "vosk-ru.part/am").mkdirs(); File(files, "vosk-ru.part/am/final.mdl").writeBytes(ByteArray(1000))
        File(cache, "vosk.zip").writeBytes(ByteArray(500))
        // a model in place is not touched, nor the other language's
        File(files, "vosk-en/am").mkdirs(); File(files, "vosk-en/am/final.mdl").writeBytes(ByteArray(10))
        File(files, "vosk-ru/conf").mkdirs()
        VoiceModel.RU.dropLeftovers(files, cache)
        assertFalse(File(files, "vosk-ru.part").exists())
        assertFalse(File(cache, "vosk.zip").exists())
        assertTrue(File(files, "vosk-ru/conf").isDirectory)
        assertTrue(File(files, "vosk-en/am/final.mdl").isFile)
        // nothing there: nothing happens
        VoiceModel.EN.dropLeftovers(files, cache)
        assertTrue(File(files, "vosk-en/am/final.mdl").isFile)
    }
}

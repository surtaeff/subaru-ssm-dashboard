package kg.forester.sg

import kg.forester.sg.data.Updater
import kg.forester.sg.packs.PackCatalog
import kg.forester.sg.packs.PackInstaller
import kg.forester.sg.service.VoiceModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The voice assistant's speech model is a pack: one catalog, one installer, and a model already there stays. */
class VoiceModelPackTest {
    private val assets = File(if (File("src/main/assets").isDirectory) "src/main/assets" else "app/src/main/assets")
    private val catalog = PackCatalog.parse(File(assets, PackCatalog.ASSET).readText())
    private val root = File(System.getProperty("java.io.tmpdir"), "carpulse-voice-" + System.nanoTime()).also { it.mkdirs() }

    @After fun clean() { root.deleteRecursively() }

    private fun sha(b: ByteArray) = Updater.hex(MessageDigest.getInstance("SHA-256").digest(b))

    @Test fun bothModelsAreInTheCatalogAsVoiceDescribesThem() {
        for (m in listOf(VoiceModel.RU, VoiceModel.EN)) {
            val p = catalog[m.pack]!!
            assertEquals(m.dir, p.dir)
            assertEquals(m.zip, p.file)
            assertEquals(m.urls, catalog.urls(p))
            assertEquals("voice_assistant", p.addon)
            assertEquals("voice_model", p.group)
            assertTrue(p.isZip)
            // the zip's own top folder ("vosk-model-small-ru-0.22/") goes, as Voice's own unzip did
            assertEquals(1, p.strip)
            // what the card says it downloads
            assertEquals(m.sizeMb.toDouble(), p.size / 1e6, 2.0)
            assertTrue(p.unpacked > p.size)
        }
    }

    @Test fun aModelAnOlderVersionUnpackedIsNotDownloadedAgain() {
        val p = catalog[VoiceModel.RU.pack]!!
        File(root, "vosk-ru/am").mkdirs(); File(root, "vosk-ru/am/final.mdl").writeBytes(ByteArray(8))
        File(root, "vosk-ru/conf").mkdirs()
        var fetched = 0
        val inst = PackInstaller(root, 1, {}, { Long.MAX_VALUE }, { _, _, _, _, _ -> fetched++; error("must not fetch") })
        assertEquals(PackInstaller.State.LEGACY, inst.state(p))
        assertTrue(PackInstaller.present(p, inst.target(p)))
        assertEquals(0, fetched)
    }

    @Test fun aFreshModelLandsWhereVoiceLooksForIt() {
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            listOf("vosk-model-small-ru-0.22/am/final.mdl", "vosk-model-small-ru-0.22/conf/model.conf").forEach { n ->
                z.putNextEntry(ZipEntry(n)); z.write(n.toByteArray()); z.closeEntry()
            }
        }
        val zip = bo.toByteArray()
        val real = catalog[VoiceModel.RU.pack]!!
        val p = real.copy(size = zip.size.toLong(), sha256 = sha(zip), unpacked = 200, files = 2)
        val inst = PackInstaller(root, 1, {}, { Long.MAX_VALUE }, { _, part, _, _, _ ->
            part.parentFile?.mkdirs(); part.writeBytes(zip); Updater.Fetched(zip.size.toLong(), sha(zip))
        })
        inst.install(p, real.urls)
        // Voice.modelReady: filesDir/vosk-ru/am or /conf
        assertTrue(File(root, "vosk-ru/am/final.mdl").isFile)
        assertTrue(File(root, "vosk-ru/conf/model.conf").isFile)
        assertFalse(File(root, "vosk-ru/vosk-model-small-ru-0.22").exists())
        assertEquals(PackInstaller.State.INSTALLED, inst.state(p))
    }

    @Test fun voiceNoLongerFetchesByItself() {
        val src = File(if (File("src/main").isDirectory) "src/main" else "app/src/main", "java/kg/forester/sg/service/Voice.kt").readText()
        assertTrue(src.contains("PackManager.await(ctx, spec.pack"))
        assertFalse(src.contains("openConnection"))
        assertFalse(src.contains("ZipInputStream"))
    }
}

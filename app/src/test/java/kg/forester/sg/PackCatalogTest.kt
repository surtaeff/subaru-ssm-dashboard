package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.data.Updater
import kg.forester.sg.packs.AutoPacks
import kg.forester.sg.packs.PackCatalog
import kg.forester.sg.ui.CAR3D_UNKNOWN
import kg.forester.sg.ui.CarModels3d
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * Test 10: the catalog the APK carries (tools/packs/build_packs.py) reads, names real add-ons, covers every downloadable
 * body, and still describes packs-src: a merge that changed a model without rebuilding the catalog fails here.
 */
class PackCatalogTest {
    private val app = if (File("src/main/assets").isDirectory) File(".") else File("app")
    private val assets = File(app, "src/main/assets")
    private val src = File(app, "../packs-src")
    private val catalog = PackCatalog.parse(File(assets, PackCatalog.ASSET).readText())

    private fun sha(b: ByteArray) = Updater.hex(MessageDigest.getInstance("SHA-256").digest(b))

    /** build_packs.py's tree_digest: sha256 over "path\0sha256(file)\n", sorted by path, hidden files left out. */
    private fun tree(root: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        root.walkTopDown().onEnter { it == root || !it.name.startsWith(".") }
            .filter { it.isFile && !it.name.startsWith(".") }
            .map { it.relativeTo(root).invariantSeparatorsPath to it }
            .sortedBy { it.first }
            .forEach { (rel, f) -> md.update((rel + "\u0000" + sha(f.readBytes()) + "\n").toByteArray(Charsets.UTF_8)) }
        return Updater.hex(md.digest())
    }

    @Test fun theCatalogReadsAndEachEntryIsSound() {
        assertTrue(catalog.packs.isNotEmpty())
        assertEquals(catalog.packs.size, catalog.packs.map { it.id }.toSet().size)
        assertTrue(catalog.base.startsWith("https://github.com/surtaeff/subaru-ssm-dashboard/releases/download/"))
        catalog.packs.forEach { p ->
            assertTrue(p.id, Regex("[0-9a-f]{64}").matches(p.sha256))
            assertTrue(p.id, p.size > 0 && p.unpacked > 0 && p.files > 0)
            assertNotNull(p.id, AddonCatalog.registry[p.addon])
            assertTrue(p.id, p.group in AddonCatalog.registry[p.addon]!!.packGroups)
            if (p.urls.isEmpty()) {
                // ours, on the «packs» release: a new build is a new name, so an older APK's file is never replaced
                assertTrue(p.id, p.file.startsWith(p.id + "-" + p.sha256.take(12)))
                assertEquals("packs/" + p.id, p.dir)
                catalog.urls(p).forEach { assertTrue(it, it.startsWith("https://github.com/")) }
            } else {
                // hosted elsewhere (tools/packs/external.json): our GitHub copy first, every address https
                assertTrue(p.id, p.urls.first().startsWith("https://github.com/surtaeff/subaru-ssm-dashboard/releases/download/"))
                p.urls.forEach { assertTrue(it, it.startsWith("https://")) }
            }
        }
    }

    @Test fun everyBodyButTheBuiltInOnesIsAPack() {
        val ids = catalog.packs.map { it.id }.toSet()
        CarModels3d.map { it.first }.filter { it != "SG" && it != CAR3D_UNKNOWN }.forEach { m ->
            assertTrue(m, AutoPacks.bodyPack(m) in ids)
            // the chooser's picture of a body not downloaded yet
            assertTrue(m, File(assets, "car_thumbs/${AutoPacks.bodyPack(m)}.webp").isFile)
        }
        // the SG5 and the stand-in stay in the APK, never in a pack
        assertFalse("car" in ids)
        assertFalse("car_gt3r" in ids)
        assertTrue(File(assets, "car/meta.json").isFile)
        assertTrue(File(assets, "car_gt3r/meta.json").isFile)
        // and a body that moved is not in the APK too
        ids.filter { it.startsWith("car_") }.forEach { assertFalse(it, File(assets, it).exists()) }
    }

    @Test fun theCatalogDescribesPacksSrc() {
        assertTrue("packs-src next to app/", src.isDirectory)
        val built = catalog.packs.filter { it.group in setOf("body", "engine", "boards3d") }
        built.forEach { p ->
            val root = File(src, p.asset)
            assertTrue(p.id, root.isDirectory)
            assertTrue(p.id, File(root, p.probe).isFile)
            assertEquals("${p.id}: packs-src changed, run tools/packs/build_packs.py", p.tree, tree(root))
        }
        // nothing in packs-src that no pack carries
        assertEquals(built.map { it.asset }.toSet(), src.list()!!.filterNot { it.startsWith(".") }.toSet())
    }

    @Test fun theBoardsTopViewsStayInTheApk() {
        // the wiring diagrams draw on them whether the 3D views are downloaded or not
        val tops = File(assets, "boards3d").listFiles()!!.filter { File(it, "top.webp").isFile }
        assertTrue(tops.isNotEmpty())
        tops.forEach { assertTrue(it.name, File(it, "top.json").isFile) }
    }

    /** The colour screens' images are packs: one per file build-bin.sh/build-big.sh write, each the file as it is. */
    @Test fun everyScreenImageIsAPackOfThatExactFile() {
        val bin = File(app, "../hardware/usbscreen/bin")
        val fw = catalog.packs.filter { it.group == "usbscreen_fw" }
        val files = bin.listFiles { f -> f.name.endsWith(".bin") }!!.map { it.name }.toSet()
        assertEquals(files, fw.map { it.asset.removePrefix("usbscreen/bin/") }.toSet())
        fw.forEach { p ->
            val b = File(app, "../hardware/" + p.asset).readBytes()
            assertEquals("${p.id}: the firmware changed, run tools/packs/build_packs.py", p.sha256, sha(b))
            assertEquals(p.id, b.size.toLong(), p.size)
            assertEquals(p.id, "file", p.format)
            assertEquals(p.id, "usb_screen", p.addon)
        }
        // every board the app knows has its image(s), under the id the flasher asks for
        kg.forester.sg.data.ScreenModel.entries.forEach { m ->
            kg.forester.sg.packs.UsbFirmware.packIds(m).forEach { assertTrue(it, catalog[it] != null) }
            assertEquals(m.asset, catalog[kg.forester.sg.packs.UsbFirmware.packId(m)]!!.asset)
            m.assetPre3?.let { assertEquals(it, catalog[kg.forester.sg.packs.UsbFirmware.packId(m, true)]!!.asset) }
        }
    }

    /** …and they leave the APK, unless the packs are built in. */
    @Test fun theScreenImagesAreLeftOutOfTheApk() {
        val gradle = File(app, "build.gradle.kts").readText()
        assertTrue(gradle.contains("if (bundlePacks) \"\" else \":<file>usbscreen-*\""))
        assertTrue(File(app, "../hardware/usbscreen/bin").listFiles()!!.filter { it.name.endsWith(".bin") }.all { it.name.startsWith("usbscreen-") })
        // and nothing else in the assets would match the pattern
        val hw = File(app, "../hardware")
        assertEquals(emptyList<String>(), hw.walkTopDown().filter { it.isFile && it.name.startsWith("usbscreen-") && it.parentFile.name != "bin" && !it.path.contains("/build/") }.map { it.path }.toList())
    }
}

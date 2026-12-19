package kg.forester.sg

import kg.forester.sg.packs.AutoPacks
import kg.forester.sg.packs.PackFs
import kg.forester.sg.ui.AddonLoad
import kg.forester.sg.ui.CAR3D_UNKNOWN
import kg.forester.sg.ui.CarModels3d
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Test 18 and 12: what the app fetches by itself, and where a pack is read from. */
class AutoPacksTest {
    private val MB = 1024L * 1024

    @Test fun theBodyThatIsNeededAndMissingIsFetched() {
        assertTrue(AutoPacks.due(addonOn = true, present = false, size = 4 * MB, byUser = false, failures = 0, lastFailMs = 0, now = 1_000_000))
    }

    @Test fun nothingWhileTheAddonIsOffOrThePackIsThere() {
        assertFalse(AutoPacks.due(false, false, 4 * MB, false, 0, 0, 1_000_000))
        assertFalse(AutoPacks.due(false, false, 4 * MB, true, 0, 0, 1_000_000))
        assertFalse(AutoPacks.due(true, true, 4 * MB, false, 0, 0, 1_000_000))
    }

    @Test fun bigPacksOnlyByHand() {
        assertFalse(AutoPacks.due(true, false, 41 * MB, false, 0, 0, 1_000_000))
        assertTrue(AutoPacks.due(true, false, 41 * MB, true, 0, 0, 1_000_000))
        assertTrue(AutoPacks.due(true, false, AutoPacks.AUTO_MAX, false, 0, 0, 1_000_000))
    }

    @Test fun pausesAfterFailures() {
        assertEquals(0L, AutoPacks.backoffMs(0))
        assertEquals(60_000L, AutoPacks.backoffMs(1))
        assertEquals(5 * 60_000L, AutoPacks.backoffMs(2))
        assertEquals(30 * 60_000L, AutoPacks.backoffMs(3))
        assertEquals(2 * 3600_000L, AutoPacks.backoffMs(9))
        val failedAt = 10_000_000L
        assertFalse(AutoPacks.due(true, false, MB, false, 1, failedAt, failedAt + 59_000))
        assertTrue(AutoPacks.due(true, false, MB, false, 1, failedAt, failedAt + 60_000))
        assertFalse(AutoPacks.due(true, false, MB, false, 3, failedAt, failedAt + 20 * 60_000))
        // the driver's «Скачать» does not wait
        assertTrue(AutoPacks.due(true, false, MB, true, 3, failedAt, failedAt + 1))
    }

    @Test fun everyBodyButTheTwoBuiltInHasAPack() {
        assertNull(AutoPacks.bodyPack("SG"))
        assertNull(AutoPacks.bodyPack(CAR3D_UNKNOWN))
        assertNull(AutoPacks.bodyPack("nonsense"))
        assertEquals("car_sh", AutoPacks.bodyPack("SH"))
        assertEquals("car_22b", AutoPacks.bodyPack("22B"))
        CarModels3d.map { it.first }.filter { it != "SG" && it != CAR3D_UNKNOWN }.forEach { id ->
            assertEquals("car_" + id.lowercase(), AutoPacks.bodyPack(id))
        }
    }

    @Test fun theDownloadedCopyWinsThenTheAssetsThenNothing() {
        val f = File("/data/user/0/kg.forester.sg/files/packs/car_sh")
        assertEquals(f.absolutePath, PackFs.resolve(f, true, "car_sh"))
        assertEquals(f.absolutePath, PackFs.resolve(f, false, "car_sh"))
        assertEquals("car_sh", PackFs.resolve(null, true, "car_sh"))
        assertNull(PackFs.resolve(null, false, "car_sh"))
        assertTrue(PackFs.isFile(f.absolutePath))
        assertFalse(PackFs.isFile("car_sh"))
    }

    @Test fun theLoadMeter() {
        assertEquals(0, AddonLoad.of(0))
        assertEquals(0, AddonLoad.of(5))
        assertEquals(1, AddonLoad.of(6))
        assertEquals(2, AddonLoad.of(12))
        // everything on is the top level, the standard set the middle one
        val reg = kg.forester.sg.addons.AddonCatalog.registry
        assertEquals(2, AddonLoad.of(reg.all.sumOf { it.weight }))
        val std = reg.profile(kg.forester.sg.addons.AddonProfile.STANDARD)
        assertEquals(1, AddonLoad.of(reg.all.filter { it.id in std }.sumOf { it.weight }))
    }

    /** One network callback per service start, given back with the service: the app may hold 100 in all. */
    @Test fun theNetworkCallbackIsGivenBack() {
        val src = java.io.File("src/main/java/kg/forester/sg/packs/AutoPacks.kt").readText()
        assertEquals(1, Regex("""registerNetworkCallback\(""").findAll(src).count { !src.substring(maxOf(0, it.range.first - 2), it.range.first).endsWith("un") })
        assertTrue(src.contains("invokeOnCompletion { runCatching { cm.unregisterNetworkCallback(cb) } }"))
    }
}

package kg.forester.sg

import kg.forester.sg.data.ScreenModel
import kg.forester.sg.packs.AutoPacks
import kg.forester.sg.packs.PackInstaller.State
import kg.forester.sg.packs.PackManager
import kg.forester.sg.packs.UsbFirmware
import kg.forester.sg.packs.UsbFirmware.Status
import kg.forester.sg.ui.FirmwareStepText
import kg.forester.sg.ui.FirmwareStepText.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/addons2 review: the screen firmware after an app update, and the firmware step with no network or a queue. */
class FirmwarePackReviewTest {
    // --- an app update that brings new screen firmware ------------------------------------------------------------

    @Test fun anOlderVersionsFirmwareIsOutdatedNotDamaged() {
        val img = ByteArray(0x10000) { (it * 3).toByte() }
        val newSha = UsbFirmware.sha256(ByteArray(0x10000) { (it * 5).toByte() })
        // the copy the last version fetched: whole, its mark's sha is the old catalog's
        assertEquals(Status.OUTDATED, UsbFirmware.status(img, newSha, outdated = true))
        // still never flashed: only READY is
        assertFalse(UsbFirmware.status(img, newSha, outdated = true) == Status.READY)
        // this version's bytes under an old mark: they are what the catalog says
        assertEquals(Status.READY, UsbFirmware.status(img, UsbFirmware.sha256(img), outdated = true))
        assertEquals(Status.DAMAGED, UsbFirmware.status(img, newSha, outdated = false))
    }

    @Test fun theStepOffersTheNewFirmwareInsteadOfCallingTheOldOneDamaged() {
        FirmwareStepText.of(listOf(Status.OUTDATED), null, null).let {
            assertEquals(Look.TODO, it.look)
            assertEquals("Обновить", it.action)
            assertFalse(it.sub.contains("повреждён"))
        }
        // a damaged image beside an outdated one: the damage is what is said
        assertEquals("Скачать заново", FirmwareStepText.of(listOf(Status.OUTDATED, Status.DAMAGED), null, null).action)
    }

    @Test fun anOutdatedFirmwareIsFetchedAheadButAnOlderBodyIsKept() {
        // before the review AutoPacks took PackManager.usable (any version present) for every pack: an outdated image
        // was never fetched ahead, so the first flash after an update needed the internet
        assertFalse(AutoPacks.present(UsbFirmware.GROUP, State.OUTDATED, bundled = false))
        assertFalse(AutoPacks.present(UsbFirmware.GROUP, State.OUTDATED, bundled = true))
        assertFalse(AutoPacks.present(UsbFirmware.GROUP, State.MISSING, bundled = false))
        assertTrue(AutoPacks.present(UsbFirmware.GROUP, State.MISSING, bundled = true))
        assertTrue(AutoPacks.present(UsbFirmware.GROUP, State.INSTALLED, bundled = false))
        // bodies, engines, the speech model: any version works and stays
        assertTrue(AutoPacks.present("body", State.OUTDATED, bundled = false))
        assertTrue(AutoPacks.present("voice_model", State.LEGACY, bundled = false))
        assertFalse(AutoPacks.present("body", State.MISSING, bundled = false))
        assertTrue(AutoPacks.present("body", State.MISSING, bundled = true))
        // «Обновить» on an older body (PackLine): before the review want() found it present and fetched nothing
        assertFalse(AutoPacks.present("body", State.OUTDATED, bundled = false, byUser = true))
        assertTrue(AutoPacks.present("body", State.INSTALLED, bundled = false, byUser = true))
        assertTrue(AutoPacks.present("voice_model", State.LEGACY, bundled = false, byUser = true))
        assertTrue(AutoPacks.due(addonOn = true, present = AutoPacks.present("body", State.OUTDATED, false, byUser = true), size = 30L shl 20,
            byUser = true, failures = 0, lastFailMs = 0, now = 1))
        // the group the firmware packs carry in the catalog
        assertEquals(UsbFirmware.GROUP, kg.forester.sg.packs.PackCatalog.parse(catalogJson())[UsbFirmware.packId(ScreenModel.WS_AMOLED_18)]!!.group)
    }

    // --- the firmware step with no network, or behind another pack --------------------------------------------------

    @Test fun aFetchWithoutNetworkSaysItWaitsForIt() {
        FirmwareStepText.of(listOf(Status.MISSING), 0, null, offline = true).let {
            assertEquals(Look.WORKING, it.look)
            assertTrue(it.sub, it.sub.startsWith("Жду сеть"))
            assertFalse(it.sub.contains("Скачиваю"))
            assertEquals("Остановить", it.action)
        }
        assertTrue(FirmwareStepText.of(listOf(Status.MISSING), 37, null, offline = true).sub.contains("37 %"))
        assertTrue(FirmwareStepText.of(listOf(Status.MISSING), 0, null, queued = true).sub.startsWith("Жду очереди"))
        // a network there: the percent as before
        assertEquals("Скачиваю: 0 %", FirmwareStepText.of(listOf(Status.MISSING), 0, null).sub)
        // nothing being fetched: offline changes nothing
        assertEquals(Look.READY, FirmwareStepText.of(listOf(Status.READY), null, null, offline = true).look)
    }

    @Test fun aQueuedFetchOfAPackFetchedMeanwhileFetchesNothing() {
        assertFalse(PackManager.fetchDue(State.INSTALLED))
        assertTrue(PackManager.fetchDue(State.MISSING))
        assertTrue(PackManager.fetchDue(State.OUTDATED))
        assertTrue(PackManager.fetchDue(State.LEGACY))
    }

    private fun catalogJson(): String =
        File(if (File("src/main/assets").isDirectory) "src/main/assets" else "app/src/main/assets", "packs/catalog.json").readText()
}

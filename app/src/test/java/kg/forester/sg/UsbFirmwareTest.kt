package kg.forester.sg

import kg.forester.sg.data.ScreenModel
import kg.forester.sg.packs.AutoPacks
import kg.forester.sg.packs.UsbFirmware
import kg.forester.sg.packs.UsbFirmware.Status
import kg.forester.sg.ui.FirmwareStepText
import kg.forester.sg.ui.FirmwareStepText.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The colour screen's firmware as a pack: what the flasher takes, what it refuses, what its step says. */
class UsbFirmwareTest {
    private val img = ByteArray(0x10000) { (it * 7).toByte() }
    private val sha = UsbFirmware.sha256(img)

    @Test fun onlyTheCatalogsBytesAreReady() {
        assertEquals(Status.READY, UsbFirmware.status(img, sha))
        assertEquals(Status.READY, UsbFirmware.status(img, sha.uppercase()))
        assertEquals(Status.MISSING, UsbFirmware.status(null, sha))
        // one byte off (a flash card that went bad, a cut copy): never written to a board
        assertEquals(Status.DAMAGED, UsbFirmware.status(img.copyOf().also { it[100] = (it[100] + 1).toByte() }, sha))
        assertEquals(Status.DAMAGED, UsbFirmware.status(img.copyOf(img.size - 1), sha))
        // a catalog without a sha vouches for nothing
        assertEquals(Status.DAMAGED, UsbFirmware.status(img, ""))
    }

    @Test fun eachBoardAsksForItsOwnImages() {
        assertEquals(listOf("usbfw_ws_amoled_18"), UsbFirmware.packIds(ScreenModel.WS_AMOLED_18))
        assertEquals(listOf("usbfw_ws_p4_7b", "usbfw_ws_p4_7b_pre3"), UsbFirmware.packIds(ScreenModel.WS_P4_7B))
        ScreenModel.entries.forEach { m -> assertEquals(m.id, if (m.twoRevs) 2 else 1, UsbFirmware.packIds(m).size) }
    }

    @Test fun theChosenBoardsFirmwareIsFetchedAheadOnce() {
        assertEquals(listOf("usbfw_ws_amoled_18"), AutoPacks.firmwareFor(listOf("ws_amoled_18", "ws_amoled_18", "", "no_such_board")))
        assertEquals(emptyList<String>(), AutoPacks.firmwareFor(listOf("")))
        assertEquals(listOf("usbfw_ws_p4_101", "usbfw_ws_p4_101_pre3"), AutoPacks.firmwareFor(listOf("ws_p4_101")))
        // half a megabyte each: always under the limit of what is fetched without asking
        val cat = kg.forester.sg.packs.PackCatalog.parse(File(if (File("src/main/assets").isDirectory) "src/main/assets" else "app/src/main/assets", "packs/catalog.json").readText())
        cat.packs.filter { it.group == "usbscreen_fw" }.forEach { assertTrue(it.id, it.size < AutoPacks.AUTO_MAX) }
    }

    @Test fun theStepSaysWhatToDo() {
        FirmwareStepText.of(listOf(Status.MISSING), null, null).let { assertEquals(Look.TODO, it.look); assertEquals("Скачать", it.action) }
        FirmwareStepText.of(listOf(Status.MISSING), 42, null).let { assertEquals(Look.WORKING, it.look); assertEquals("Скачиваю: 42 %", it.sub); assertEquals("Остановить", it.action) }
        FirmwareStepText.of(listOf(Status.MISSING), null, "Сервер отказал, попробуйте позже").let {
            assertEquals(Look.PROBLEM, it.look); assertEquals("Сервер отказал, попробуйте позже", it.sub); assertEquals("Повторить", it.action)
        }
        FirmwareStepText.of(listOf(Status.READY, Status.DAMAGED), null, null).let { assertEquals(Look.PROBLEM, it.look); assertEquals("Скачать заново", it.action) }
        FirmwareStepText.of(listOf(Status.READY, Status.READY), null, null).let { assertEquals(Look.READY, it.look); assertNull(it.action) }
        // ready wins over an old failure of a fetch that later went through
        assertEquals(Look.READY, FirmwareStepText.of(listOf(Status.READY), null, "Нет интернета").look)
        assertEquals(Look.WORKING, FirmwareStepText.of(null, null, null).look)
    }

    /** The flasher writes the pack's checked bytes, never the APK's asset or an unchecked file. */
    @Test fun theFlasherOnlyTakesAVerifiedImage() {
        val src = File(if (File("src/main").isDirectory) "src/main" else "app/src/main", "java/kg/forester/sg/flash/EspFlasher.kt").readText()
        assertTrue(src.contains("UsbFirmware.verified(ctx, model)"))
        assertFalse(src.contains("assets.open(model.asset)"))
        val ui = File(if (File("src/main").isDirectory) "src/main" else "app/src/main", "java/kg/forester/sg/ui/UsbScreenUi.kt").readText()
        assertFalse(ui.contains("assets.open(m.asset)"))
        assertTrue(ui.contains("enabled = m != null && !working && fwReady"))
    }
}

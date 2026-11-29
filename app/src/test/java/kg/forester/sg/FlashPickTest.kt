package kg.forester.sg

import kg.forester.sg.flash.FirmwareFlasher
import kg.forester.sg.flash.FirmwareFlasher.Cand
import kg.forester.sg.flash.FlashTimeout
import kg.forester.sg.flash.Heard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Which USB device the SensorBox update goes to, and what it says when it can't (Kubekov, DFX7LT6J, CH340 everywhere). */
class FlashPickTest {
    private val nano = Cand("/dev/bus/usb/003/010", arduino = false)
    private val kkl = Cand("/dev/bus/usb/003/009", arduino = false)

    private val none = emptySet<String>()

    @Test fun aNanoTheEcuLoopOpenedAsACableIsStillTheBoardWhenNoEcuAnsweredOnIt() {
        assertEquals(nano.name, FirmwareFlasher.chooseBoard(listOf(nano), null, ecu = nano.name, ecuAnswered = none).name)
    }

    @Test fun theCableAnEcuAnsweredOnIsNeverFlashed() {
        assertEquals(nano.name, FirmwareFlasher.chooseBoard(listOf(kkl, nano), null, ecu = kkl.name, ecuAnswered = setOf(kkl.name)).name)
        val only = FirmwareFlasher.chooseBoard(listOf(kkl), null, ecu = kkl.name, ecuAnswered = setOf(kkl.name))
        assertNull(only.name)
        assertTrue(only.why!!, only.why!!.contains("кабель ЭБУ"))
    }

    @Test fun theCableStaysOutWithTheIgnitionOff() {
        // the ECU answered on the cable earlier in this run and is silent now: still the cable, not a board
        assertEquals(nano.name, FirmwareFlasher.chooseBoard(listOf(kkl, nano), null, ecu = kkl.name, ecuAnswered = setOf(kkl.name)).name)
        // the ECU loop closed it meanwhile: the same
        assertEquals(nano.name, FirmwareFlasher.chooseBoard(listOf(kkl, nano), null, ecu = null, ecuAnswered = setOf(kkl.name)).name)
        val only = FirmwareFlasher.chooseBoard(listOf(kkl), null, ecu = null, ecuAnswered = setOf(kkl.name))
        assertNull(only.name)
    }

    @Test fun theEcuLoopsDeviceComesLast() {
        // nothing ever answered: the device the ECU loop has open is taken only when it is the only one
        assertEquals(nano.name, FirmwareFlasher.chooseBoard(listOf(kkl, nano), null, ecu = kkl.name, ecuAnswered = none).name)
        assertEquals(kkl.name, FirmwareFlasher.chooseBoard(listOf(kkl), null, ecu = kkl.name, ecuAnswered = none).name)
    }

    @Test fun twoLikeChipsNeitherTheEcuLoopsIsAsked() {
        val c = FirmwareFlasher.chooseBoard(listOf(kkl, nano), null, ecu = null, ecuAnswered = none)
        assertNull(c.name)
        assertTrue(c.why!!, c.why!!.contains("несколько"))
        assertEquals(nano.name, FirmwareFlasher.chooseBoard(listOf(kkl, nano), nano.name, ecu = kkl.name, ecuAnswered = none).name)
        val uno = Cand("/dev/bus/usb/003/011", arduino = true)
        assertEquals(uno.name, FirmwareFlasher.chooseBoard(listOf(kkl, uno), null, null, none).name)
        val third = Cand("/dev/bus/usb/003/012", arduino = false)
        assertNull(FirmwareFlasher.chooseBoard(listOf(kkl, nano, third), null, ecu = kkl.name, ecuAnswered = none).name)
    }

    @Test fun nothingThereSaysSo() {
        val c = FirmwareFlasher.chooseBoard(emptyList(), null, null, none)
        assertNull(c.name)
        assertTrue(c.why!!.startsWith("Плата не найдена"))
    }

    @Test fun aKLineCableGivesBackWhatItWasSent() {
        assertTrue(Heard.echoOf(byteArrayOf(0x30, 0x20, 0x30, 0x20), byteArrayOf(0x30, 0x20, 0x30)))
        assertFalse(Heard.echoOf(byteArrayOf(0x30, 0x20), byteArrayOf(0x14, 0x10)))
        assertFalse(Heard.echoOf(byteArrayOf(0x30, 0x20), byteArrayOf()))
        val h = Heard()
        h.went(byteArrayOf(0x30, 0x20)); h.came(byteArrayOf(0x30)); h.came(byteArrayOf(0x20))
        assertTrue(h.echo())
        assertTrue(h.toString(), h.toString().startsWith("heard 2 bytes: 30 20"))
    }

    @Test fun theUsbLibrarysWordsBecomeTheAppsOwn() {
        assertTrue(FirmwareFlasher.failureText(IOException("Could not claim data interface")).startsWith("Порт платы занят"))
        assertTrue(FirmwareFlasher.failureText(IOException("java.io.IOException: USB get_status request failed")).startsWith("Плата не отвечает по USB"))
        assertTrue(FirmwareFlasher.failureText(IOException("Error setting baud rate: #1)")).startsWith("Плата не отвечает по USB"))
        assertTrue(FirmwareFlasher.failureText(FlashTimeout()).startsWith("Плата перестала отвечать"))
        // the app's own words stay as they are
        assertEquals("Нет доступа к USB-устройству", FirmwareFlasher.failureText(IllegalStateException("Нет доступа к USB-устройству")))
        assertEquals("Прошить не вышло", FirmwareFlasher.failureText(RuntimeException("boom")))
    }
}

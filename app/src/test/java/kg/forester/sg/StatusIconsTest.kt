package kg.forester.sg

import kg.forester.sg.data.MobileSignal
import kg.forester.sg.ui.headerPlan
import kg.forester.sg.ui.mobileIconDp
import kg.forester.sg.ui.topShortcutDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StatusIconsTest {
    @Test fun theGenerationByTheServingCellsRadio() {
        assertEquals("5G", MobileSignal.genOf("CellSignalStrengthNr"))
        assertEquals("4G", MobileSignal.genOf("CellSignalStrengthLte"))
        assertEquals("3G", MobileSignal.genOf("CellSignalStrengthWcdma"))
        assertEquals("3G", MobileSignal.genOf("CellSignalStrengthTdscdma"))
        assertEquals("2G", MobileSignal.genOf("CellSignalStrengthGsm"))
        assertNull(MobileSignal.genOf("CellSignalStrengthCdma"))
        assertNull(MobileSignal.genOf(null))
    }

    /** The header counts the driver's icons like its buttons: the top values give way, not the clock or the exit. */
    @Test fun theHeaderMakesRoomForTheIcons() {
        val plain = headerPlan(1280f, 64f, 18f, 14f, logo = false, demo = false, status = false, valuesWanted = 3)
        val extra = mobileIconDp(22f) + 2 * topShortcutDp(64f)
        val withIcons = headerPlan(1280f, 64f, 18f, 14f, logo = false, demo = false, status = false, valuesWanted = 3, extraDp = extra)
        assertEquals(plain.mandatoryDp + extra, withIcons.mandatoryDp, 0.01f)
        assertTrue(withIcons.values <= plain.values)
        assertTrue(withIcons.sumDp <= 1280f + 0.01f)
        // nothing asked: the plan is as before
        assertEquals(plain, headerPlan(1280f, 64f, 18f, 14f, logo = false, demo = false, status = false, valuesWanted = 3, extraDp = 0f))
    }

    /** No permission is asked for the icon: the network type proper would need READ_PHONE_STATE. */
    @Test fun aModemIsFoundByAnySign() {
        val none = android.telephony.TelephonyManager.PHONE_TYPE_NONE
        val unknown = android.telephony.TelephonyManager.SIM_STATE_UNKNOWN
        val absent = android.telephony.TelephonyManager.SIM_STATE_ABSENT
        // Maxim's K2401: no telephony feature, nothing from the SIM, a Fibocom MG661 on USB and a CH340 cable beside it
        assertEquals("USB-модем Fibocom", MobileSignal.detectOf(false, none, unknown, false, listOf(0x1A86 to 0x7523, 0x2CB7 to 0x0A0B)))
        // the same modem before its mode switch
        assertEquals("USB-модем Unisoc", MobileSignal.detectOf(false, none, unknown, false, listOf(0x1782 to 0x4D30)))
        assertEquals("модем устройства", MobileSignal.detectOf(true, none, unknown, false, emptyList()))
        assertEquals("модем устройства", MobileSignal.detectOf(false, android.telephony.TelephonyManager.PHONE_TYPE_GSM, unknown, false, emptyList()))
        assertEquals("SIM-карта", MobileSignal.detectOf(false, none, android.telephony.TelephonyManager.SIM_STATE_READY, false, emptyList()))
        assertEquals("мобильная сеть", MobileSignal.detectOf(false, none, absent, true, emptyList()))
        assertNull(MobileSignal.detectOf(false, none, absent, false, listOf(0x1A86 to 0x7523)))
        // a u-blox GPS receiver is no modem; a u-blox LTE module is
        assertNull(MobileSignal.detectOf(false, none, unknown, false, listOf(0x1546 to 0x01A7)))
        assertEquals("USB-модем u-blox", MobileSignal.detectOf(false, none, unknown, false, listOf(0x1546 to 0x1141)))
    }

    @Test fun theIconSaysWhatIsKnown() {
        val g = MobileSignal::glyphOf
        assertEquals(MobileSignal.Glyph.BARS, g(MobileSignal.State(level = 3, sim = true)))
        // a USB modem: no level, no SIM state, only its network up
        assertEquals(MobileSignal.Glyph.NETWORK, g(MobileSignal.State(cell = true)))
        assertEquals(MobileSignal.Glyph.NETWORK, g(MobileSignal.State(sim = true, data = true, cell = true)))
        assertEquals(MobileSignal.Glyph.NO_SERVICE, g(MobileSignal.State(level = 0, sim = true)))
        assertEquals(MobileSignal.Glyph.NO_SERVICE, g(MobileSignal.State(sim = true)))
        assertEquals(MobileSignal.Glyph.NONE, g(MobileSignal.State()))
        // a level without a SIM or a network (emergency calls only) is no service of ours
        assertEquals(MobileSignal.Glyph.NONE, g(MobileSignal.State(level = 2)))
    }

    @Test fun noPhonePermission() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(!manifest.contains("READ_PHONE_STATE"))
        assertTrue(manifest.contains("ACCESS_NETWORK_STATE"))
    }
}

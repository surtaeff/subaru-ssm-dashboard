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
    @Test fun noPhonePermission() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(!manifest.contains("READ_PHONE_STATE"))
        assertTrue(manifest.contains("ACCESS_NETWORK_STATE"))
    }
}

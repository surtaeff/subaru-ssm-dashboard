package kg.forester.sg

import kg.forester.sg.data.WifiPick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Wi-Fi network of an ELM327 among several (a phone with a wireless Android Auto dongle has two). */
class Beta29WifiTest {
    @Test fun theAdaptersOwnNetworkIsPicked() {
        val dongle = listOf("fe80::1c2b" to 64, "192.168.50.24" to 24)
        val elm = listOf("192.168.0.11" to 24)
        assertEquals(1, WifiPick.index("192.168.0.10", listOf(dongle, elm)))
        assertEquals(0, WifiPick.index("192.168.0.10", listOf(elm, dongle)))
        assertEquals(-1, WifiPick.index("192.168.0.10", listOf(dongle)))
        assertEquals(-1, WifiPick.index("192.168.0.10", emptyList()))
    }

    @Test fun thePrefixCounts() {
        assertTrue(WifiPick.sameNet("192.168.0.10", "192.168.3.7", 16))
        assertFalse(WifiPick.sameNet("192.168.0.10", "192.168.3.7", 24))
        assertTrue(WifiPick.sameNet("192.168.0.10", "192.168.0.10", 32))
    }

    @Test fun whatIsNoAddressMatchesNothing() {
        assertFalse(WifiPick.sameNet("obd.local", "192.168.0.11", 24))
        assertFalse(WifiPick.sameNet("192.168.0", "192.168.0.11", 24))
        assertFalse(WifiPick.sameNet("192.168.0.300", "192.168.0.11", 24))
        assertFalse(WifiPick.sameNet("192.168.0.10", "192.168.0.11", 0))
    }
}

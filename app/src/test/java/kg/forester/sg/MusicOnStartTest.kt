package kg.forester.sg

import kg.forester.sg.service.MusicOnStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicOnStartTest {
    // DFX7LT6J (beta12, 2026-11-20): «music on start (start): bt, try N» every 4 s, 10 plays to a phone that stayed stopped
    @Test fun aConnectedPhoneGetsAFewPlaysNotOneEveryFourSeconds() {
        var toPhone = 0
        var sent = 0
        for (t in 0 until 11) if (MusicOnStart.sendDue("bt", t, toPhone)) { sent++; if (t >= 1) toPhone++ }
        // the first try found no phone yet, then three plays to it
        assertEquals(1 + MusicOnStart.BT_PLAYS, sent)
        assertFalse(MusicOnStart.sendDue("bt", 5, MusicOnStart.BT_PLAYS))
    }

    @Test fun noPhoneYetKeepsAsking() {
        for (t in 0 until 11) assertTrue(MusicOnStart.sendDue("bt", t, 0))
    }

    @Test fun theOtherSourcesGoOnce() {
        for (s in listOf("files", "radio", "apps", "yandex", "zaycev")) {
            assertTrue(MusicOnStart.sendDue(s, 0, 0))
            assertFalse(MusicOnStart.sendDue(s, 1, 0))
        }
    }
}

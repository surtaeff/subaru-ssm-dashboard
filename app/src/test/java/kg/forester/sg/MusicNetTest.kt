package kg.forester.sg

import kg.forester.sg.service.MusicOnStart
import kg.forester.sg.service.MusicOnStart.NetStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** «music on start … nothing plays after 45 s» 13 times in the logs of 2026-12, the player's network error 4 times. */
class MusicNetTest {
    @Test fun onlineSources() {
        assertTrue(MusicOnStart.online("yandex", false))
        assertTrue(MusicOnStart.online("zaycev", false))
        assertTrue(MusicOnStart.online("radio", internetRadio = true))
        assertFalse(MusicOnStart.online("radio", internetRadio = false))
        for (s in listOf("files", "bt", "apps")) assertFalse(s, MusicOnStart.online(s, true))
    }

    @Test fun anOnlineSourceWaitsForTheNetwork() {
        assertEquals(NetStep.WAIT, MusicOnStart.netStep(online = true, validated = false, waitedMs = 0))
        assertEquals(NetStep.WAIT, MusicOnStart.netStep(true, false, MusicOnStart.NET_GIVE_UP_MS - 1))
        assertEquals(NetStep.GIVE_UP, MusicOnStart.netStep(true, false, MusicOnStart.NET_GIVE_UP_MS))
        assertEquals(NetStep.GO, MusicOnStart.netStep(true, validated = true, waitedMs = 40_000))
    }

    /**
     * 1.0-beta19 always sent the play. After the wait it goes all the same: Яндекс Музыка plays saved tracks with no
     * network, and a network that works is not always marked checked by Android.
     */
    @Test fun afterTheWaitThePlayGoesAllTheSame() {
        // with no network at all: Яндекс Музыка's saved tracks at 5 + 30 s, not after two silent minutes
        assertEquals(30_000L, MusicOnStart.NET_GIVE_UP_MS)
        assertFalse(MusicOnStart.netStep(true, false, 26_000).sends)
        assertTrue(MusicOnStart.netStep(true, false, 30_000).sends)
        assertEquals(NetStep.GIVE_UP, MusicOnStart.netStep(true, false, 30_000))
        assertTrue(MusicOnStart.netStep(true, false, MusicOnStart.NET_GIVE_UP_MS).sends)
        assertTrue(MusicOnStart.netStep(true, true, 0).sends)
        assertFalse(MusicOnStart.netStep(true, false, 0).sends)
    }

    @Test fun theOthersGoAtOnce() {
        assertEquals(NetStep.GO, MusicOnStart.netStep(online = false, validated = false, waitedMs = 0))
        assertEquals(NetStep.GO, MusicOnStart.netStep(false, false, 10 * MusicOnStart.NET_GIVE_UP_MS))
    }
}

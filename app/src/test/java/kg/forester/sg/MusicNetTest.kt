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

    /**
     * The review of wip/logs: with no network at all (no modem, no hotspot) an online source waited 30 s of silence at
     * every start before Яндекс Музыка's saved tracks, 5 s up to 1.0-beta19. Two such starts in a row and the play goes at
     * once again; a checked network seen in a start brings the wait back.
     */
    @Test fun aUnitWithNoNetworkStopsWaitingAfterTwoStarts() {
        var count = 0
        // two starts with Яндекс Музыка and no network: each waited the 30 s
        repeat(2) {
            assertEquals(NetStep.WAIT, MusicOnStart.netStep(true, false, 0, count))
            count = MusicOnStart.noNetAfter(count, online = true, netSeen = false)
        }
        assertEquals(MusicOnStart.NO_NET_STARTS, count)
        // the third: at once, as in beta19
        assertEquals(NetStep.NO_NET, MusicOnStart.netStep(true, false, 0, count))
        assertTrue(NetStep.NO_NET.sends)
        // a network there at the look goes as ever
        assertEquals(NetStep.GO, MusicOnStart.netStep(true, true, 0, count))
        // the hotspot came in some start: the count is gone, the next start waits for it again
        count = MusicOnStart.noNetAfter(count, online = true, netSeen = true)
        assertEquals(0, count)
        assertEquals(NetStep.WAIT, MusicOnStart.netStep(true, false, 0, count))
        // a start of another source says nothing about the network
        assertEquals(1, MusicOnStart.noNetAfter(1, online = false, netSeen = false))
        assertEquals(1, MusicOnStart.noNetAfter(1, online = false, netSeen = true))
        // the files, Bluetooth and the tuner never wait
        assertEquals(NetStep.GO, MusicOnStart.netStep(false, false, 0, 0))
    }

    @Test fun theStartRemembersOnlyAStartWatchedToItsEnd() {
        val src = java.io.File("src/main/java/kg/forester/sg/service/MusicOnStart.kt").readText()
        val body = src.substringAfter("fun start(ctx: Context, scope: CoroutineScope, why: String)")
        assertTrue(body.contains("val step = netStep(onlineSource, validated, netWaited, noNet)"))
        // after the play is heard, and after the watch ran out; a start cancelled by the next one records nothing
        assertEquals(3, Regex("remember\\(\\)").findAll(body.substringBefore("private fun playingNow")).count())
    }

    @Test fun theOthersGoAtOnce() {
        assertEquals(NetStep.GO, MusicOnStart.netStep(online = false, validated = false, waitedMs = 0))
        assertEquals(NetStep.GO, MusicOnStart.netStep(false, false, 10 * MusicOnStart.NET_GIVE_UP_MS))
    }
}

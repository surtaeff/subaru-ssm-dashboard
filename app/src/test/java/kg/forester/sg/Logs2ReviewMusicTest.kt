package kg.forester.sg

import kg.forester.sg.service.MusicOnStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The review of wip/logs2: MusicOnStart's «no network» count (#5f) comes back down. */
class Logs2ReviewMusicTest {
    /**
     * Two starts with no network (the phone's hotspot off twice): from then on the play goes at once, and Яндекс Музыка
     * plays its saved tracks a few seconds in. The start ended there, before the hotspot came (10-60 s after ACC), so no
     * start ever saw a network again and the wait was gone for good. A start sent without the wait goes on looking at
     * the network for as long as the wait would have been.
     */
    @Test fun aStartSentWithoutTheWaitStillLooksForTheNetwork() {
        assertTrue(MusicOnStart.netWatchAfterPlay(MusicOnStart.NO_NET_STARTS, online = true, netSeen = false))
        assertFalse(MusicOnStart.netWatchAfterPlay(MusicOnStart.NO_NET_STARTS, online = true, netSeen = true))
        assertFalse(MusicOnStart.netWatchAfterPlay(MusicOnStart.NO_NET_STARTS, online = false, netSeen = false))
        assertFalse("a start that waited has looked already", MusicOnStart.netWatchAfterPlay(0, online = true, netSeen = false))
        // the hotspot at 15 s of a start that played at once: the count is back to 0, the next start waits
        assertEquals(0, MusicOnStart.noNetAfter(MusicOnStart.NO_NET_STARTS, online = true, netSeen = true))
    }

    @Test fun thePlayingPathLooksBeforeItRemembers() {
        val src = File("src/main/java/kg/forester/sg/service/MusicOnStart.kt").readText()
        val body = src.substringAfter("fun start(ctx: Context, scope: CoroutineScope, why: String)").substringBefore("private fun playingNow")
        val playing = body.substringAfter("SsmTrace.log(\"music on start: playing\")").substringBefore("return@launch")
        assertTrue(playing, playing.contains("netWatchAfterPlay(noNet, onlineSource, netSeen)"))
        assertTrue(playing, playing.indexOf("networkValidated(app)") in 0 until playing.indexOf("remember()"))
    }
}

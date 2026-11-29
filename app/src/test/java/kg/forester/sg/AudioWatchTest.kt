package kg.forester.sg

import android.media.AudioAttributes
import kg.forester.sg.service.AudioWatch
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioWatchTest {
    private fun p(u: Int) = AudioWatch.Player(u, 0)

    @Test fun nobodyPlays() = assertEquals("nothing", AudioWatch.summary(emptyList()))

    @Test fun sameSetSameLineInAnyOrder() {
        val a = AudioWatch.summary(listOf(p(AudioAttributes.USAGE_MEDIA), p(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION), p(AudioAttributes.USAGE_MEDIA)))
        val b = AudioWatch.summary(listOf(p(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION), p(AudioAttributes.USAGE_MEDIA), p(AudioAttributes.USAGE_MEDIA)))
        assertEquals("media×2, sonification", a)
        assertEquals(a, b)
    }

    // #904: the music stops while going through the screens; the log line has to say what the app did right before
    @Test fun theTrailNamesWhatTheAppDidInTheLastSeconds() {
        val now = 100_000L
        val items = listOf(90_000L to "speech focus may duck", 98_800L to "fyt bt cmd 3", 99_700L to "tap click")
        assertEquals("fyt bt cmd 3 1.2 s ago, tap click 0.3 s ago", AudioWatch.trailText(items, now))
        assertEquals("nothing of ours", AudioWatch.trailText(listOf(90_000L to "speech focus may duck"), now))
        assertEquals("tap click 0.3 s ago", AudioWatch.trailText(listOf(90_000L to "old", 99_700L to "tap click"), now))
    }
}

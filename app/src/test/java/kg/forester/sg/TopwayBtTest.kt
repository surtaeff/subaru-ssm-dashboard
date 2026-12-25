package kg.forester.sg

import kg.forester.sg.service.audio.TW_BT
import kg.forester.sg.service.audio.TwTrack
import kg.forester.sg.service.audio.twId3
import kg.forester.sg.service.audio.twModule
import kg.forester.sg.service.audio.twPlays
import kg.forester.sg.service.audio.twToggles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone on a Topway's own Bluetooth module: when it is there, whether it plays and when its one play/pause command goes. */
class TopwayBtTest {
    @Test fun theModuleOnlyWhereAndroidHasNoPhone() {
        // BK7Y68V2 (TS18, 2026-12-25): no session, no phone at Android's Bluetooth
        assertTrue(twModule(true, null, false))
        // Q5255HMQ: the module's app has a session, which takes no commands
        assertTrue(twModule(true, TW_BT, false))
        // B73CBUF9: the phone is on Android's own Bluetooth, which worked all along
        assertFalse(twModule(true, "com.android.bluetooth", false))
        assertFalse(twModule(true, null, true))
        assertFalse(twModule(false, null, false))
    }

    @Test fun theSecondsRunningSayItPlays() {
        var t = TwTrack()
        assertNull(twPlays(t, 1_000))
        // the first word: where the song stands
        t = twId3(t, "Song", "Band", 61_000, 200_000, 10_000)
        assertNull(twPlays(t, 10_500))
        t = twId3(t, "Song", "Band", 62_000, 200_000, 11_000)
        assertEquals(true, twPlays(t, 11_500))
        // paused: it goes quiet, or tells the same second again
        assertEquals(false, twPlays(t, 15_000))
        t = twId3(t, "Song", "Band", 62_000, 200_000, 40_000)
        assertEquals(false, twPlays(t, 40_100))
    }

    @Test fun anAnswerAfterALongSilenceIsNotRunningYet() {
        val old = TwTrack("Song", "Band", 61_000, 200_000, atMs = 10_000, movedMs = 10_000, newMs = 1_000)
        val t = twId3(old, "Song", "Band", 90_000, 200_000, 100_000)
        assertEquals(false, twPlays(t, 100_100))
        assertEquals(true, twPlays(twId3(t, "Song", "Band", 91_000, 200_000, 101_000), 101_100))
    }

    @Test fun anotherSongStartsOver() {
        val t = twId3(TwTrack("A", "", 200_000, 201_000, 10_000, 10_000, 1), " B ", "", 0, 180_000, 11_000)
        assertEquals("B", t.title)
        assertNull(twPlays(t, 11_500))
        assertEquals(true, twPlays(twId3(t, " B ", "", 1_000, 180_000, 12_000), 12_100))
    }

    @Test fun phonesThatTellSeconds() {
        val t = twId3(TwTrack(), "A", "", 61, 240, 5_000)
        assertEquals(61_000, t.posMs)
        assertEquals(240_000, t.totalMs)
        // the length not told: taken as it is, and never below zero
        assertEquals(61_000, twId3(TwTrack(), "A", "", 61_000, 0, 5_000).posMs)
        assertEquals(0, twId3(TwTrack(), "A", "", -1, -1, 5_000).totalMs)
    }

    @Test fun oneCommandForPlayAndPause() {
        val long = 60_000L
        // known: only what changes something
        assertTrue(twToggles(true, false, null, long))
        assertFalse(twToggles(true, true, null, long))
        assertTrue(twToggles(false, true, true, long))
        assertFalse(twToggles(false, false, true, long))
        // a unit that tells nothing: by what was asked last
        assertTrue(twToggles(true, null, null, long))
        assertTrue(twToggles(false, null, true, long))
        assertFalse(twToggles(true, null, true, long))
        // the start of the music asks twice in a row (enter, then play): the second would pause it
        assertFalse(twToggles(true, false, true, 300))
        // and a pause right after a play is meant
        assertTrue(twToggles(false, false, true, 1_000))
    }
}

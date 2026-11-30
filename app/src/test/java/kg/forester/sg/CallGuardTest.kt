package kg.forester.sg

import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaRecorder
import kg.forester.sg.service.CallGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallGuardTest {
    @Test fun callSourcesMakeTheAssistantLetGo() {
        assertTrue(CallGuard.isCallSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION))
        assertTrue(CallGuard.isCallSource(MediaRecorder.AudioSource.VOICE_CALL))
        assertTrue(CallGuard.isCallSource(MediaRecorder.AudioSource.VOICE_UPLINK))
        assertTrue(CallGuard.isCallSource(MediaRecorder.AudioSource.VOICE_DOWNLINK))
    }

    @Test fun otherRecordersDoNot() {
        assertFalse(CallGuard.isCallSource(MediaRecorder.AudioSource.MIC))
        assertFalse(CallGuard.isCallSource(MediaRecorder.AudioSource.VOICE_RECOGNITION))
        assertFalse(CallGuard.isCallSource(MediaRecorder.AudioSource.CAMCORDER))
    }

    private fun signs(mode: Int = AudioManager.MODE_NORMAL, others: List<CallGuard.Rec> = emptyList(), ignored: Set<Int> = emptySet(),
                      firstSeen: Map<Int, Long> = emptyMap(), sounds: List<Int> = emptyList(), held: Boolean = false, bt: String? = null, now: Long = 100_000L) =
        CallGuard.callSigns(mode, others, ignored, firstSeen, sounds, held, bt, now)

    @Test fun nothingIsNoCall() {
        assertTrue(signs(sounds = listOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)).isEmpty())
    }

    @Test fun eachSignOfACallCounts() {
        assertEquals(1, signs(mode = AudioManager.MODE_IN_CALL).size)
        assertEquals(1, signs(mode = AudioManager.MODE_IN_COMMUNICATION).size)
        assertEquals(1, signs(mode = AudioManager.MODE_RINGTONE).size)
        assertEquals(1, signs(sounds = listOf(AudioAttributes.USAGE_VOICE_COMMUNICATION)).size)
        assertEquals(1, signs(sounds = listOf(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)).size)
        assertEquals(1, signs(held = true).size)
        assertEquals(1, signs(bt = "Bluetooth hands-free audio on").size)
    }

    @Test fun anAppThatStartsRecordingAfterUsGetsTheMicrophone() {
        // the unit's Bluetooth app opens the microphone with a plain source when the call is answered
        val bt = CallGuard.Rec(session = 77, source = MediaRecorder.AudioSource.MIC)
        assertEquals(1, signs(others = listOf(bt), firstSeen = mapOf(77 to 99_000L)).size)
        // a voice service that recorded before the assistant began is no call
        assertTrue(signs(others = listOf(bt), ignored = setOf(77), firstSeen = mapOf(77 to 99_000L)).isEmpty())
        // nor one that has recorded for longer than any call
        assertTrue(signs(others = listOf(bt), firstSeen = mapOf(77 to 100_000L - CallGuard.RECORDER_MAX_MS - 1)).isEmpty())
        // a call source counts even when it was there before
        val call = CallGuard.Rec(session = 78, source = MediaRecorder.AudioSource.VOICE_COMMUNICATION)
        assertEquals(1, signs(others = listOf(call), ignored = setOf(78), firstSeen = mapOf(78 to 0L)).size)
    }

    // DMHB8RKL (NWD, 2026-11-26): the Bluetooth app recorded for 3 s at 09:00:45, then nothing showed the call any more,
    // and the assistant took the microphone back at 09:00:50 in the middle of it
    private val rec = "another app records (source 1)"

    /** Signs [signs] from [from] to [to] every 400 ms, as the voice loop asks; the hold that follows. */
    private fun episode(h: CallGuard.CallHold, from: Long, to: Long, signs: List<String>, media: Boolean = false) {
        var t = from
        while (t <= to) { h.seen(t, signs, media); t += 400 }
    }

    @Test fun aCallSoundOnlyAtItsStartKeepsTheMicrophoneFreeLong() {
        // Ruen16's NWD unit, 09:09:58: «a call sounds» 5 s, then nothing tells the call goes on
        val h = CallGuard.CallHold()
        val start = 1_000_000L
        episode(h, start, start + 5_000L, listOf(CallGuard.CALL_SOUNDS))
        assertEquals(CallGuard.CallHold.Kind.CALL, h.kind)
        assertTrue(h.on(start + 10 * 60_000L, mediaPlaying = false))
        assertTrue(h.minutesLeft(start + 10 * 60_000L) in 4..5)
        assertFalse(h.on(start + CallGuard.FAINT_HOLD_MS + 1, mediaPlaying = false))
    }

    @Test fun aRecorderOfSecondsKeepsItFiveMinutes() {
        // the same unit's usual call: «another app records (source 1)» for 1 to 34 s, mode 0, nothing else
        val h = CallGuard.CallHold()
        val start = 1_000_000L
        val last = start + 4_000L
        episode(h, start, last, listOf(rec))
        assertEquals(CallGuard.CallHold.Kind.RECORDER, h.kind)
        assertTrue(h.on(last + 30_000L, mediaPlaying = false))
        assertEquals(5, h.minutesLeft(last + 30_000L))
        // a call of several minutes keeps the microphone
        assertTrue(h.on(last + 4 * 60_000L, mediaPlaying = false))
        assertFalse(h.on(last + CallGuard.RECORDER_HOLD_MS + 1, mediaPlaying = false))
        // after Alice the music comes back: the hold ends at once
        val a = CallGuard.CallHold()
        episode(a, start, last, listOf(rec), media = false)
        assertTrue(a.on(last + 10_000L, mediaPlaying = false))
        assertFalse(a.on(last + 11_000L, mediaPlaying = true))
    }

    @Test fun shortRecorderOrHeldPlayerKeepTheOldTail() {
        val h = CallGuard.CallHold()
        h.seen(1_000_000L, listOf(rec), false)
        h.seen(1_000_500L, listOf(rec), false)
        assertEquals(CallGuard.CallHold.Kind.NONE, h.kind)
        assertTrue(h.on(1_000_500L + 2_999L, false))
        assertFalse(h.on(1_000_500L + 3_000L, false))
        val p = CallGuard.CallHold()
        episode(p, 2_000_000L, 2_010_000L, listOf(CallGuard.PLAYER_HELD))
        assertEquals(CallGuard.CallHold.Kind.NONE, p.kind)
        assertFalse(p.on(2_010_000L + 3_000L, false))
        assertEquals(0, p.minutesLeft(2_010_000L + 1_000L))
    }

    @Test fun aCallWithFirmSignsEndsWithThem() {
        val h = CallGuard.CallHold()
        val start = 1_000_000L
        val last = start + 60_000L
        episode(h, start, start + 2_000L, listOf(CallGuard.CALL_SOUNDS))
        episode(h, start + 2_400L, last, listOf(CallGuard.CALL_SOUNDS, "audio mode 2"))
        assertEquals(CallGuard.CallHold.Kind.FIRM, h.kind)
        assertTrue(h.on(last + 2_999L, false))
        assertFalse(h.on(last + 3_000L, false))
        assertFalse(CallGuard.CallHold().on(5_000L, false))
    }

    @Test fun theMusicBackEndsALongHold() {
        val h = CallGuard.CallHold()
        val start = 1_000_000L
        episode(h, start, start + 5_000L, listOf(CallGuard.CALL_SOUNDS), media = false)
        // the music silent through the call, then the unit gives it back
        assertTrue(h.on(start + 60_000L, mediaPlaying = false))
        assertFalse(h.on(start + 61_000L, mediaPlaying = true))
        assertTrue(h.releasedByMedia())
        assertFalse(h.releasedByMedia())
        assertEquals(0, h.minutesLeft(start + 62_000L))
    }

    @Test fun aPauseBetweenSongsOrMusicPlayingThroughDoesNotEndIt() {
        val h = CallGuard.CallHold()
        val start = 1_000_000L
        episode(h, start, start + 5_000L, listOf(CallGuard.CALL_SOUNDS), media = true)
        // two seconds between songs
        assertTrue(h.on(start + 30_000L, mediaPlaying = false))
        assertTrue(h.on(start + 32_000L, mediaPlaying = true))
        assertTrue(h.on(start + 5 * 60_000L, mediaPlaying = true))
        assertFalse(h.releasedByMedia())
    }

    @Test fun signsDuringAHoldBelongToTheSameCall() {
        val h = CallGuard.CallHold()
        val start = 1_000_000L
        episode(h, start, start + 5_000L, listOf(CallGuard.CALL_SOUNDS))
        assertFalse(h.seen(start + 120_000L, listOf(rec), false))
        assertEquals(CallGuard.CallHold.Kind.CALL, h.kind)
        assertEquals(start, h.startMs)
        // after the hold: a new call
        assertTrue(h.seen(start + CallGuard.FAINT_HOLD_MS + 1, listOf(rec), false))
        assertEquals(CallGuard.CallHold.Kind.NONE, h.kind)
    }

    @Test fun theDriverEndsALongHold() {
        val h = CallGuard.CallHold()
        episode(h, 1_000_000L, 1_005_000L, listOf(CallGuard.CALL_SOUNDS))
        assertTrue(h.forget())
        assertFalse(h.on(1_010_000L, false))
        assertFalse(h.forget())
    }

    @Test fun whichSignsAreFaint() {
        assertTrue(CallGuard.faint(listOf("another app records (source 1)")))
        assertTrue(CallGuard.faint(listOf("a call sounds")))
        assertTrue(CallGuard.faint(listOf("a ringtone sounds", "our player held back")))
        assertFalse(CallGuard.faint(listOf("audio mode 2")))
        assertFalse(CallGuard.faint(listOf("a call sounds", "audio mode 3")))
        assertFalse(CallGuard.faint(listOf("a call records (source 7)")))
        assertFalse(CallGuard.faint(listOf("Bluetooth SCO audio on")))
        // the very words callSigns gives
        assertTrue(CallGuard.faint(signs(others = listOf(CallGuard.Rec(5, MediaRecorder.AudioSource.MIC)), firstSeen = mapOf(5 to 99_000L))))
        assertTrue(CallGuard.faint(signs(sounds = listOf(AudioAttributes.USAGE_VOICE_COMMUNICATION, AudioAttributes.USAGE_NOTIFICATION_RINGTONE), held = true)))
        assertFalse(CallGuard.faint(signs(mode = AudioManager.MODE_IN_CALL)))
    }

    @Test fun settingsThatChangeDuringACallAreListed() {
        val a = mapOf("system.bt_call_state" to "0", "system.volume" to "10", "global.gone" to "1", "system.screen_brightness" to "100")
        val b = mapOf("system.bt_call_state" to "2", "system.volume" to "10", "system.new" to "x", "system.screen_brightness" to "50")
        assertEquals(listOf("global.gone 1 -> -", "system.bt_call_state 0 -> 2", "system.new - -> x"), CallGuard.SettingsDiff.diff(a, b))
        assertTrue(CallGuard.SettingsDiff.diff(a, a).isEmpty())
    }

    @Test fun theNwdCallStateIsAFirmSignThatEndsWithTheCall() {
        val u = CallGuard.UnitPhone()
        // DMHB8RKL's unit: 0 with no call, 2 dialling or ringing, 3 talking
        assertEquals(null, u.see("0", 0L))
        val ring = u.see("2", 1_000L)
        assertTrue(ring != null && ring.contains("bt_phone_status 2"))
        assertFalse(CallGuard.faint(listOf(ring!!)))
        assertTrue(u.see("3", 20_000L) != null)
        assertTrue(u.see("3", 30 * 60_000L) != null)
        assertEquals(null, u.see("0", 31 * 60_000L))
        // a unit with no such setting
        assertEquals(null, CallGuard.UnitPhone().see(null, 0L))
    }

    @Test fun theNwdCallStateSeenFirstOrStuckIsNoCall() {
        val u = CallGuard.UnitPhone()
        // a unit whose idle value is not 0: what the first look reads is no call
        assertEquals(null, u.see("1", 0L))
        assertEquals(null, u.see("1", 60_000L))
        assertTrue(u.see("3", 70_000L) != null)
        assertEquals(null, u.see("1", 80_000L))
        // one value held past the longest call: stuck
        val v = CallGuard.UnitPhone()
        v.see("0", 0L)
        assertTrue(v.see("2", 1_000L) != null)
        assertEquals(null, v.see("2", 1_000L + CallGuard.UNIT_CALL_MAX_MS))
    }

    @Test fun aFirmUnitSignEndsTheHoldThreeSecondsAfterTheCall() {
        val h = CallGuard.CallHold()
        val sign = listOf("the unit's phone in a call (bt_phone_status 3)")
        h.seen(0L, sign, false)
        h.seen(60_000L, sign, false)
        assertEquals(CallGuard.CallHold.Kind.FIRM, h.kind)
        assertTrue(h.on(60_000L + CallGuard.AFTER_CALL_MS - 1, false))
        assertFalse(h.on(60_000L + CallGuard.AFTER_CALL_MS, false))
    }
}

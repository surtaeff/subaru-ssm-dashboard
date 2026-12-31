package kg.forester.sg

import android.media.AudioAttributes
import android.media.MediaRecorder
import kg.forester.sg.service.CallGuard
import kg.forester.sg.service.GateLog
import kg.forester.sg.ssm.Ssm1Codes
import kg.forester.sg.ssm.SsmP1Defs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the journals of 2026-12-31 showed: where an A301xx keeps code 31, and a voice assistant taken for a phone call. */
class Beta53Test {
    private val old = SsmP1Defs.Base(File("src/main/assets/ssm1_engine.json").readText())
    private val clean = (0..0xFF).associateWith { 0 as Int? }

    private fun codes(rom: SsmP1Defs.Rom, vararg x: Pair<Int, Int>) =
        Ssm1Codes.of(old, rom, clean + x)!!.map { Triple(it.code, it.now, it.stored) }

    /**
     * An A30113 on a car, five maps of its memory: with the throttle sensor unplugged 0x5F had bit 5, and it went with the
     * plug back on; 0x66 kept its bit 5. The lamp flashed 31 (and 45, from the day before: 0x68 bit 5).
     */
    @Test fun theThrottleSensorsCodeIsWhereTheCarHadIt() {
        for (id in listOf("A30113", "A30117")) {
            val rom = old.find(id)!!.rom
            assertEquals(setOf("31", "45"), rom.seen)
            assertEquals(setOf(Triple("31", true, true), Triple("45", false, true)), codes(rom, 0x5F to 0x10, 0x66 to 0x10, 0x68 to 0x10).toSet())
            assertEquals(setOf(Triple("31", false, true), Triple("45", false, true)), codes(rom, 0x66 to 0x10, 0x68 to 0x10).toSet())
            assertEquals(emptyList<String>(), Ssm1Codes.strange(rom, clean + (0x5F to 0x10) + (0x66 to 0x10) + (0x68 to 0x10)))
            // its neighbours in the same byte, as on the units alike
            assertEquals(listOf(Triple("21", true, true), Triple("23", false, true)), codes(rom, 0x5F to 0x01, 0x66 to 0x05))
        }
    }

    /** The same bit of two bytes: with both plugs off all four are 0x10, which looked like a unit that keeps nothing there. */
    @Test fun bothFaultsAtOnceAreBothTold() {
        val rom = old.find("A30113")!!.rom
        val both = arrayOf(0x5F to 0x10, 0x61 to 0x10, 0x66 to 0x10, 0x68 to 0x10)
        assertEquals(setOf(Triple("31", true, true), Triple("45", true, true)), codes(rom, *both).toSet())
        // a unit alike with nothing there: one and the same byte everywhere
        for (b in listOf(0x3A, 0xFF)) assertNull(Ssm1Codes.of(old, rom, clean + Ssm1Codes.addresses(rom).associateWith { b }))
    }

    /** Where 11 to 17 are nobody has seen: such a bit is told as unknown, not under a number that may be another's. */
    @Test fun aCodeWhosePlaceIsNotKnownGetsNoNumber() {
        val rom = old.find("A30113")!!.rom
        for (a in listOf(0x60, 0x62, 0x63, 0x64)) {
            val bytes = clean + (a to 0x01) + (a + 7 to 0x01)
            assertEquals("%04X".format(a), emptyList<Any>(), Ssm1Codes.of(old, rom, bytes)!!)
            assertEquals(listOf("%04X bit 1".format(a), "%04X bit 1".format(a + 7)), Ssm1Codes.strange(rom, bytes))
        }
        assertEquals((0x5F..0x64) + (0x66..0x6B), Ssm1Codes.addresses(rom))
    }

    private fun others(source: Int, seenFor: Long) = CallGuard.callSigns(0, listOf(CallGuard.Rec(9, source)), emptySet(), mapOf(9 to 1_000_000L - seenFor),
        emptyList(), false, null, 1_000_000L)

    private fun episode(h: CallGuard.CallHold, from: Long, to: Long, signs: List<String>) {
        var t = from
        while (t <= to) { h.seen(t, signs, false); t += 400 }
    }

    /** Another app that records to recognise speech (Alice, the unit's own assistant) is no phone call. */
    @Test fun anotherVoiceAssistantGivesTheMicrophoneBackInSeconds() {
        val speech = others(MediaRecorder.AudioSource.VOICE_RECOGNITION, 500L)
        assertEquals("the microphone is still let go for it", 1, speech.size)
        val h = CallGuard.CallHold()
        episode(h, 1_000_000L, 1_006_000L, speech)
        assertFalse(h.long)
        assertTrue(h.on(1_006_000L + 2_000L, false))
        assertFalse(h.on(1_006_000L + 3_500L, false))
        // the head unit's own phone app records with the plain source: five minutes, as before
        val phone = CallGuard.CallHold()
        episode(phone, 1_000_000L, 1_006_000L, others(MediaRecorder.AudioSource.MIC, 500L))
        assertTrue(phone.on(1_006_000L + 4 * 60_000L, false))
    }

    /** One that listens for its name all day is no reason to be deaf for twenty minutes. */
    @Test fun anAssistantThatNeverStopsListeningIsListenedOver() {
        assertEquals(1, others(MediaRecorder.AudioSource.VOICE_RECOGNITION, 60_000L).size)
        assertEquals(0, others(MediaRecorder.AudioSource.VOICE_RECOGNITION, 3 * 60_000L).size)
        assertEquals(1, others(MediaRecorder.AudioSource.MIC, 3 * 60_000L).size)
    }

    /**
     * An assistant's beep with a call's sound, 0.7 s and 1 s with five seconds between: the microphone was kept free for
     * up to 15 minutes. The sound of the calls seen so far went on for 5 and 7 s.
     */
    @Test fun aBeepIsNoPhoneCall() {
        val beep = CallGuard.callSigns(0, emptyList(), emptySet(), emptyMap(), listOf(AudioAttributes.USAGE_VOICE_COMMUNICATION), false, null, 0L)
        val h = CallGuard.CallHold()
        episode(h, 1_000_000L, 1_000_700L, beep)
        episode(h, 1_006_000L, 1_007_000L, beep)
        assertFalse(h.long)
        assertFalse(h.on(1_010_600L, false))
        // beeps two seconds apart are not one long sound
        val more = CallGuard.CallHold()
        for (k in 0 until 6) episode(more, 1_000_000L + k * 2_900L, 1_000_400L + k * 2_900L, beep)
        assertFalse(more.long)
        // a call's: as before
        val call = CallGuard.CallHold()
        episode(call, 1_000_000L, 1_005_000L, beep)
        assertTrue(call.on(1_000_000L + 10 * 60_000L, false))
        // a ringtone counts from its first moment: a call answered at once shows no more than that
        val ring = CallGuard.CallHold()
        episode(ring, 1_000_000L, 1_000_800L, listOf(CallGuard.RINGTONE))
        assertTrue(ring.on(1_000_000L + 10 * 60_000L, false))
    }

    /** A gate that never opened used to say nothing, and looked like one switched off. */
    @Test fun aGateThatNeverOpenedIsInTheJournal() {
        val log = GateLog()
        assertNull(log.line(59_000, 0, 0))
        assertEquals("voice gate: opened 0, closed 0", log.line(60_000, 0, 0))
        assertNull(log.line(130_000, 0, 0))
        assertEquals("voice gate: opened 1, closed 1", log.line(190_000, 1, 1))
    }
}

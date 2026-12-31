package kg.forester.sg

import kg.forester.sg.data.DiagReport
import kg.forester.sg.service.GateEvent
import kg.forester.sg.service.HeardLog
import kg.forester.sg.service.LowCut
import kg.forester.sg.service.MicGain
import kg.forester.sg.service.RmsGate
import kg.forester.sg.ui.DtcRepo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** The rumble of the road under a voice, and what the journal says of the microphone and of unknown codes. */
class Beta53SoundTest {
    private val chunk = 2048
    private var at = 0

    /** The next chunk of [hz] at [peak] each, on a constant [offset]. */
    private fun sound(vararg tones: Pair<Double, Int>, offset: Int = 0) = ShortArray(chunk) {
        val t = (at + it) / 16_000.0
        (offset + tones.sumOf { (hz, peak) -> peak * sin(2 * PI * hz * t) }).toInt().toShort()
    }.also { at += chunk }

    private fun peak(b: ShortArray) = b.maxOf { abs(it.toInt()) }

    @Test fun theRumbleGoesAndTheVoiceStays() {
        fun left(hz: Double): Int { val c = LowCut(); at = 0; var p = 0; repeat(20) { val b = sound(hz to 10_000); c.apply(b, chunk); if (it > 3) p = maxOf(p, peak(b)) }; return p }
        assertTrue("${left(15.0)}", left(15.0) < 500)
        assertTrue("${left(30.0)}", left(30.0) < 1600)
        // a low man's voice, and the rest of speech
        assertTrue("${left(120.0)}", left(120.0) > 8800)
        for (hz in listOf(200.0, 1000.0, 4000.0)) assertTrue("$hz: ${left(hz)}", left(hz) in 9700..10_100)
        val c = LowCut()
        var b = ShortArray(0)
        repeat(10) { b = sound(offset = 6000); c.apply(b, chunk) }
        assertTrue("a unit's offset: ${peak(b)}", peak(b) <= 1)
    }

    /** ×3 for a quiet voice over a loud rumble: the gain went by the rumble's peaks and gave ×1.4, whoever spoke. */
    @Test fun theRumbleDoesNotTakeTheGainFromTheVoice() {
        fun voice(g: MicGain): Double {
            at = 0
            var got = 0.0
            repeat(40) {
                val b = sound(25.0 to 20_000, 800.0 to 1500)
                val from = at - chunk
                g.apply(b, chunk, 3f)
                // the voice alone, by its own frequency
                if (it == 39) { var s = 0.0; for (i in 0 until 2000) s += b[i] * sin(2 * PI * 800 * (from + i) / 16_000.0); var c = 0.0; for (i in 0 until 2000) c += b[i] * kotlin.math.cos(2 * PI * 800 * (from + i) / 16_000.0); got = 2 * kotlin.math.hypot(s, c) / 2000 }
            }
            return got
        }
        assertTrue("before: ${voice(MicGain())}", voice(MicGain()) < 2300)
        assertEquals(4500.0, voice(MicGain(cut = LowCut())), 120.0)
    }

    /** The noise left of a moving car's cabin must not hold the gate open, nor a voice in it be missed. */
    @Test fun theGateStillHearsAVoiceOverTheRumble() {
        val g = MicGain(cut = LowCut()); val gate = RmsGate(); val r = java.util.Random(3)
        fun push(voice: Int): GateEvent {
            val b = sound(25.0 to 9000, 700.0 to voice)
            for (i in b.indices) b[i] = (b[i] + 40 * (r.nextDouble() * 2 - 1)).toInt().toShort()
            g.apply(b, chunk, 3f)
            return gate.feed(b, chunk) { _, _ -> }
        }
        repeat(60) { push(0) }
        assertEquals(0, gate.opened)
        assertEquals(GateEvent.OPENED, push(2000))
    }

    @Test fun theJournalTellsTheRumbleFromTheVoice() {
        val g = MicGain(start = 0, cut = LowCut())
        repeat(12) { g.apply(sound(15.0 to 20_000, 1000.0 to 2000), chunk, 2f) }
        val said = g.line(60_000)!!
        val (raw, voice) = Regex("peak (\\d+) of 32767, without the rumble (\\d+), 0 % of sound cut off by the unit, gain 2.0").find(said)!!.destructured
        assertTrue(said, raw.toInt() > 21_000 && voice.toInt() in 2000..5000)
    }

    /** A minute that was cut short (the chips restart the listening) said nothing: 3 of the 4 tries in a log. */
    @Test fun theLastMinuteIsSaidWhenTheListeningEnds() {
        val g = MicGain(start = 0)
        repeat(10) { g.apply(sound(500.0 to 3000), chunk, 1f) }
        assertNull("a second is nothing", g.line(1_300, last = true))
        repeat(40) { g.apply(sound(500.0 to 3000), chunk, 1f) }
        assertTrue(g.line(6_500, last = true)!!.startsWith("voice microphone: peak 3000 of 32767"))
        assertNull(g.line(6_600, last = true))
    }

    @Test fun theJournalCountsPhrasesAndNeverQuotesThem() {
        val h = HeardLog()
        h.phrase(false); h.phrase(true); h.phrase(false); h.notUnderstood()
        assertEquals(", phrases 3, with the name 1, not understood 1", h.said())
        assertEquals(", phrases 0, with the name 0, not understood 0", h.said())
    }

    @Test fun anUnknownBitIsNotCalledNoCodes() {
        assertEquals("Ошибок нет", DtcRepo.foundText(DtcRepo.OldRead(emptyList(), emptyList())))
        assertEquals("Есть признак ошибки, но её номер приложению неизвестен", DtcRepo.foundText(DtcRepo.OldRead(emptyList(), listOf("0060 bit 2"))))
        val t = DiagReport.text(DiagReport.Input(version = "1", nowMs = 0L, hasGearbox = false, engine = DiagReport.Read(0L, emptyList()),
            memory = DiagReport.Memory(0L, seen = setOf("31", "45"), strange = listOf("0060 bit 2")))).lines()
        assertTrue("Среди кодов есть признаки, которых нет в таблице: 0060 bit 2" in t)
    }
}

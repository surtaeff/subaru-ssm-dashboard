package kg.forester.sg

import kg.forester.sg.service.GateEvent
import kg.forester.sg.service.MicGain
import kg.forester.sg.service.RmsGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/** The microphone gain of the voice: a loud microphone is not driven into its top, where words turn into other words. */
class Beta52VoiceTest {
    private val chunk = 2048 // 128 ms at 16 kHz, what the capture reads

    private fun tone(peak: Int) = ShortArray(chunk) { (peak * sin(it * 0.3)).toInt().toShort() }
    private fun peak(b: ShortArray) = b.maxOf { abs(it.toInt()) }

    @Test fun aQuietVoiceGetsTheWholeGain() {
        val b = tone(3000); val was = b.copyOf()
        MicGain().apply(b, chunk, 2f)
        for (i in b.indices) assertEquals(was[i] * 2, b[i].toInt())
    }

    @Test fun aLoudVoiceKeepsItsShape() {
        for (asked in listOf(2f, 3f, 4f)) {
            val b = tone(25_000); val was = b.copyOf()
            MicGain().apply(b, chunk, asked)
            assertTrue("${peak(b)}", peak(b) in 28_000..30_000)
            val k = b[5].toDouble() / was[5]
            for (i in b.indices) assertEquals(was[i] * k, b[i].toDouble(), 3.0)
        }
    }

    @Test fun aMicrophoneAlreadyAtTheTopIsLeftAsItIs() {
        val b = tone(32_767); val was = b.copyOf()
        MicGain().apply(b, chunk, 4f)
        assertTrue(was.contentEquals(b))
    }

    @Test fun theGainHoldsThroughAPhraseAndComesBackAfterIt() {
        val g = MicGain()
        g.apply(tone(25_000), chunk, 2f)
        val soon = tone(5000).also { g.apply(it, chunk, 2f) }
        assertTrue("a quiet sound of the same word: ${peak(soon)}", peak(soon) in 5800..6100)
        repeat(80) { g.apply(tone(1000), chunk, 2f) } // 10 s
        assertEquals(10_000, peak(tone(5000).also { g.apply(it, chunk, 2f) }), 10)
    }

    /** The chips ×1…×4 in the settings work at once: only a loud sound holds the gain. */
    @Test fun aNewGainIsTakenAtOnce() {
        val g = MicGain()
        g.apply(tone(3000), chunk, 1f)
        assertEquals(12_000, peak(tone(3000).also { g.apply(it, chunk, 4f) }), 10)
    }
    private fun assertEquals(want: Int, got: Int, by: Int) = assertEquals(want.toDouble(), got.toDouble(), by.toDouble())

    /** The noise of the cabin grows with the gain coming back: the gate must not take that for a voice. */
    @Test fun theGainComingBackDoesNotOpenTheGate() {
        val g = MicGain(); val gate = RmsGate()
        val r = java.util.Random(1)
        fun push(peak: Int, noise: Int): GateEvent {
            val b = ShortArray(chunk) { (peak * sin(it * 0.3) + noise * (r.nextDouble() * 2 - 1)).toInt().toShort() }
            g.apply(b, chunk, 4f)
            return gate.feed(b, chunk) { _, _ -> }
        }
        repeat(40) { push(0, 60) }
        repeat(8) { push(25_000, 60) }
        var closed = false
        repeat(200) {
            val e = push(0, 60)
            if (closed) assertEquals("chunk $it", GateEvent.SILENT, e)
            if (e == GateEvent.CLOSED) closed = true
        }
        assertTrue(closed)
    }

    /** What the sent log says: how loud the microphone was, how much of it already at the top, what gain was left. */
    @Test fun theJournalSaysHowLoudTheMicrophoneIs() {
        val g = MicGain(start = 0)
        g.apply(tone(25_000), chunk, 2f)
        assertNull("once a minute", g.line(30_000))
        assertEquals("voice microphone: peak 24999 of 32767, 0 % of sound cut off by the unit, gain 2.0 held to 1.2", g.line(60_000))
        assertNull("nothing new", g.line(130_000))
        g.apply(tone(3000), chunk, 1f)
        assertEquals("voice microphone: peak 2999 of 32767, 0 % of sound cut off by the unit, gain 1.0", g.line(190_000))
        g.apply(ShortArray(chunk) { if (it % 2 == 0) 32_767 else 1000 }, chunk, 1f)
        assertEquals("voice microphone: peak 32767 of 32767, 50 % of sound cut off by the unit, gain 1.0", g.line(260_000))
    }

    @Test fun aLongDriveDoesNotFillTheJournal() {
        val g = MicGain(start = 0)
        var said = 0
        for (s in 1..7200) { g.apply(tone(3000), chunk, 2f); if (g.line(s * 1000L) != null) said++ }
        assertTrue("$said lines in two hours", said in 5..17)
    }
}

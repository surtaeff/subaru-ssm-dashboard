package kg.forester.sg

import kg.forester.sg.service.CodeWatch
import kg.forester.sg.service.ModeScore
import kg.forester.sg.service.MuteMemory
import kg.forester.sg.service.SpeechPipeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The wip/logs review's plausible items, fixed in wip/logs2 (docs/handoff/logs-review-state.md, «Plausible»). */
class Logs2FixesTest {
    // ---- CodeWatch: a fragile ECU's first look comes before its start-up checks are over

    @Test fun aFirstLookWithCodesIsMadeAgainAfterTheStartUpTheStreamWaiting() {
        val w = CodeWatch()
        w.done(0) // no ask left over from another test
        w.newConnection(1_000, fragile = true)
        assertTrue(w.due(1_000, streaming = false, fragile = true))
        w.done(1_200)
        w.found(1_200, codes = true)
        // plain requests until the start-up is over, then the look again
        assertTrue(w.holdsStream(1_200))
        assertTrue(w.holdsStream(1_000 + CodeWatch.FIRST_MS - 1))
        assertFalse(w.due(1_000 + CodeWatch.FIRST_MS - 1))
        assertTrue(w.due(1_000 + CodeWatch.FIRST_MS))
        w.done(1_000 + CodeWatch.FIRST_MS)
        w.found(1_000 + CodeWatch.FIRST_MS, codes = true)
        // the second look stands, whatever it found: the stream now, the next look in 5 min (when the stream is down)
        assertFalse(w.holdsStream(1_000 + CodeWatch.FIRST_MS))
        assertFalse(w.due(1_000 + CodeWatch.FIRST_MS + CodeWatch.EVERY_MS, streaming = true, fragile = true))
    }

    @Test fun aFirstLookWithNoCodesOrAnyOtherLookHoldsNothing() {
        val w = CodeWatch()
        w.done(0)
        w.newConnection(0, fragile = true)
        w.done(100); w.found(100, codes = false)
        assertFalse(w.holdsStream(100))
        // not fragile: the first look at 8 s as before, nothing held even with codes
        w.newConnection(0, fragile = false)
        assertFalse(w.due(CodeWatch.FIRST_MS - 1))
        w.done(CodeWatch.FIRST_MS); w.found(CodeWatch.FIRST_MS, codes = true)
        assertFalse(w.holdsStream(CodeWatch.FIRST_MS))
        // a fragile first look made late (a slow start-up) holds nothing either: its start-up is over
        w.newConnection(0, fragile = true)
        w.done(CodeWatch.FIRST_MS); w.found(CodeWatch.FIRST_MS, codes = true)
        assertFalse(w.holdsStream(CodeWatch.FIRST_MS))
    }

    @Test fun theLoopWaitsForTheLookAgainOnPlainRequests() {
        val src = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue(src.contains("if (fast && EcuLink.sideReads !== client && !codeWatch.holdsStream("))
        assertTrue(src.contains("codeWatch.found(kg.forester.sg.data.Mono.ms(), (ecu ?: 0) + (tcu ?: 0) > 0)"))
    }
}

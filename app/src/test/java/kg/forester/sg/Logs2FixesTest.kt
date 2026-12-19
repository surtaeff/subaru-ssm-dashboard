package kg.forester.sg

import kg.forester.sg.service.CodeWatch
import kg.forester.sg.service.ModeScore
import kg.forester.sg.service.MuteMemory
import kg.forester.sg.service.MuteSeen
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

    // ---- ModeScore: a RomProbe side read is neither mode's

    @Test fun roundsOfNeitherModeAreLeftOut() {
        val rom = "2F04207406"
        val m = ModeScore()
        var t = 0L
        // 25 s of the stream at 12 a second
        repeat(300) { m.at(rom, true, t); m.sample(); t += 83 }
        val before = m.rate(rom, true)!!
        // a RomProbe read: 10 s of plain requests at 1 a second while the loop's mode said «fast»
        repeat(10) { m.at(rom, null, t); m.sample(); t += 1000 }
        repeat(300) { m.at(rom, true, t); m.sample(); t += 83 }
        val after = m.rate(rom, true)!!
        assertEquals(before, after, 0.6)
        assertNull("nothing counted to plain requests", m.rate(rom, false))
        // counted as the stream (the old way), its 10 s at 1/s pull the rate down
        val old = ModeScore()
        t = 0
        repeat(300) { old.at(rom, true, t); old.sample(); t += 83 }
        repeat(10) { old.at(rom, true, t); old.sample(); t += 1000 }
        repeat(300) { old.at(rom, true, t); old.sample(); t += 83 }
        assertTrue(old.rate(rom, true)!! < after - 1.0)
    }

    @Test fun theLoopScoresOnlyTheRegularList() {
        val src = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue(src.contains("modeScore.at(init.romId, if (EcuLink.sideReads === client || dynoShort != null"))
    }

    // ---- gpsWatchdog: quiet while idle

    @Test fun theGpsWatchdogLeavesAnIdlePhoneAlone() {
        val src = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        val body = src.substringAfter("private fun gpsWatchdog() {").substringBefore("GpsRetry.Act.SUBSCRIBE")
        assertTrue(body.contains("if (Repo.settings.demo || idle.on) return"))
    }

    // ---- SpeechPipeline: no player thread left waiting

    @Test fun aMakerThatFailsInterruptedLeavesNoPlayerBehind() {
        fun players() = Thread.getAllStackTraces().keys.count { it.name == "speech-play" && it.isAlive }
        val before = players()
        val played = ArrayList<String>()
        val r = runCatching {
            SpeechPipeline.run(listOf("one", "two", "three"), make = { p ->
                if (p == "two") { Thread.currentThread().interrupt(); throw IllegalStateException("model died") }
                p
            }, play = { played += it })
        }
        // the caller's interrupt flag is its own to clear
        Thread.interrupted()
        assertEquals("model died", r.exceptionOrNull()?.message)
        // the caller interrupted: its player stops, after its clip or before it
        assertTrue(played.isEmpty() || played == listOf("one"))
        val deadline = System.currentTimeMillis() + 2000
        while (players() > before && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("a player thread left waiting on its queue", players() <= before)
    }

    @Test fun anInterruptedCallerStillHearsTheEndAndKeepsItsFlag() {
        val played = ArrayList<String>()
        Thread.currentThread().interrupt()
        runCatching { SpeechPipeline.run(listOf("a", "b"), make = { it }, play = { synchronized(played) { played += it } }) }
        val flag = Thread.interrupted()
        assertTrue("the interrupt is not swallowed", flag)
        assertTrue(played.size <= 2)
    }

    // ---- muteSeen: only real mutes

    @Test fun aKeyOffLadderIsNoMute() {
        var now = 0L
        val m = MuteSeen { now }
        m.trying("R")
        // the ladder failed: the key; no init for the stop at the shop (5 min)
        now = 5 * 60_000L
        m.answered("R")
        assertFalse(m.recent("R"))
    }

    @Test fun aMuteIsOneTheEcuCameBackFrom() {
        var now = 0L
        val m = MuteSeen { now }
        // brought back by the ladder
        m.trying("A"); now += 3000; m.back("A")
        assertTrue(m.recent("A"))
        // the ladder failed, the reconnect's init answered 3.2 s later (the A41009 in the logs)
        m.trying("B"); now += 3200; m.answered("B")
        assertTrue(m.recent("B"))
        // remembered for a drive
        now += MuteMemory.DRIVE_MS + 1
        assertFalse(m.recent("A"))
        // an init with no recovery tried before it: nothing
        m.answered("C")
        assertFalse(m.recent("C"))
    }

    @Test fun recoverMuteCountsOnlyWhatCameBack() {
        val src = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue(src.contains("recoverMuteSteps(client, kl, rom, probe, held).also { if (it) muteSeen.back(rom) }"))
        assertTrue(src.contains("muteSeen.answered(init.romId)"))
        assertFalse(src.contains("muteSeenAt[rom] = "))
    }
}

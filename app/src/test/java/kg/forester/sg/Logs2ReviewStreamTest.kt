package kg.forester.sg

import kg.forester.sg.service.StreamCare
import kg.forester.sg.service.StreamRestarts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The review of wip/logs2: the stream's decisions inside one long connection. */
class Logs2ReviewStreamTest {
    /**
     * A ROM made fragile by a silent restart (not a known one) stays fragile for the rest of a connection longer than
     * [StreamRestarts.DRIVE_GAP_MS]: no connection came in between to move the drive's end on, but the ECU has answered
     * all along. Read through the drive's expiry (wip/logs2 #5a, silentCount asked at every frame), the count went at
     * 30 min and the code look and the 20 s transmission reads came back to stop the stream.
     */
    @Test fun aFragileRomStaysFragileThroughALongConnection() {
        val rom = "4244307006"
        var now = 1_000_000_000L
        var store = emptyMap<String, Long>()
        val r = StreamRestarts(load = { store }, save = { store = it }, clock = { now })
        assertFalse(r.off(rom))
        assertEquals(0, r.silentCount(rom))
        assertEquals(1, r.silent(rom, run = 0, frameSeen = true, ignored = 3))
        r.streamed(rom)
        now += StreamRestarts.DRIVE_GAP_MS + 60_000L
        assertEquals("the connection goes on: the count with it", 1, r.silentCountInDrive(rom))
        assertTrue(StreamCare.fragile(rom, r.silentCountInDrive(rom), true))
    }

    @Test fun aRomOffByItsRestartsKeepsItsSavedOffThroughALongConnection() {
        val rom = "4244307006"
        var now = 1_000_000_000L
        var store = emptyMap<String, Long>()
        val r = StreamRestarts(load = { store }, save = { store = it }, clock = { now })
        r.off(rom)
        r.silent(rom, run = 0, frameSeen = true, ignored = 3); r.streamed(rom)
        r.silent(rom, run = 0, frameSeen = true, ignored = 3)
        assertEquals(setOf(rom), store.keys)
        now += StreamRestarts.DRIVE_GAP_MS + 60_000L
        assertEquals(StreamRestarts.MAX, r.silentCountInDrive(rom))
        assertEquals("nothing taken off the saved drive by a read in the loop", setOf(rom), store.keys)
    }

    @Test fun theLoopReadsTheCountWithoutTheExpiry() {
        val src = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue(src.contains("fun fragileNow() = StreamCare.fragile(init.romId, streamRestarts.silentCountInDrive(init.romId), Repo.settings.streamCare)"))
        // the init's own look still expires a drive that is over (wip/logs2 #5a)
        assertTrue(src.contains("codeWatch.newConnection(kg.forester.sg.data.Mono.ms(), StreamCare.fragile(init.romId, streamRestarts.silentCount(init.romId)"))
    }
}

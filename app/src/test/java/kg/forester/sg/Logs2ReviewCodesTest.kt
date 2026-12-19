package kg.forester.sg

import kg.forester.sg.service.CodeWatch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The review of wip/logs2: CodeWatch's start-up hold (#4a) at the reconnects of a drive. */
class Logs2ReviewCodesTest {
    /**
     * A car whose code is lit for good (a stored P0420) on a fragile ECU: its settled look found the code, then the ECU
     * went mute and the link came back a minute later. The first look of that reconnect finds the same code, the ECU's
     * start-up checks long over: no 8 s of plain requests before the stream at every reconnect of the drive.
     */
    @Test fun aReconnectAfterASettledLookWithCodesHoldsNothing() {
        val w = CodeWatch()
        w.done(0)
        w.newConnection(0, fragile = true)
        w.done(100); w.found(100, codes = true)
        assertTrue("the first ignition's look waits for the start-up checks", w.holdsStream(100))
        w.done(CodeWatch.FIRST_MS); w.found(CodeWatch.FIRST_MS, codes = true)
        assertFalse(w.holdsStream(CodeWatch.FIRST_MS))
        val back = CodeWatch.FIRST_MS + 120_000
        w.newConnection(back, fragile = true)
        w.done(back + 100); w.found(back + 100, codes = true)
        assertFalse("the code is known to be real", w.holdsStream(back + 100))
    }

    @Test fun aNewIgnitionLongAfterHoldsAgainAndSoDoesOneWhoseCodesWent() {
        val w = CodeWatch()
        w.done(0)
        w.newConnection(0, fragile = true)
        w.done(100); w.found(100, codes = true)
        w.done(CodeWatch.FIRST_MS); w.found(CodeWatch.FIRST_MS, codes = true)
        val later = CodeWatch.FIRST_MS + CodeWatch.SETTLED_MS + 1
        w.newConnection(later, fragile = true)
        w.done(later + 100); w.found(later + 100, codes = true)
        assertTrue(w.holdsStream(later + 100))
        // the settled look found none: a code at the next first look is new, it waits for the checks
        w.done(later + CodeWatch.FIRST_MS); w.found(later + CodeWatch.FIRST_MS, codes = false)
        val again = later + CodeWatch.FIRST_MS + 60_000
        w.newConnection(again, fragile = true)
        w.done(again + 100); w.found(again + 100, codes = true)
        assertTrue(w.holdsStream(again + 100))
    }
}

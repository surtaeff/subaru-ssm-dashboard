package kg.forester.sg

import kg.forester.sg.service.FreezeNote
import kg.forester.sg.service.LinkAwake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A phone with its screen off must not sleep through a log, and says so when it did. */
class Beta44Test {
    @Test fun theLockIsRenewedWhileTheEcuAnswersAndRunsOutAfter() {
        val held = ArrayList<Long>(); var now = 0L
        val a = LinkAwake { ms -> assertEquals(LinkAwake.HOLD_MS, ms); held.add(now) }
        // ten samples a second for a minute and a half
        while (now <= 90_000) { a.sample(now); now += 100 }
        assertEquals(listOf(0L, 20_000L, 40_000L, 60_000L, 80_000L), held)
        // the slowest units give a sample in 0.7 s, a stuck one in 10 s: the lock must not run out between two renewals
        assertTrue(LinkAwake.RENEW_MS + 30_000 <= LinkAwake.HOLD_MS)
        // after an hour without the ECU the first sample takes it at once
        now = 3_700_000; a.sample(now); assertEquals(now, held.last())
    }

    @Test fun onlyAFreezeThatCutTheReadingIsWorthAWord() {
        // the log of 2026-12-30: frozen for 229.8 s and 72.7 s, the last sample under a second before
        assertTrue(FreezeNote.cut(229_800, 1_000_000, 1_000_000 - 229_800 - 640))
        assertTrue(FreezeNote.cut(72_700, 500_000, 500_000 - 72_700 - 640))
        // the first sample after the freeze may come before the watch looks
        assertTrue(FreezeNote.cut(72_700, 500_000, 499_990))
        // the cable was out for ten minutes already, the app sat in the background
        assertFalse(FreezeNote.cut(386_900, 1_000_000, 1_000_000 - 386_900 - 600_000))
        // never read an ECU in this run; a freeze of a few seconds
        assertFalse(FreezeNote.cut(94_200, 1_000_000, 0))
        assertFalse(FreezeNote.cut(4_600, 1_000_000, 995_000))
    }

    @Test fun theLengthIsSaidInWords() {
        assertEquals("3 мин 50 с", FreezeNote.words(229_800))
        assertEquals("1 мин 13 с", FreezeNote.words(72_700))
        assertEquals("45 с", FreezeNote.words(45_200))
    }

    @Test fun theWatchTellsAboutTheFreeze() {
        assertTrue(File("src/main/java/kg/forester/sg/CarPulseApp.kt").readText().contains("MainWatch.onFrozen = { ms, now -> kg.forester.sg.service.FreezeNote.frozen(this, ms, now) }"))
        assertTrue(File("src/main/java/kg/forester/sg/MainActivity.kt").readText().contains("FreezeAdvice(!setup)"))
    }
}

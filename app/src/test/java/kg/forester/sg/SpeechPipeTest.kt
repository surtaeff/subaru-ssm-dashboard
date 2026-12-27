package kg.forester.sg

import kg.forester.sg.service.Phrase
import kg.forester.sg.service.SayRoute
import kg.forester.sg.service.SpeechPipeline
import kg.forester.sg.service.SpeechRtf
import kg.forester.sg.service.SpeechSplit
import kg.forester.sg.service.sayRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections

/**
 * Q5255HMQ and B73CBUF9 (Unisoc): the neural voice made 223 chars in 15-17 s for 14 s of sound, the whole phrase
 * before its first word, so each warning began 10-20 s after its event.
 */
class SpeechPipeTest {
    @Test fun sentencesAreParts() {
        val t = "Температура охлаждающей жидкости сто восемь градусов. Снизьте нагрузку на двигатель. Проверьте вентилятор!"
        assertEquals(listOf("Температура охлаждающей жидкости сто восемь градусов.", "Снизьте нагрузку на двигатель.", "Проверьте вентилятор!"),
            SpeechSplit.parts(t))
    }

    @Test fun aLongFirstSentenceIsCutAtItsCommas() {
        val t = "Напряжение бортовой сети одиннадцать и восемь десятых вольта, генератор не заряжает, аккумулятор разряжается, " +
            "доедьте до сервиса без лишних потребителей."
        val parts = SpeechSplit.parts(t)
        assertTrue(parts.toString(), parts.size >= 2)
        assertTrue("the first part is short: what the driver waits for", parts.first().length <= SpeechSplit.FIRST_MAX_CHARS)
        assertTrue(parts.all { it.length <= SpeechSplit.MAX_CHARS })
        assertEquals("nothing lost or reordered", t, parts.joinToString(" "))
    }

    @Test fun tinyPiecesGoWithTheirNeighbour() {
        assertEquals(listOf("Внимание. Давление масла низкое."), SpeechSplit.parts("Внимание. Давление масла низкое."))
        assertEquals(listOf("Давление масла низкое, ноль три бара. Стоп."), SpeechSplit.parts("Давление масла низкое, ноль три бара. Стоп."))
        assertEquals(listOf("Да."), SpeechSplit.parts("Да."))
        assertTrue(SpeechSplit.parts("   ").isEmpty())
    }

    @Test fun aSentenceWithNoCommaStaysWhole() {
        val s = "Ж".repeat(200) + "."
        assertEquals(listOf(s), SpeechSplit.parts(s))
    }

    @Test fun everyWordIsKeptInOrder() {
        val t = "Ошибка P0420: эффективность катализатора ниже порога, банк один. Это не срочно — но проверьте датчики кислорода. " +
            "Пропуски зажигания в третьем цилиндре! Двигатель может работать неровно; снизьте обороты."
        assertEquals(t.split(Regex("\\s+")), SpeechSplit.parts(t).joinToString(" ").split(Regex("\\s+")))
    }

    /** A fake model at RTF 1.0: [ms] per part to make, as long to play. */
    @Test fun theFirstPartIsHeardAfterItsOwnMakingNotTheWholePhrase() {
        val parts = listOf("один", "два", "три", "четыре")
        val ms = 150L
        val t0 = System.nanoTime()
        val heard = Collections.synchronizedList(ArrayList<Pair<String, Long>>())
        SpeechPipeline.run(parts, make = { Thread.sleep(ms); it }, play = { heard += it to (System.nanoTime() - t0) / 1_000_000; Thread.sleep(ms) })
        val total = (System.nanoTime() - t0) / 1_000_000
        assertEquals(parts, heard.map { it.first })
        // made whole first: heard after 4 × 150 = 600 ms; in parts: after the first one's 150
        assertTrue("first heard after ${heard.first().second} ms", heard.first().second < 2 * ms + 100)
        // made and played side by side: 150 + 4 × 150 = 750, not 1200
        assertTrue("all said in $total ms", total < 2 * parts.size * ms - 100)
    }

    @Test fun aFailureToMakeAPartEndsThePhraseAfterWhatIsMade() {
        val heard = Collections.synchronizedList(ArrayList<String>())
        try {
            SpeechPipeline.run(listOf("a", "b", "c"), make = { if (it == "b") error("model died") else it }, play = { heard += it })
            fail()
        } catch (e: IllegalStateException) {
            assertEquals("model died", e.message)
        }
        assertEquals(listOf("a"), heard)
    }

    @Test fun aFailureToPlayStopsTheMaking() {
        val made = Collections.synchronizedList(ArrayList<String>())
        try {
            SpeechPipeline.run(listOf("a", "b", "c", "d"), make = { made += it; Thread.sleep(30); it }, play = { error("no audio track") })
            fail()
        } catch (e: IllegalStateException) {
            assertEquals("no audio track", e.message)
        }
        assertTrue(made.toString(), made.size < 4)
    }

    /**
     * The audio focus (the music ducked, or paused at «максимум») comes with the sound, as in 1.0-beta19: taken before the
     * first part was made, the music went quiet for its making (seconds at RTF 1.1) with nothing said. Given back once.
     */
    @Test fun theFocusComesWhenTheFirstPartIsReadyAndGoesOnce() {
        for (parts in listOf(listOf("один"), listOf("один", "два", "три"))) {
            val ev = Collections.synchronizedList(ArrayList<String>())
            SpeechPipeline.run(parts, make = { ev += "make $it"; Thread.sleep(20); it }, play = { ev += "play $it" },
                take = { ev += "take"; 7 }, give = { ev += "give $it" })
            assertEquals(ev.toString(), 1, ev.count { it == "take" })
            assertTrue(ev.toString(), ev.indexOf("take") > ev.indexOf("make один") && ev.indexOf("take") < ev.indexOf("play один"))
            assertEquals(ev.toString(), listOf("give 7"), ev.filter { it.startsWith("give") })
            assertEquals(ev.toString(), "give 7", ev.last())
        }
    }

    @Test fun aModelThatDiesFirstTakesNoFocusOneThatDiesLaterGivesItBack() {
        val ev = Collections.synchronizedList(ArrayList<String>())
        runCatching { SpeechPipeline.run(listOf("a", "b"), make = { error("model died") }, play = { }, take = { ev += "take"; 1 }, give = { ev += "give" }) }
        assertTrue(ev.toString(), ev.isEmpty())
        val r = runCatching {
            SpeechPipeline.run(listOf("a", "b", "c"), make = { if (it == "b") error("model died") else it }, play = { ev += "play $it" },
                take = { ev += "take"; 1 }, give = { ev += "give" })
        }
        assertTrue(r.isFailure)
        assertEquals(listOf("take", "play a", "give"), ev)
    }

    @Test fun onePartIsMadeAndPlayedRightHere() {
        val thread = Thread.currentThread()
        var playedOn: Thread? = null
        SpeechPipeline.run(listOf("один"), make = { it }, play = { playedOn = Thread.currentThread() })
        assertEquals(thread, playedOn)
    }

    @Test fun rtfLearntPerVoiceAndKept() {
        var saved = ""
        val r = SpeechRtf(save = { saved = it })
        assertNull(r.of("irina"))
        assertFalse(r.slow("irina"))
        // Q5255HMQ: 14998 ms for 14006 ms of sound
        r.add("irina", 14_998, 14_006)
        assertEquals(1.07, r.of("irina")!!, 0.01)
        assertTrue(r.slow("irina"))
        // pieces too short to say anything
        r.add("irina", 900, 300)
        assertEquals(1.07, r.of("irina")!!, 0.01)
        // the F87H4RUJ tablet
        r.add("dmitri", 4_700, 10_000)
        assertFalse(r.slow("dmitri"))
        val next = SpeechRtf(load = { saved })
        assertTrue(next.slow("irina"))
        assertEquals(0.47, next.of("dmitri")!!, 0.01)
        assertNull(SpeechRtf(load = { "x=;=3;y=-1;irina=abc" }).of("irina"))
    }

    @Test fun aSlowVoicesWarningGoesByTheUnitsVoice() {
        val r = SpeechRtf()
        r.add("irina", 15_000, 14_000)
        val slowWarning = r.slow("irina")
        // the model loaded, the head unit's voice can speak: the warning goes by it at once (as a danger does)
        assertEquals(SayRoute.SYSTEM_NOW, sayRoute(true, true, true, false, danger = false || slowWarning))
        // no head unit voice: a beep first, then the model
        assertEquals(SayRoute.BEEP_THEN_MODEL, sayRoute(false, true, false, false, danger = slowWarning))
        // a fast voice keeps it
        assertEquals(SayRoute.MODEL, sayRoute(true, true, true, false, danger = false))
    }

    /**
     * 8N9TN2Y8 (Allwinner K2401), the journals of 2026-12-26: the model 57 s and 48 s on its way to memory, 114 chars
     * made in 91 s for 7.7 s of sound, the screen at 1-1.6 s a frame meanwhile, and Android itself died twice.
     */
    @Test fun aVoiceTheUnitCantCarryIsKnownByItsLoadingOrItsMaking() {
        var saved = ""
        val byLoad = SpeechRtf(save = { saved = it })
        assertFalse(byLoad.heavy("irina-hq"))
        byLoad.loaded("irina-hq", 56_865)
        assertTrue(byLoad.heavy("irina-hq"))
        assertFalse("another voice hasn't been tried", byLoad.heavy("irina"))
        assertTrue("kept over runs", SpeechRtf(load = { saved }).heavy("irina-hq"))
        assertNull("the loading time is no speed", SpeechRtf(load = { saved }).of("irina-hq"))

        val byMaking = SpeechRtf(load = { "irina-hq=11.80" })
        assertTrue("known from what beta29 saved", byMaking.heavy("irina-hq"))
    }

    @Test fun theUnisocUnitsKeepTheirVoice() {
        val r = SpeechRtf()
        // loaded in 4.6-5.5 s, made at 1.07-1.26: slow, not hopeless
        r.loaded("irina-hq", 5_500)
        r.add("irina-hq", 12_600, 10_000)
        assertTrue(r.slow("irina-hq"))
        assertFalse(r.heavy("irina-hq"))
    }

    @Test fun aLaterGoodLoadingClearsIt() {
        val r = SpeechRtf()
        r.loaded("irina-hq", 48_000)
        assertTrue(r.heavy("irina-hq"))
        // «Прослушать» in the settings loads it all the same: the unit was busy the first time
        r.loaded("irina-hq", 4_000)
        assertFalse(r.heavy("irina-hq"))
        r.add("irina-hq", 90_000, 8_000)
        assertTrue(r.heavy("irina-hq"))
        r.add("irina-hq", 8_000, 8_000)
        assertTrue("one good phrase of the usual ones doesn't outweigh it", r.heavy("irina-hq"))
        r.add("irina-hq", 8_000, 8_000, anew = true)
        assertFalse(r.heavy("irina-hq"))
    }

    @Test fun anOrdinaryPhraseThatWaitedTooLongIsNotSaid() {
        val p = Phrase("Масло прогрето", urgent = false, askedMs = 1_000)
        assertFalse(p.stale(1_000 + Phrase.STALE_MS))
        assertTrue(p.stale(1_001 + Phrase.STALE_MS))
        assertFalse("a danger is said however late", Phrase("Перегрев", urgent = true, askedMs = 1_000).stale(500_000))
        assertFalse("the driver asked to hear it", Phrase("Проба", urgent = false, askedMs = 1_000, preview = true).stale(500_000))
    }
}

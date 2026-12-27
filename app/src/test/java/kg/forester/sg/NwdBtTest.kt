package kg.forester.sg

import kg.forester.sg.service.MusicOnStart
import kg.forester.sg.service.MusicOnStart.Heard
import kg.forester.sg.service.RadioState
import kg.forester.sg.service.audio.BtNote
import kg.forester.sg.service.audio.BtPhone
import kg.forester.sg.service.audio.BtTrack
import kg.forester.sg.service.audio.FAMILY_PREFIXES
import kg.forester.sg.service.audio.LOG_PREFIXES
import kg.forester.sg.service.audio.NWD_ANDROID
import kg.forester.sg.service.audio.NWD_ARM_BT
import kg.forester.sg.service.audio.NWD_BT
import kg.forester.sg.service.audio.NWD_CHANGE_SOURCE
import kg.forester.sg.service.audio.NWD_EXTRA_SOURCE
import kg.forester.sg.service.audio.NWD_KERNEL
import kg.forester.sg.service.audio.NWD_RADIO
import kg.forester.sg.service.audio.NwdFacts
import kg.forester.sg.service.audio.NwdNo
import kg.forester.sg.service.audio.NwdRadioStep
import kg.forester.sg.service.audio.NwdSong
import kg.forester.sg.service.audio.NwdStep
import kg.forester.sg.service.audio.NwdWhy
import kg.forester.sg.service.audio.Transport
import kg.forester.sg.service.audio.UnitLink
import kg.forester.sg.service.audio.nwdAskSong
import kg.forester.sg.service.audio.nwdCode
import kg.forester.sg.service.audio.nwdHeard
import kg.forester.sg.service.audio.nwdKeyNo
import kg.forester.sg.service.audio.nwdModule
import kg.forester.sg.service.audio.nwdNote
import kg.forester.sg.service.audio.nwdNo
import kg.forester.sg.service.audio.nwdOwnPlays
import kg.forester.sg.service.audio.nwdPlayPlan
import kg.forester.sg.service.audio.nwdPressPlays
import kg.forester.sg.service.audio.nwdRadioBack
import kg.forester.sg.service.audio.nwdRadioState
import kg.forester.sg.service.audio.nwdRadioStep
import kg.forester.sg.service.audio.nwdRetry
import kg.forester.sg.service.audio.nwdSong
import kg.forester.sg.service.audio.nwdSourceExtra
import kg.forester.sg.service.audio.nwdSourceRequest
import kg.forester.sg.service.audio.nwdTrack
import kg.forester.sg.service.audio.nwdWord
import kg.forester.sg.service.audio.unitBinds
import kg.forester.sg.service.audio.unitLink
import kg.forester.sg.ui.btTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The phone's music and the radio on NWD units (8N9TN2Y8, 2026-12-25: every button was a media key that never reached the
 * phone). Nothing of it has run on a unit, so what may be sent, in which order and when nothing at all is pinned here.
 */
class NwdBtTest {
    /** The usual case: the phone connected and stopped, the speakers on Android, its way open. */
    private val stopped = NwdFacts(a2dp = true, avrcp = true, playing = false, muted = false, source = NWD_ANDROID, arm = 4)
    private val plays = stopped.copy(playing = true, sounds = true)

    private fun source(path: String) = File("src/main/java/kg/forester/sg/$path").readText()

    // --- the numbers and names ------------------------------------------------------------------------

    @Test fun theNumbersAreTheExplicitOnesAndNeverTheToggle() {
        assertEquals(4, nwdCode(Transport.PLAY))
        assertEquals(1, nwdCode(Transport.PAUSE))
        assertEquals(2, nwdCode(Transport.NEXT))
        assertEquals(3, nwdCode(Transport.PREV))
        for (c in Transport.values()) assertNotEquals(0, nwdCode(c))
    }

    // the neighbours of these calls switch Bluetooth off (2), hang up (5), delete a phone (32), reset the module (61)
    @Test fun onlyTheKnownCallsAreMade() {
        val bt = source("service/audio/NwdBt.kt")
        val numbers = Regex("""const val NWD_BT_\w+ = (\d+)""").findAll(bt).map { it.groupValues[1].toInt() }.toSet()
        assertEquals(setOf(23, 24, 36, 37, 39, 52, 59, 60), numbers)
        assertFalse("a call by a bare number", Regex("""(ask|flag)\(\d""").containsMatchIn(bt))
        val radio = source("service/audio/NwdBackends.kt")
        assertEquals(setOf(2, 4, 29), Regex("""const val NWD_RADIO_(FREQ|SEARCH|TYPE) = (\d+)""").findAll(radio).map { it.groupValues[2].toInt() }.toSet())
        assertFalse("a call by a bare number", Regex("""ask\(\d""").containsMatchIn(radio))
    }

    // up to beta27 it went out as "ACTION_REQUEST_CHANGE_SOURCE", which nobody hears, and the log said «source -> 4»
    @Test fun theSourceIsAskedForByItsFullNameAsAByte() {
        assertEquals("com.nwd.action.ACTION_REQUEST_CHANGE_SOURCE", NWD_CHANGE_SOURCE)
        assertEquals("extra_source_id", NWD_EXTRA_SOURCE)
        assertEquals("com.nwd.kernel", NWD_KERNEL)
        val b: Any = nwdSourceExtra(NWD_RADIO)
        assertTrue("an int is ignored by the kernel", b is Byte)
        assertEquals(4.toByte(), b)
    }

    // -125 is the phone calls' source: asking for it silences the amplifier
    @Test fun onlyAndroidAndTheRadioAreEverAskedFor() {
        for (cur in listOf(null, -125, -1, 0, 1, 2, 4, 7, 8)) for (radio in listOf(true, false)) {
            val r = nwdSourceRequest(cur, radio, -10_000, 0)
            assertTrue("$cur $radio $r", r == null || r == NWD_ANDROID || r == NWD_RADIO)
        }
        assertNull(nwdSourceRequest(-125, false, -10_000, 0))
        for (f in listOf("NwdBt.kt", "NwdKernel.kt", "NwdBackends.kt")) {
            val code = source("service/audio/$f").lines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") || it.trimStart().startsWith("/*") }
            assertFalse(f, code.any { "-125" in it })
        }
    }

    @Test fun theModulesMuteIsOnlyEverTakenOff() {
        val bt = source("service/audio/NwdBt.kt")
        assertEquals(listOf("0"), Regex("""ask\(NWD_BT_SET_MUTE, \{ it\.writeInt\((\w+)\) \}\)""").findAll(bt).map { it.groupValues[1] }.toList())
        assertEquals("the constant and its one use", 2, Regex("NWD_BT_SET_MUTE").findAll(bt).count())
    }

    // --- whose phone it is ----------------------------------------------------------------------------

    @Test fun theModuleIsUsedOnlyWhenAndroidHasNoPhoneOfItsOwn() {
        assertTrue(nwdModule(true, null, androidPhone = false))
        assertTrue(nwdModule(true, "com.nwd.bt.music", false))
        assertTrue(nwdModule(true, "com.bt.bc03", false))
        assertFalse(nwdModule(true, null, androidPhone = true))
        assertFalse(nwdModule(true, "com.android.bluetooth", false))
        assertFalse(nwdModule(true, "com.android.bluetooth", true))
        assertFalse("no such module on this unit", nwdModule(false, null, androidPhone = false))
    }

    @Test fun aServiceIsTalkedToOnlyWhenItIsTheOneTheNumbersAreFrom() {
        val want = "com.bt.BTFeature"
        assertEquals(UnitLink.BOUND, unitLink(true, true, want, want))
        assertEquals(UnitLink.DIFFERENT, unitLink(true, true, "com.bt.Other", want))
        assertEquals(UnitLink.DIFFERENT, unitLink(true, true, "", want))
        assertEquals(UnitLink.SILENT, unitLink(true, false, null, want))
        assertEquals(UnitLink.MISSING, unitLink(false, false, null, want))
        assertEquals("an app of that name that isn't the firmware's", UnitLink.MISSING, unitLink(false, true, want, want))
    }

    @Test fun nothingIsBoundAgainThatIsMissingDifferentOrHanging() {
        assertTrue(unitBinds(UnitLink.UNTRIED, hangs = false, restMs = 0))
        assertTrue(unitBinds(UnitLink.SILENT, false, 0))
        assertFalse("resting after a silence", unitBinds(UnitLink.SILENT, false, 1))
        assertFalse(unitBinds(UnitLink.MISSING, false, 0))
        assertFalse(unitBinds(UnitLink.DIFFERENT, false, 0))
        assertFalse("a call hangs", unitBinds(UnitLink.UNTRIED, true, 0))
    }

    // --- when nothing is sent -------------------------------------------------------------------------

    @Test fun everyRefusal() {
        for (why in NwdWhy.values()) {
            assertNull("$why", nwdNo(UnitLink.BOUND, stopped, why))
            assertEquals(NwdNo.NO_SERVICE, nwdNo(UnitLink.MISSING, stopped, why))
            assertEquals(NwdNo.NO_SERVICE, nwdNo(UnitLink.DIFFERENT, stopped, why))
            assertEquals(NwdNo.NOT_TOLD, nwdNo(UnitLink.SILENT, stopped, why))
            assertEquals(NwdNo.NOT_TOLD, nwdNo(UnitLink.UNTRIED, stopped, why))
            assertEquals("whether a phone is there isn't told", NwdNo.NOT_TOLD, nwdNo(UnitLink.BOUND, stopped.copy(a2dp = null), why))
            assertEquals("whether it plays isn't told", NwdNo.NOT_TOLD, nwdNo(UnitLink.BOUND, stopped.copy(playing = null), why))
            assertEquals(NwdNo.CALL, nwdNo(UnitLink.BOUND, stopped.copy(call = true), why))
            assertEquals(NwdNo.NO_PHONE, nwdNo(UnitLink.BOUND, stopped.copy(a2dp = false), why))
            for (s in listOf(1, 2, 7, 8, -125)) assertEquals("source $s", NwdNo.OTHER_SOURCE, nwdNo(UnitLink.BOUND, stopped.copy(source = s), why))
        }
    }

    @Test fun aRefusedPressSaysWhy() {
        assertEquals(BtNote.CALL, nwdNote(NwdNo.CALL))
        assertEquals(BtNote.OTHER_SOURCE, nwdNote(NwdNo.OTHER_SOURCE))
        // these are on the screen all the time
        for (no in listOf(NwdNo.NO_SERVICE, NwdNo.NOT_TOLD, NwdNo.NO_PHONE)) assertNull("$no", nwdNote(no))
        assertEquals(BtNote.CALL, nwdTrack(UnitLink.BOUND, stopped, NwdSong(), null, BtNote.CALL).note)
        assertNull(nwdTrack(UnitLink.BOUND, stopped, NwdSong(), null).note)
    }

    @Test fun theRadioGivesWayOnlyToTheDriver() {
        val radio = stopped.copy(source = NWD_RADIO)
        assertNull(nwdNo(UnitLink.BOUND, radio, NwdWhy.PRESS))
        assertNull(nwdNo(UnitLink.BOUND, radio, NwdWhy.PICK))
        assertEquals(NwdNo.OTHER_SOURCE, nwdNo(UnitLink.BOUND, radio, NwdWhy.START))
        assertEquals(NwdNo.OTHER_SOURCE, nwdNo(UnitLink.BOUND, radio, NwdWhy.VOICE))
        // a source that isn't told: the driver's own press only
        val untold = stopped.copy(source = null)
        assertNull(nwdNo(UnitLink.BOUND, untold, NwdWhy.PRESS))
        assertNull(nwdNo(UnitLink.BOUND, untold, NwdWhy.PICK))
        assertEquals(NwdNo.OTHER_SOURCE, nwdNo(UnitLink.BOUND, untold, NwdWhy.START))
        assertEquals(NwdNo.OTHER_SOURCE, nwdNo(UnitLink.BOUND, untold, NwdWhy.VOICE))
    }

    @Test fun pauseAndNextGoToAPhoneTheSpeakersHaveOnly() {
        assertNull(nwdKeyNo(UnitLink.BOUND, plays))
        assertNull("no word on AVRCP is no refusal", nwdKeyNo(UnitLink.BOUND, plays.copy(avrcp = false)))
        assertEquals(NwdNo.OTHER_SOURCE, nwdKeyNo(UnitLink.BOUND, plays.copy(source = NWD_RADIO)))
        assertEquals(NwdNo.OTHER_SOURCE, nwdKeyNo(UnitLink.BOUND, plays.copy(source = 7)))
        assertEquals(NwdNo.CALL, nwdKeyNo(UnitLink.BOUND, plays.copy(call = true)))
        assertEquals(NwdNo.NO_PHONE, nwdKeyNo(UnitLink.BOUND, plays.copy(a2dp = false)))
        assertEquals(NwdNo.NO_SERVICE, nwdKeyNo(UnitLink.MISSING, plays))
    }

    // --- the order of play ----------------------------------------------------------------------------

    @Test fun theLeastThatIsNeededIsSent() {
        assertEquals("the usual case: the one command a driver confirmed", listOf(NwdStep.FORCE_PLAY), nwdPlayPlan(stopped))
        assertEquals("it plays and is heard", emptyList<NwdStep>(), nwdPlayPlan(plays))
        assertEquals("nothing told of the way", listOf(NwdStep.FORCE_PLAY), nwdPlayPlan(stopped.copy(arm = null, source = null, muted = null)))
    }

    @Test fun aSoundHeldBackIsLetThroughFirst() {
        val open = listOf(NwdStep.MEDIA_PLAY, NwdStep.UNMUTE)
        assertEquals("muted, the phone runs: no command to it", open, nwdPlayPlan(plays.copy(muted = true)))
        // after the ignition was off (calm-launcher): the phone "plays", the bit is clear, nothing sounds
        assertEquals(open, nwdPlayPlan(plays.copy(arm = 0, sounds = false)))
        assertEquals("the bit clear and music heard: the bit means something else here", emptyList<NwdStep>(), nwdPlayPlan(plays.copy(arm = 0)))
        assertEquals("the bit is 4, the others don't matter", open, nwdPlayPlan(plays.copy(arm = 0xFB, sounds = false)))
        assertEquals(open + NwdStep.FORCE_PLAY, nwdPlayPlan(stopped.copy(muted = true)))
    }

    @Test fun fromTheRadioTheSourceComesFirst() {
        val all = listOf(NwdStep.SOURCE_ANDROID, NwdStep.MEDIA_PLAY, NwdStep.UNMUTE, NwdStep.FORCE_PLAY)
        assertEquals(all, nwdPlayPlan(stopped.copy(source = NWD_RADIO)))
        assertEquals(all, nwdPlayPlan(plays.copy(source = NWD_RADIO)))
    }

    @Test fun aPlayWithNoEffectGoesOnStepByStep() {
        val press = NwdWhy.PRESS
        assertEquals(listOf(NwdStep.FORCE_PLAY), nwdRetry(stopped, 1, press, false))
        assertEquals(listOf(NwdStep.TOGGLE), nwdRetry(stopped, 2, press, false))
        assertEquals(listOf(NwdStep.OPEN_PLAYER), nwdRetry(stopped, 3, press, false))
        assertEquals("it plays", emptyList<NwdStep>(), nwdRetry(plays, 1, press, false))
        val silent = plays.copy(muted = true)
        assertEquals(listOf(NwdStep.APP_IN), nwdRetry(silent, 1, press, false))
        assertEquals("once only", listOf(NwdStep.OPEN_PLAYER), nwdRetry(silent, 2, press, true))
    }

    @Test fun theToggleAndTheUnitsPlayerAreForThePressOnly() {
        for (why in NwdWhy.values().filter { it != NwdWhy.PRESS }) for (tries in 1..3) for (appIn in listOf(false, true))
            for (f in listOf(stopped, plays, plays.copy(muted = true), plays.copy(arm = 0, sounds = false))) {
                val r = nwdRetry(f, tries, why, appIn)
                assertFalse("$why $tries $f: $r", NwdStep.TOGGLE in r || NwdStep.OPEN_PLAYER in r)
            }
        // never in the first plan either
        for (f in listOf(stopped, plays, stopped.copy(source = NWD_RADIO), stopped.copy(muted = true)))
            assertFalse(NwdStep.TOGGLE in nwdPlayPlan(f) || NwdStep.OPEN_PLAYER in nwdPlayPlan(f))
    }

    // the toggle stops a phone that plays: only right after a reading that said "stopped"
    @Test fun noToggleWithoutAFreshStopped() {
        for (tries in 1..3) {
            assertEquals(emptyList<NwdStep>(), nwdRetry(stopped.copy(playing = null), tries, NwdWhy.PRESS, false))
            assertFalse(NwdStep.TOGGLE in nwdRetry(plays, tries, NwdWhy.PRESS, false))
            assertFalse(NwdStep.TOGGLE in nwdRetry(plays.copy(muted = true), tries, NwdWhy.PRESS, false))
        }
    }

    @Test fun theTriesEndWithThePhoneACallOrAnotherSource() {
        for (tries in 1..3) for (f in listOf(stopped.copy(a2dp = false), stopped.copy(a2dp = null), stopped.copy(call = true),
            stopped.copy(source = NWD_RADIO), stopped.copy(source = 7)))
            assertEquals("$f", emptyList<NwdStep>(), nwdRetry(f, tries, NwdWhy.PRESS, false))
        // the start repeats by itself, three plays at most (MusicOnStart.BT_PLAYS)
        for (tries in 1..3) assertEquals(emptyList<NwdStep>(), nwdRetry(stopped, tries, NwdWhy.START, false))
        // after a phrase one more play, and the amplifier is left alone
        assertEquals(listOf(NwdStep.FORCE_PLAY), nwdRetry(stopped, 1, NwdWhy.VOICE, false))
        assertEquals(emptyList<NwdStep>(), nwdRetry(stopped, 2, NwdWhy.VOICE, false))
        assertEquals(emptyList<NwdStep>(), nwdRetry(plays.copy(muted = true), 1, NwdWhy.VOICE, false))
    }

    // --- what is shown --------------------------------------------------------------------------------

    @Test fun playingMeansThePhoneIsHeard() {
        assertTrue(nwdHeard(plays))
        assertTrue("the source isn't told", nwdHeard(plays.copy(source = null)))
        assertFalse(nwdHeard(stopped))
        assertFalse("another app's sound is not the phone's", nwdHeard(stopped.copy(sounds = true)))
        assertFalse(nwdHeard(plays.copy(muted = true)))
        assertFalse(nwdHeard(plays.copy(source = NWD_RADIO)))
        assertFalse(nwdHeard(plays.copy(playing = null)))
    }

    @Test fun theButtonPausesWhatIsHeardAndWakesWhatIsNot() {
        val long = Long.MAX_VALUE
        assertTrue(nwdPressPlays(shown = false, f = stopped, sinceWakeMs = long))
        assertFalse(nwdPressPlays(true, plays, long))
        val silent = plays.copy(arm = 0, sounds = false)
        assertTrue("it runs for nobody: let through, not paused", nwdPressPlays(true, silent, long))
        assertFalse("just tried: now it can be paused", nwdPressPlays(true, silent, 5000))
    }

    @Test fun theTrackSaysWhatIsKnown() {
        val song = NwdSong("Песня", "Группа")
        val t = nwdTrack(UnitLink.BOUND, plays, song, null)
        assertEquals(BtTrack("Песня", "Группа", playing = true, silentUnit = true, phone = true), t)
        assertEquals("no position is told, none is made up", 0L to 0L, t.posMs to t.totalMs)
        assertTrue("just asked for", nwdTrack(UnitLink.BOUND, stopped, song, true).playing)
        assertFalse(nwdTrack(UnitLink.BOUND, plays, song, false).playing)
        assertEquals(false, nwdTrack(UnitLink.BOUND, stopped.copy(a2dp = false), NwdSong(), null).phone)
        for (l in listOf(UnitLink.MISSING, UnitLink.DIFFERENT, UnitLink.SILENT)) nwdTrack(l, NwdFacts(), NwdSong(), null).let {
            assertTrue("$l", it.noControl); assertNull(it.phone); assertFalse(it.playing)
        }
        assertTrue("bound without a word", nwdTrack(UnitLink.BOUND, NwdFacts(), NwdSong(), null).noControl)
        assertFalse(t.noControl)
    }

    @Test fun theTextsAreHonest() {
        assertEquals("Телефон не подключён", btTexts(BtTrack(silentUnit = true, phone = false)).first)
        assertEquals("Телефон не подключён", btTexts(BtTrack(title = "старая песня", silentUnit = true, phone = false)).first)
        val none = btTexts(BtTrack(silentUnit = true, noControl = true))
        assertFalse("the buttons don't work there", "кнопки работают" in none.second)
        assertTrue("where the button leads", "откроет" in none.second)
        // a press that did nothing says why, for a few seconds
        assertEquals("Идёт звонок, музыка подождёт", btTexts(BtTrack("Песня", silentUnit = true, phone = true, note = BtNote.CALL)).second)
        assertEquals("У магнитолы сейчас другой источник звука", btTexts(BtTrack(silentUnit = true, phone = true, note = BtNote.OTHER_SOURCE)).second)
        assertEquals("Телефон подключён, музыка не играет", btTexts(BtTrack(silentUnit = true, phone = true)).second)
        assertEquals("Телефон ещё не передал название трека", btTexts(BtTrack(silentUnit = true, phone = true, playing = true)).second)
        assertEquals("Песня" to "Группа", btTexts(BtTrack("Песня", "Группа", silentUnit = true, phone = true)))
        // the other units as before
        assertEquals("Музыка с телефона" to "магнитола не передаёт название трека, кнопки работают", btTexts(BtTrack(silentUnit = true)))
        assertEquals("Включите музыку" to "", btTexts(BtTrack()))
        assertEquals("Нет трека" to "", btTexts(BtTrack(session = true)))
        assertEquals("Песня" to "Группа", btTexts(BtTrack("Песня", "Группа", session = true)))
    }

    @Test fun theSong() {
        assertEquals(NwdSong("Песня", "Группа"), nwdSong(NwdSong(), " Песня ", "Группа"))
        assertEquals(NwdSong(), nwdSong(NwdSong("Песня", "Группа"), "Not Provided", "not provided"))
        assertEquals(NwdSong(), nwdSong(NwdSong("Песня", "Группа"), null, null))
        // an iPhone's second word on the same song
        assertEquals(NwdSong("Песня", "Группа"), nwdSong(NwdSong("Песня", "Группа"), "Песня • Группа", ""))
        assertEquals(NwdSong("Песня 2", ""), nwdSong(NwdSong("Песня", "Группа"), "Песня 2", null))
        assertEquals("nothing known yet: taken as it is", NwdSong(" •x".trim(), ""), nwdSong(NwdSong(), " •x", null))
        assertTrue(nwdAskSong(titleBlank = true, sinceMs = 10_000))
        assertFalse(nwdAskSong(true, 9_900))
        assertFalse(nwdAskSong(false, 60_000))
    }

    @Test fun theLogHasNoSongs() {
        assertEquals("present, 23 chars", nwdWord("a".repeat(23)))
        assertEquals("blank", nwdWord(" "))
        val bt = source("service/audio/NwdBt.kt")
        for (line in bt.lines().filter { "log(" in it }) {
            assertFalse(line, Regex("""\$\{?(song|s)\.(title|artist)""").containsMatchIn(line))
            assertFalse(line, "getString" in line)
        }
    }

    // --- music on start -------------------------------------------------------------------------------

    // 8N9TN2Y8, 18:11:09: «music on start: playing» over a phone nobody had reached
    @Test fun aStartIsHeardOnlyWhenThePhonePlays() {
        assertEquals(Heard.PHONE, MusicOnStart.heard("bt", any = true, phone = BtPhone(true, true)))
        assertEquals("its sound may not show in Android's", Heard.PHONE, MusicOnStart.heard("bt", false, BtPhone(true, true)))
        assertEquals(Heard.OTHER, MusicOnStart.heard("bt", true, BtPhone(true, false)))
        assertEquals(Heard.OTHER, MusicOnStart.heard("bt", true, BtPhone(false, false)))
        assertEquals(Heard.NOTHING, MusicOnStart.heard("bt", false, BtPhone(true, false)))
        // units that don't tell, and the other sources: any sound, as before
        assertEquals(Heard.SOMETHING, MusicOnStart.heard("bt", true, null))
        assertEquals(Heard.NOTHING, MusicOnStart.heard("bt", false, null))
        assertEquals(Heard.SOMETHING, MusicOnStart.heard("files", true, BtPhone(true, false)))
        assertFalse("the phone" == Heard.OTHER.said)
    }

    @Test fun aConnectedPhoneGetsThreePlays() {
        assertTrue(MusicOnStart.sendDue("bt", 2, MusicOnStart.BT_PLAYS - 1))
        assertFalse(MusicOnStart.sendDue("bt", 3, MusicOnStart.BT_PLAYS))
        // counted by the unit's own word, and only what was sent
        val src = source("service/MusicOnStart.kt")
        assertTrue("phone?.connected ?:" in src)
        assertTrue("if (went) { sent++; if (there) toPhone++ }" in src)
    }

    // --- the radio ------------------------------------------------------------------------------------

    @Test fun theRadioIsTakenFromAndroidOnly() {
        assertEquals(NwdRadioStep.SWITCH, nwdRadioStep(NWD_ANDROID))
        assertEquals(NwdRadioStep.THERE, nwdRadioStep(NWD_RADIO))
        for (s in listOf(null, 1, 2, 7, 8, -125)) assertEquals("$s", NwdRadioStep.REFUSE, nwdRadioStep(s))
    }

    @Test fun theTunersWordIsBelievedOnlyWhenItIsAFrequency() {
        assertEquals(RadioState(65536, 10170, name = "Europa"), nwdRadioState(0, 10170, " Europa "))
        assertEquals(RadioState(65538, 8750), nwdRadioState(2, 8750, null))
        assertEquals("the low FM", RadioState(65537, 7200), nwdRadioState(7, 7200, ""))
        assertEquals(RadioState(0, 531), nwdRadioState(3, 531, ""))
        assertEquals("AM3 as the last AM we show", RadioState(1, 999), nwdRadioState(5, 999, ""))
        assertNull("FM in kHz", nwdRadioState(0, 101700, ""))
        assertNull("AM of nowhere", nwdRadioState(3, 10170, ""))
        assertNull(nwdRadioState(9, 10170, ""))
        assertNull(nwdRadioState(-1, 10170, ""))
        assertNull(nwdRadioState(0, 0, ""))
        assertEquals("101.70", nwdRadioState(0, 10170, "")!!.freqText)
        assertEquals("531", nwdRadioState(3, 531, "")!!.freqText)
    }

    // --- nothing lost when the unit ends the app at a switch --------------------------------------------

    @Test fun everythingIsSafeBeforeTheSourceIsAskedFor() {
        val kernel = source("service/audio/NwdKernel.kt")
        val ask = kernel.substringAfter("suspend fun request(")
        assertTrue("saved first", ask.indexOf("SourceSwitch.prepare(") in 0 until ask.indexOf("sendBroadcast("))
        assertEquals("the one place that asks for a source", 1, Regex("Intent\\(NWD_CHANGE_SOURCE\\)").findAll(kernel).count())
        for (f in listOf("service/audio/NwdBt.kt", "service/audio/NwdBackends.kt")) assertFalse(f, "NWD_CHANGE_SOURCE" in source(f))
        val s = source("service/audio/SourceSwitch.kt")
        val prepare = s.substringAfter("suspend fun prepare(").substringBefore("private fun loud()")
        assertTrue("the focus first, then the quiet, then the disk",
            prepare.indexOf("letGoOfFocus()") in 0 until prepare.indexOf("quiet()") && prepare.indexOf("quiet()") < prepare.indexOf("save(ctx"))
        assertTrue(kg.forester.sg.service.audio.SourceSwitch.FOCUS_GAP_MS >= 600)
        val service = source("service/EcuService.kt")
        val save = service.substringAfter("private val saveDrive: () -> Unit = {").substringBefore("    }")
        for (w in listOf("tracker.saveNow()", "logger?.flush()", "defogLogger?.flush()")) assertTrue(w, w in save)
    }

    // a row is added to, not replaced: the half written before a switch of the source is counted once, with all its columns
    @Test fun theBucketUnderWayIsCountedOnce() {
        val save = source("service/TripTracker.kt").substringAfter("fun saveNow() {").substringBefore("\n    }")
        assertTrue("flushBucket()" in save)
        assertFalse("written, then written again with the rest: twice in the row", "addBucket(" in save)
        assertTrue("BUCKET_ADD_SQL" in source("data/Db.kt").substringAfter("fun addBucket(").substringBefore("\n    }"))
    }

    // --- what a sent log can tell ---------------------------------------------------------------------

    @Test fun theServiceShowsInASentLogAndIsNoSignOfAFamily() {
        assertTrue(LOG_PREFIXES.any { NWD_BT.startsWith(it) })
        assertFalse(FAMILY_PREFIXES.any { NWD_BT.startsWith(it) })
        assertTrue(LOG_PREFIXES.containsAll(FAMILY_PREFIXES))
        assertTrue("LOG_PREFIXES" in source("service/BtAudio.kt").substringAfter("fun logPick("))
        // Android 11+ hides a package that isn't asked for
        assertTrue("<package android:name=\"com.bt.bc03\" />" in File("src/main/AndroidManifest.xml").readText())
    }

    /** 8N9TN2Y8, 2026-12-27: a page's click stopped the radio and the phone's music. */
    @Test fun `our sounds take the speakers from what the unit plays itself`() {
        assertTrue("the radio", nwdOwnPlays(NWD_RADIO, 0))
        assertTrue("the phone's music", nwdOwnPlays(NWD_ANDROID, NWD_ARM_BT))
        assertTrue("another source of the unit's", nwdOwnPlays(7, null))
        assertFalse("an app of Android's", nwdOwnPlays(NWD_ANDROID, 0))
        assertFalse("a unit that tells nothing clicks as before", nwdOwnPlays(null, null))
    }

    @Test fun `the radio goes back on after our sound, not against the driver`() {
        assertTrue(nwdRadioBack(NWD_ANDROID, 0, ours = true, opened = true))
        assertTrue("the unit's own radio app had it", nwdRadioBack(NWD_ANDROID, 0, ours = false, opened = false))
        assertFalse("switched off meanwhile", nwdRadioBack(NWD_ANDROID, 0, ours = true, opened = false))
        assertFalse("still on", nwdRadioBack(NWD_RADIO, 0, ours = true, opened = true))
        assertFalse("the phone's music turned on meanwhile", nwdRadioBack(NWD_ANDROID, NWD_ARM_BT, ours = true, opened = true))
        assertFalse("a call", nwdRadioBack(-125, 0, ours = true, opened = true))
        assertFalse("not told", nwdRadioBack(null, null, ours = true, opened = true))
    }
}

package kg.forester.sg

import kg.forester.sg.service.TapLevel
import kg.forester.sg.service.TapPlayer
import kg.forester.sg.service.TapTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TapSoundTest {
    private class Out : TapPlayer.Out {
        val log = mutableListOf<String>()
        var next = 10
        val gains = mutableListOf<Float>()
        override fun play(gain: Float): Int { gains += gain; val s = next++; log += "play$s"; return s }
        override fun stop(stream: Int) { log += "stop$stream" }
    }

    /** Holds what was posted, as the sound's own thread would until it gets to it. */
    private class Later {
        val jobs = mutableListOf<Runnable>()
        val post: (Runnable) -> Unit = { jobs += it }
        fun run() { jobs.forEach { it.run() }; jobs.clear() }
    }

    /** Each look at the clock is a second later: taps far apart, unless a test says otherwise. */
    private fun apart(): () -> Long { var t = 0L; return { t += 1000; t } }

    private fun player(out: Out, later: Later, on: Boolean = true, now: () -> Long = apart()) =
        TapPlayer(out, later.post, on, now = now).apply { ready = true }

    @Test fun theTapItselfOnlyPosts() {
        val out = Out()
        val later = Later()
        player(out, later).tap()
        assertTrue("nothing audio on the tapping thread", out.log.isEmpty())
        later.run()
        assertEquals(listOf("play10"), out.log)
    }

    @Test fun aRepeatedTapRestartsAndDoesNotStack() {
        val out = Out()
        val later = Later()
        val p = player(out, later)
        p.tap(); later.run()
        p.tap(); later.run()
        p.tap(); later.run()
        assertEquals(listOf("play10", "stop10", "play11", "stop11", "play12"), out.log)
    }

    @Test fun switchedOffIsSilentAndPostsNothing() {
        val out = Out()
        val later = Later()
        val p = player(out, later, on = false)
        p.tap()
        assertTrue(later.jobs.isEmpty())
        p.enabled = true
        p.tap(); later.run()
        assertEquals(listOf("play10"), out.log)
        p.enabled = false
        p.tap()
        assertTrue(later.jobs.isEmpty())
    }

    @Test fun beforeTheSoundIsLoadedATapDoesNothing() {
        val out = Out()
        val later = Later()
        val p = TapPlayer(out, later.post, true, now = apart())
        p.tap(); later.run()
        assertTrue(out.log.isEmpty())
        p.ready = true
        p.tap(); later.run()
        assertEquals(listOf("play10"), out.log)
    }

    @Test fun aFailedPlayIsNotStoppedLater() {
        val out = object : TapPlayer.Out {
            val stops = mutableListOf<Int>()
            override fun play(gain: Float) = 0 // SoundPool's answer when it could not play
            override fun stop(stream: Int) { stops += stream }
        }
        val later = Later()
        val p = TapPlayer(out, later.post, true, now = apart()).apply { ready = true }
        p.tap(); later.run()
        p.tap(); later.run()
        assertTrue(out.stops.isEmpty())
    }

    // ---- the wiring: this module has no device tests, so the source says what is wired ----

    @Test fun noMoreThanOneClickPer80Ms() {
        val out = Out()
        val later = Later()
        var t = 0L
        val p = player(out, later) { t }
        for (at in listOf(0L, 40L, 79L, 80L, 120L, 160L)) { t = at; p.tap(); later.run() }
        assertEquals("at 0, 80 and 160", 3, out.gains.size)
    }

    @Test fun theLevelIsWhatIsPlayedAndAPickedOneIsHeardAtOnce() {
        val out = Out()
        val later = Later()
        val p = player(out, later) { 0L }
        p.tap(); later.run()
        p.level = TapLevel.QUIET
        p.preview(); later.run()
        assertEquals(listOf(TapLevel.NORMAL.gain, TapLevel.QUIET.gain), out.gains)
        p.enabled = false
        p.preview()
        assertTrue(later.jobs.isEmpty())
    }

    @Test fun levelsAreFarBelowFullScale() {
        assertEquals(0.0631f, TapLevel.QUIET.gain, 0.0005f)
        assertEquals(0.2512f, TapLevel.NORMAL.gain, 0.0005f)
        for (l in TapLevel.entries) assertEquals(l, TapLevel.of(l.id))
        assertEquals(TapLevel.NORMAL, TapLevel.of(null))
        assertEquals(TapLevel.NORMAL, TapLevel.of("?"))
    }

    @Test fun theTickIsShortFullScaleAndSoftAtTheEdges() {
        val pcm = TapTick.pcm()
        assertEquals(TapTick.RATE * TapTick.MS / 1000, pcm.size)
        assertTrue(TapTick.MS in 10..20)
        assertEquals(Short.MAX_VALUE.toInt(), pcm.maxOf { kotlin.math.abs(it.toInt()) })
        assertEquals(0, pcm.first().toInt())
        assertEquals(0, pcm.last().toInt())
    }

    @Test fun theWavHeaderMatchesTheSamples() {
        val pcm = TapTick.pcm()
        val b = java.nio.ByteBuffer.wrap(TapTick.wav(pcm)).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        fun tag(at: Int) = String(b.array(), at, 4)
        assertEquals(listOf("RIFF", "WAVE", "fmt ", "data"), listOf(0, 8, 12, 36).map(::tag))
        assertEquals(b.capacity() - 8, b.getInt(4))
        assertEquals("PCM, mono", listOf(1, 1), listOf(b.getShort(20).toInt(), b.getShort(22).toInt()))
        assertEquals(TapTick.RATE, b.getInt(24))
        assertEquals(TapTick.RATE * 2, b.getInt(28))
        assertEquals(16, b.getShort(34).toInt())
        assertEquals(pcm.size * 2, b.getInt(40))
        assertEquals(44 + pcm.size * 2, b.capacity())
        assertEquals(pcm[100], b.getShort(44 + 200))
    }

    private val ui = File("src/main/java/kg/forester/sg/ui")
    private val components = File(ui, "Components.kt").readText()
    private val activity = File("src/main/java/kg/forester/sg/MainActivity.kt").readText()
    private val sound = File("src/main/java/kg/forester/sg/service/TapSound.kt").readText()

    private fun body(src: String, head: String): String {
        val from = src.indexOf(head)
        assertTrue("no $head", from >= 0)
        val to = src.indexOf("\n}\n", from)
        return src.substring(from, to)
    }

    @Test fun everySharedButtonTapsThroughTheSound() {
        for (head in listOf("fun Chip(", "fun ActionButton(", "fun SmallAction(", "internal fun Pill(", "fun IconTap(", "fun SwitchRow(")) {
            val b = body(components, head)
            assertTrue("$head has no sound", ".tapClickable(" in b)
            assertFalse("$head has a silent click left", ".clickable(" in b)
        }
        val rail = body(activity, "private fun RailItem(")
        assertTrue(".tapClickable(" in rail)
        assertFalse(".clickable(" in rail)
    }

    @Test fun thePhoneMenuTapsToo() {
        val menu = body(activity, "private fun PhoneMenu(")
        // the row of each screen and the way out; the dim background around the list only closes it
        assertEquals(2, Regex("\\.tapClickable").findAll(menu).count())
        assertTrue(".tapClickable(onClick = onMenu)" in body(activity, "private fun NarrowScreen("))
    }

    @Test fun tapClickablePlaysOnAPlainTapOnly() {
        val helper = body(components, "fun Modifier.tapClickable(")
        assertTrue("TapSound.tap()" in helper)
        assertFalse("combinedClickable" in helper)
        assertFalse("onLongClick" in helper)
    }

    @Test fun aSwitchRowChangesFirstSoSwitchingTheSoundOffIsSilent() {
        val b = body(components, "fun SwitchRow(")
        assertTrue(b, Regex("""tapClickable\(role = [^)]*Role\.Switch, afterClick = true\) \{ onChange\(!on\) \}""").containsMatchIn(b))
    }

    @Test fun theSettingIsOnByDefaultAndReachesThePlayer() {
        val repo = File("src/main/java/kg/forester/sg/data/Repo.kt").readText()
        assertTrue("getBoolean(\"buttonSound\", true)" in repo)
        assertTrue(Regex("""putBoolean\("buttonSound", v\).*TapSound\.setEnabled\(v\)""").containsMatchIn(repo))
        assertTrue("TapSound.init(applicationContext, Repo.settings.buttonSound, Repo.settings.buttonSoundLevel)" in activity)
    }

    @Test fun theSettingIsInTheSoundSection() {
        val s = File(ui, "LogSettingsScreens.kt").readText()
        val general = s.substring(s.indexOf("internal fun SoundSettings("))
        assertTrue(Regex("""SwitchRow\("Звук кнопок", "[^"]+", sound\) \{ sound = it; s\.buttonSound = it \}""").containsMatchIn(general))
    }

    @Test fun onlySonificationAndNoFocus() {
        assertTrue("USAGE_ASSISTANCE_SONIFICATION" in sound)
        assertTrue("setMaxStreams(1)" in sound)
        assertFalse("requestAudioFocus" in sound)
        assertFalse("AudioFocusRequest" in sound)
    }

    @Test fun slidersAndGaugesStaySilent() {
        for (f in listOf("Gauges.kt", "LensDial.kt", "CardValue.kt")) assertFalse(f, "TapSound" in File(ui, f).readText())
    }
}

package kg.forester.sg

import android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
import android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE
import android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE
import android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
import android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
import android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE
import android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
import kg.forester.sg.service.SpeechMemory
import kg.forester.sg.ui.MemoryTrim
import kg.forester.sg.ui.MemoryTrim.Part.MAP_POOL
import kg.forester.sg.ui.MemoryTrim.Part.MAP_TILES
import kg.forester.sg.ui.MemoryTrim.Part.MAP_TILES_UNSEEN
import kg.forester.sg.ui.MemoryTrim.Tiles
import kg.forester.sg.ui.MemoryTrim.Part.PICTURES
import kg.forester.sg.ui.MemoryTrim.Part.VOICE
import kg.forester.sg.ui.MemoryTrim.Part.VOICE_EVEN_LINKED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What a memory trim gives back at each of Android's levels (logs of 2026-12: levels 5, 15 and 20 on 9 head units). */
class MemoryTrimTest {
    @Test fun eachLevelAndWhatGoes() {
        // RUNNING_MODERATE (5): the activity calls no trim, nothing goes
        assertEquals(emptySet<MemoryTrim.Part>(), MemoryTrim.plan(TRIM_MEMORY_RUNNING_MODERATE))
        // RUNNING_LOW (10): copies only; the tiles on screen and a voice the ECU may need stay
        assertEquals(setOf(MAP_POOL, PICTURES, VOICE), MemoryTrim.plan(TRIM_MEMORY_RUNNING_LOW))
        // RUNNING_CRITICAL (15): Android is about to kill: the tiles drawn but the visible ones (the window is seen), and
        // the voice even with the ECU connected
        assertEquals(setOf(MAP_POOL, MAP_TILES_UNSEEN, PICTURES, VOICE, VOICE_EVEN_LINKED), MemoryTrim.plan(TRIM_MEMORY_RUNNING_CRITICAL))
        // UI_HIDDEN (20) and the background levels: the window is not seen, its tiles go; the voice stays for the ECU
        for (l in listOf(TRIM_MEMORY_UI_HIDDEN, TRIM_MEMORY_BACKGROUND, TRIM_MEMORY_MODERATE))
            assertEquals("level $l", setOf(MAP_POOL, MAP_TILES, PICTURES, VOICE), MemoryTrim.plan(l))
        // COMPLETE (80): everything, the tiles all of them
        assertEquals(MemoryTrim.Part.entries.toSet() - MAP_TILES_UNSEEN, MemoryTrim.plan(TRIM_MEMORY_COMPLETE))
    }

    /** The review of wip/logs: at RUNNING_CRITICAL the whole tile cache went with the map on screen, which blanked it. */
    @Test fun aMapOnScreenKeepsWhatItShows() {
        val critical = MemoryTrim.plan(TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(Tiles.ALL_BUT_SHOWN, MemoryTrim.tiles(critical, shown = true))
        assertEquals("another screen's map", Tiles.ALL, MemoryTrim.tiles(critical, shown = false))
        for (l in listOf(TRIM_MEMORY_UI_HIDDEN, TRIM_MEMORY_BACKGROUND, TRIM_MEMORY_MODERATE, TRIM_MEMORY_COMPLETE))
            for (shown in listOf(false, true)) assertEquals("level $l", Tiles.ALL, MemoryTrim.tiles(MemoryTrim.plan(l), shown))
        for (shown in listOf(false, true)) assertEquals(Tiles.KEEP, MemoryTrim.tiles(MemoryTrim.plan(TRIM_MEMORY_RUNNING_LOW), shown))
        val trim = File("src/main/java/kg/forester/sg/ui/MemoryTrim.kt").readText()
        assertTrue(trim.contains("when (tiles(p, m.isShown))"))
        assertTrue(trim.contains("c.setStressedMemory(true)"))
        assertTrue(trim.contains("try { c.garbageCollection() } finally { c.setStressedMemory(false) }"))
    }

    @Test fun theVoiceGoesWhenUnusedAndTheEcuCannotNeedItOrAndroidIsAboutToKill() {
        // loaded, unused, critical, ECU connected
        assertTrue(SpeechMemory.unloads(loaded = true, unused = true, critical = false, linkUp = false))
        assertFalse("warnings may come any moment", SpeechMemory.unloads(loaded = true, unused = true, critical = false, linkUp = true))
        assertTrue(SpeechMemory.unloads(loaded = true, unused = true, critical = true, linkUp = true))
        assertFalse("a phrase just said: the next may follow", SpeechMemory.unloads(loaded = true, unused = false, critical = true, linkUp = false))
        assertFalse("nothing loaded", SpeechMemory.unloads(loaded = false, unused = true, critical = true, linkUp = false))
    }

    @Test fun trimFollowsThePlanAndSpeechItsRule() {
        val trim = File("src/main/java/kg/forester/sg/ui/MemoryTrim.kt").readText().substringAfter("fun trim(level: Int)")
        for (p in listOf("MAP_POOL in p", "MAP_TILES in p", "MAP_TILES_UNSEEN in p", "PICTURES in p", "VOICE in p", "critical = Part.VOICE_EVEN_LINKED in p"))
            assertTrue(p, p in trim)
        val speech = File("src/main/java/kg/forester/sg/service/Speech.kt").readText()
        assertTrue(speech.contains("SpeechMemory.unloads(tts != null, idle.due(now(), pressure = true), critical, linkUp())"))
        // the activity trims from RUNNING_LOW on, the service gives back the voice from it on
        val main = File("src/main/java/kg/forester/sg/MainActivity.kt").readText()
        assertTrue(main.contains("if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) giveMemoryBack(level)"))
        assertTrue(main.contains("kg.forester.sg.ui.MemoryTrim.trim(level)"))
    }
}

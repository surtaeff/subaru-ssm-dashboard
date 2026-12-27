package kg.forester.sg

import kg.forester.sg.service.RadioState
import kg.forester.sg.service.audio.RadioBackend
import kg.forester.sg.service.audio.RadioCap
import kg.forester.sg.ui.FmAsk
import kg.forester.sg.ui.RadioUi
import kg.forester.sg.ui.radioInternet
import kg.forester.sg.ui.radioPick
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.unit.dp
import kg.forester.sg.ui.coverSide
import kg.forester.sg.ui.panelWidth

/** FM or internet radio: the driver's pick outlives a tuner that is closed for another source (АМИго, 8N9TN2Y8, 2026-12-27). */
class RadioPickTest {
    @Test fun `a tuner that opens when asked keeps the pick while it is closed`() {
        assertFalse("FM picked, closed for the Bluetooth", radioInternet(chosen = false, drives = false, tryable = true))
        assertFalse("FM picked, open", radioInternet(chosen = false, drives = true, tryable = true))
        assertTrue("the internet picked", radioInternet(chosen = true, drives = true, tryable = true))
        assertTrue("never asked: nobody knows whether it answers", radioInternet(chosen = null, drives = false, tryable = true))
    }

    @Test fun `without a tuner there is only the internet, with a constant one FM comes first`() {
        assertTrue(radioInternet(chosen = false, drives = false, tryable = false))
        assertTrue(radioInternet(chosen = null, drives = false, tryable = false))
        assertFalse(radioInternet(chosen = null, drives = true, tryable = false))
        assertTrue(radioInternet(chosen = true, drives = true, tryable = false))
    }

    @Test fun `only the driver changes a pick`() {
        assertNull("the family isn't told yet and the page shows the internet", radioPick(true, chosen = false, pressed = false, streams = false, demo = false))
        assertEquals(true, radioPick(true, chosen = false, pressed = true, streams = false, demo = false))
        assertEquals(false, radioPick(false, chosen = true, pressed = true, streams = false, demo = false))
        assertEquals("a station plays from it", true, radioPick(true, chosen = false, pressed = false, streams = true, demo = false))
        assertNull("nothing new to keep", radioPick(true, chosen = true, pressed = true, streams = true, demo = false))
    }

    @Test fun `the words beside the cover and the last button have their room with the list open`() {
        // the page's inner width on 800x480, 1024x600 and 1280x720; the five buttons take 352
        for ((w, h) in listOf(744.dp to 220.dp, 968.dp to 300.dp, 1224.dp to 420.dp)) {
            val hero = w - 33.dp - panelWidth(w)
            assertTrue("$w: buttons in $hero", hero >= 380.dp)
            assertTrue("$w: words", hero - 22.dp - coverSide(hero, h) >= 200.dp)
        }
        assertEquals("a wide unit keeps the list as it was", 420.dp, panelWidth(968.dp))
        assertEquals("with room the cover is as tall as its row", 300.dp, coverSide(935.dp, 300.dp))
    }

    @Test fun `the first look keeps what the unit has, the demo nothing`() {
        assertEquals("a phone: the music on start takes the station", true, radioPick(true, chosen = null, pressed = false, streams = false, demo = false))
        assertEquals("FYT", false, radioPick(false, chosen = null, pressed = false, streams = false, demo = false))
        assertNull(radioPick(false, chosen = null, pressed = false, streams = false, demo = true))
        assertNull(radioPick(false, chosen = true, pressed = true, streams = false, demo = true))
    }

    /** A tuner opened when asked; [answers]: it is heard from. */
    private class Asked(val answers: Boolean = true) : RadioBackend {
        val caps0 = MutableStateFlow(emptySet<RadioCap>())
        override val capsFlow = caps0
        override val tryable = true
        override val state = MutableStateFlow(RadioState())
        var ons = 0
        var offs = 0
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun on() { ons++; gate?.await(); if (answers) caps0.value = setOf(RadioCap.SEEK) }
        override suspend fun off() { offs++; caps0.value = emptySet() }
        override suspend fun tune(f: Int) = false
        override fun seek(up: Boolean) {}
        override fun band(b: Int) {}
    }

    private val ctx = android.content.ContextWrapper(null)

    @Test fun `picked again the tuner is asked and FM stays the page`() = runBlocking {
        val t = Asked()
        val ui = RadioUi(t, internet = false, cc = "RU", named = emptyMap(), demo = { false })
        assertTrue(ui.closed)
        ui.turnOn(ctx, byButton = false)
        assertFalse(ui.closed)
        ui.turnOff()
        assertTrue("closed, not turned into the internet", ui.closed && !ui.internet)
        ui.turnOn(ctx, byButton = false)
        assertTrue(ui.tuner && !ui.internet)
        assertEquals(2, t.ons)
        assertEquals(FmAsk.NONE, ui.ask)
    }

    @Test fun `a silent tuner opens no app when only the source was picked`() = runBlocking {
        val ui = RadioUi(Asked(answers = false), internet = false, cc = "RU", named = emptyMap(), demo = { false })
        ui.turnOn(ctx, byButton = false)
        assertEquals(FmAsk.SILENT, ui.ask)
        assertTrue(ui.closed)
        ui.turnOff()
        assertEquals("said once, not on the next visit", FmAsk.NONE, ui.ask)
    }

    @Test fun `left while it is asked, the tuner doesn't stay on`() = runBlocking {
        val t = Asked().apply { gate = CompletableDeferred() }
        val ui = RadioUi(t, internet = false, cc = "RU", named = emptyMap(), demo = { false })
        val on = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { ui.turnOn(ctx, byButton = true) }
        assertEquals(FmAsk.ASKING, ui.ask)
        ui.turnOff()
        t.gate!!.complete(Unit)
        on.join()
        assertFalse("given back after the late answer", ui.tuner)
        assertEquals(FmAsk.NONE, ui.ask)
    }

    @Test fun `the screen closed while it is asked, the radio still opens whole`() = runBlocking {
        val t = Asked().apply { gate = CompletableDeferred() }
        val ui = RadioUi(t, internet = false, cc = "RU", named = emptyMap(), demo = { false })
        val on = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { ui.turnOn(ctx, byButton = false) }
        on.cancel()
        t.gate!!.complete(Unit)
        on.join()
        assertTrue("not left half open", ui.tuner)
        assertEquals(0, t.offs)
        assertEquals(FmAsk.NONE, ui.ask)
    }
}

package kg.forester.sg

import kg.forester.sg.data.BoardPreset
import kg.forester.sg.data.Boards
import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.BuiltInPresets
import kg.forester.sg.data.LOOK_EXTRA
import kg.forester.sg.data.PresetHost
import kg.forester.sg.data.PresetLayout
import kg.forester.sg.data.PresetStore
import kg.forester.sg.data.PresetTryOn
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** «Примерка»: a preset on its screen for a look, nothing kept until «Применить», the screen exactly as it was after «Отмена». */
class TryOnTest {
    private class Host : PresetHost {
        val layouts = hashMapOf("myTiles" to "coolant:1:4::;battery:1:4::;oil:1:4::", "homeTiles" to "coolant:1:1::")
        val extras = hashMapOf("clusterSize" to "1", "tachStyle" to "neon", "speedoStyle" to "neon")
        val prefs = hashMapOf(BoardLook.key("myTiles") to BoardLook(bg = "f:mine.webp").format())
        /** What each screen shows on top of what is kept: null for nothing (the kept one). */
        val shown = HashMap<String, Pair<String, Map<String, String>>?>()
        var writes = 0
        override fun layout(key: String) = layouts[key] ?: ""
        override fun setLayout(key: String, v: String) { writes++; layouts[key] = v }
        override fun extra(name: String) = extras[name] ?: ""
        override fun setExtra(name: String, v: String) { writes++; extras[name] = v }
        override fun pref(key: String) = prefs[key] ?: ""
        override fun setPref(key: String, v: String) { writes++; prefs[key] = v }
        override fun show(key: String, layout: String?, extras: Map<String, String>) { shown[key] = layout?.let { it to extras } }
        fun kept() = Triple(HashMap(layouts), HashMap(extras), HashMap(prefs))
    }

    private fun layout(p: BoardPreset) = PresetLayout.format(Boards.byKey(p.board), p.tiles, p.free)
    private val neon = BuiltInPresets.all.first { it.id == "myTiles/neon" }
    private val ice = BuiltInPresets.all.first { it.id == "myTiles/ice" }
    private val night = BuiltInPresets.all.first { it.id == "homeTiles/night" }

    @Before fun clean() { PresetTryOn.cancel(Host()) }
    @After fun after() { PresetTryOn.cancel(Host()) }

    @Test fun aTryOnWritesNothing() {
        val h = Host()
        val before = h.kept()
        PresetTryOn.start(h, "myTiles", layout(neon), neon.extras)
        assertEquals(0, h.writes)
        assertEquals(before, h.kept())
        assertEquals(layout(neon), h.shown["myTiles"]?.first)
        assertEquals(neon.extras[LOOK_EXTRA], h.shown["myTiles"]?.second?.get(LOOK_EXTRA))
        assertNotNull(PresetTryOn.now)
    }

    @Test fun cancelLeavesTheScreenExactlyAsItWas() {
        val h = Host()
        val before = h.kept()
        PresetTryOn.start(h, "homeTiles", layout(night), night.extras)
        assertTrue(PresetTryOn.cancel(h))
        assertEquals(before, h.kept())
        assertNull("the kept layout and look are shown again", h.shown["homeTiles"])
        assertNull(PresetTryOn.now)
        assertFalse("nothing left to cancel", PresetTryOn.cancel(h))
        assertNull("no «Вернуть» either: nothing changed", PresetStore.prev(h, "homeTiles"))
    }

    @Test fun commitIsApplyWithUndo() {
        val h = Host()
        val before = h.kept()
        PresetTryOn.start(h, "homeTiles", layout(night), night.extras)
        assertTrue(PresetTryOn.commit(h))
        assertNull(PresetTryOn.now)
        assertNull(h.shown["homeTiles"])
        assertEquals(layout(night), h.layouts["homeTiles"])
        assertEquals("lcd_night", h.extras["tachStyle"])
        assertEquals("2", h.extras["clusterSize"])
        // «Вернуть» brings the screen back
        assertTrue(PresetStore.undo(h, "homeTiles"))
        assertEquals(before.first["homeTiles"], h.layouts["homeTiles"])
        assertEquals(before.second, h.extras)
    }

    @Test fun aSecondTryOnReplacesTheFirst() {
        val h = Host()
        val before = h.kept()
        PresetTryOn.start(h, "myTiles", layout(neon), neon.extras)
        PresetTryOn.start(h, "myTiles", layout(ice), ice.extras)
        assertEquals(layout(ice), PresetTryOn.now?.layout)
        assertEquals(layout(ice), h.shown["myTiles"]?.first)
        assertEquals(before, h.kept())
        // one «Отмена» is enough: nothing stacked
        assertTrue(PresetTryOn.cancel(h))
        assertFalse(PresetTryOn.cancel(h))
        assertNull(h.shown["myTiles"])
        assertEquals(before, h.kept())
    }

    @Test fun anotherBoardsTryOnPutsTheFirstBack() {
        val h = Host()
        PresetTryOn.start(h, "myTiles", layout(neon), neon.extras)
        PresetTryOn.start(h, "homeTiles", layout(night), night.extras)
        assertNull("«Мой экран» shows its own again", h.shown["myTiles"])
        assertEquals(layout(night), h.shown["homeTiles"]?.first)
        assertEquals("homeTiles", PresetTryOn.now?.key)
    }

    @Test fun commitWithoutATryOnDoesNothing() {
        val h = Host()
        assertFalse(PresetTryOn.commit(h))
        assertEquals(0, h.writes)
    }

    @Test fun theDieselPresetFillsTheSensorCardsAndUndoEmptiesThem() {
        val h = Host()
        val d = BuiltInPresets.all.first { it.id == "myTiles/diesel" }
        PresetStore.apply(h, "myTiles", layout(d), d.extras)
        assertEquals("rr:P165", h.extras["slot1"])
        assertEquals("rr:P206", h.extras["slot4"])
        assertTrue(PresetStore.undo(h, "myTiles"))
        assertEquals("", h.extras["slot1"])
        assertEquals("", h.extras["slot4"])
    }
}

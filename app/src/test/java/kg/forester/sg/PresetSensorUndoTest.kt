package kg.forester.sg

import kg.forester.sg.data.BoardPreset
import kg.forester.sg.data.Boards
import kg.forester.sg.data.BuiltInPresets
import kg.forester.sg.data.PresetHost
import kg.forester.sg.data.PresetLayout
import kg.forester.sg.data.PresetStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The diesel preset fills the «Датчик» cards with parameters of the ECU and ticks them for reading: «Вернуть» puts back
 * the cards and the set of parameters read, exactly as they were.
 */
class PresetSensorUndoTest {
    /** Like the app's settings: a «rr:» slot ticks its parameter, as RepoPresetHost does. */
    private class Host : PresetHost {
        val layouts = HashMap<String, String>()
        val extras = hashMapOf("slot1" to "", "slot2" to "rr:P8", "slot3" to "", "slot4" to "", PresetStore.WATCH to "P8,P2")
        val prefs = HashMap<String, String>()
        override fun layout(key: String) = layouts[key] ?: ""
        override fun setLayout(key: String, v: String) { layouts[key] = v }
        override fun extra(name: String) = extras[name] ?: ""
        override fun setExtra(name: String, v: String) {
            extras[name] = v
            if (PresetStore.isSlot(name) && v.startsWith("rr:")) {
                val ids = extras[PresetStore.WATCH].orEmpty().split(',').filter { it.isNotBlank() }
                val id = v.removePrefix("rr:")
                if (id !in ids) extras[PresetStore.WATCH] = (ids + id).joinToString(",")
            }
        }
        override fun pref(key: String) = prefs[key] ?: ""
        override fun setPref(key: String, v: String) { prefs[key] = v }
    }

    private fun layout(p: BoardPreset) = PresetLayout.format(Boards.byKey(p.board), p.tiles, p.free)
    private fun shapes() = BuiltInPresets.of("myTiles").map { PresetLayout.shape(Boards.byKey("myTiles"), layout(it)) }.toSet()
    private val diesel get() = BuiltInPresets.all.first { it.id == "myTiles/diesel" }
    private val mine = "coolant:1:2::;battery:1:1::"

    @Test fun theDieselPresetAndBackLeavesTheSensorsAsTheyWere() {
        val h = Host()
        h.layouts["myTiles"] = mine
        val before = HashMap(h.extras)
        PresetStore.apply(h, "myTiles", layout(diesel), diesel.extras, shapes())
        assertEquals("rr:P165", h.extras["slot1"])
        assertEquals("P8,P2,P165,P192,P189,P206", h.extras[PresetStore.WATCH])
        assertTrue(PresetStore.undo(h, "myTiles"))
        assertEquals(mine, h.layouts["myTiles"])
        assertEquals(before, h.extras)
    }

    @Test fun afterAnotherPresetFirstTheSensorsStillComeBack() {
        val h = Host()
        h.layouts["myTiles"] = mine
        val before = HashMap(h.extras)
        val other = BuiltInPresets.of("myTiles").first { it.extras.keys.none(PresetStore::isSlot) && layout(it) != layout(diesel) }
        PresetStore.apply(h, "myTiles", layout(other), other.extras, shapes())
        // a preset after a preset: the driver's own screen stays the one kept, the sensors as they were join it
        PresetStore.apply(h, "myTiles", layout(diesel), diesel.extras, shapes())
        assertEquals(mine, PresetStore.prev(h, "myTiles")!!.first)
        assertTrue(PresetStore.undo(h, "myTiles"))
        assertEquals(mine, h.layouts["myTiles"])
        assertEquals(before, h.extras)
    }

    @Test fun aPresetWithoutSensorsLeavesThemAlone() {
        val h = Host()
        h.layouts["myTiles"] = mine
        val other = BuiltInPresets.of("myTiles").first { it.extras.keys.none(PresetStore::isSlot) && layout(it) != mine }
        PresetStore.apply(h, "myTiles", layout(other), other.extras, shapes())
        val x = PresetStore.prev(h, "myTiles")!!.second
        assertTrue(x.keys.none { PresetStore.isSlot(it) || it == PresetStore.WATCH })
    }
}

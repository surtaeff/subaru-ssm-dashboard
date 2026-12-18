package kg.forester.sg

import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.BoardPreset
import kg.forester.sg.data.Boards
import kg.forester.sg.data.BuiltInPresets
import kg.forester.sg.data.Checked
import kg.forester.sg.data.LOOK_EXTRA
import kg.forester.sg.data.PresetCheck
import kg.forester.sg.data.PresetCodec
import kg.forester.sg.data.PresetFile
import kg.forester.sg.data.PresetHost
import kg.forester.sg.data.PresetLayout
import kg.forester.sg.data.PresetStore
import kg.forester.sg.data.TileCfg
import kg.forester.sg.data.TileStyle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A preset's look: put on with it, brought back by «Вернуть», kept in own presets, sent in codes and files. */
class PresetLookTest {
    private class Host : PresetHost {
        val layouts = HashMap<String, String>()
        val extras = hashMapOf("clusterSize" to "1", "tachStyle" to "neon", "speedoStyle" to "neon")
        val prefs = HashMap<String, String>()
        override fun layout(key: String) = layouts[key] ?: ""
        override fun setLayout(key: String, v: String) { layouts[key] = v }
        override fun extra(name: String) = extras[name] ?: ""
        override fun setExtra(name: String, v: String) { extras[name] = v }
        override fun pref(key: String) = prefs[key] ?: ""
        override fun setPref(key: String, v: String) { prefs[key] = v }
    }

    private fun layout(p: BoardPreset) = PresetLayout.format(Boards.byKey(p.board), p.tiles, p.free)
    private fun shapes(board: String) = BuiltInPresets.of(board).map { PresetLayout.shape(Boards.byKey(board), layout(it)) }.toSet()
    private val known: (String) -> Boolean = { true }
    private val mine = "coolant:1:6::;oil:1:6::"
    private val myLook = BoardLook(TileStyle.ICE, "f:w42.webp", dim = 55).format()

    @Test fun aPresetPutsItsLookOnAndUndoTakesItBack() {
        val h = Host()
        h.layouts["myTiles"] = mine
        h.prefs["look.myTiles"] = myLook
        val neon = BuiltInPresets.all.first { it.id == "myTiles/neon" }
        PresetStore.apply(h, "myTiles", layout(neon), neon.extras, shapes("myTiles"))
        val on = BoardLook.parse(h.prefs["look.myTiles"])
        assertEquals(TileStyle.NEON, on.tile)
        assertEquals("b:wave", on.bg)
        assertTrue(PresetStore.undo(h, "myTiles"))
        assertEquals(mine, h.layouts["myTiles"])
        assertEquals("the driver's own picture is back", myLook, h.prefs["look.myTiles"])
    }

    @Test fun aPresetWithoutALookLeavesTheLookAlone() {
        val h = Host()
        h.layouts["myTiles"] = mine
        h.prefs["look.myTiles"] = myLook
        val plain = BuiltInPresets.all.first { it.id == "myTiles/everyday" }
        assertNull(plain.extras[LOOK_EXTRA])
        PresetStore.apply(h, "myTiles", layout(plain), plain.extras, shapes("myTiles"))
        assertEquals(myLook, h.prefs["look.myTiles"])
        assertTrue(PresetStore.undo(h, "myTiles"))
        assertEquals(myLook, h.prefs["look.myTiles"])
    }

    @Test fun onlyTheLookChangingIsSomethingToGoBackFrom() {
        val h = Host()
        h.layouts["myTiles"] = mine
        val p = BoardPreset("myTiles", "x", tiles = Boards.byKey("myTiles").parse(mine).filter { it.on },
            extras = mapOf(LOOK_EXTRA to BoardLook(TileStyle.RED, "b:redlines").format()))
        PresetStore.apply(h, "myTiles", layout(p), p.extras)
        assertEquals(TileStyle.RED, BoardLook.parse(h.prefs["look.myTiles"]).tile)
        assertTrue(PresetStore.undo(h, "myTiles"))
        assertEquals("", h.prefs["look.myTiles"])
    }

    @Test fun aSnapshotFromBeforeLooksKeepsTheLook() {
        val h = Host()
        h.layouts["myTiles"] = "speed:1:12::"
        h.prefs["presetPrev.myTiles"] = """{"l":"$mine","x":{}}"""
        h.prefs["look.myTiles"] = myLook
        assertTrue(PresetStore.undo(h, "myTiles"))
        assertEquals(mine, h.layouts["myTiles"])
        assertEquals(myLook, h.prefs["look.myTiles"])
    }

    @Test fun theSendersPictureLeavesOursInPlace() {
        val ours = BoardLook(TileStyle.CLASSIC, "f:w7.webp", dim = 20).format()
        val theirs = BoardLook(TileStyle.NEON, BoardLook.OWN_ELSEWHERE, dim = 60).format()
        val put = BoardLook.parse(PresetStore.lookFor(theirs, ours))
        assertEquals(TileStyle.NEON, put.tile)
        assertEquals("f:w7.webp", put.bg)
        assertEquals(60, put.dim)
        // the app's own background replaces ours
        assertEquals("b:hud", BoardLook.parse(PresetStore.lookFor(BoardLook(bg = "b:hud").format(), ours)).bg)
    }

    @Test fun anOwnPresetKeepsTheLookWithItsPicture() {
        val h = Host()
        h.prefs["look.driveTiles"] = myLook
        val p = PresetStore.current(h, "driveTiles", "pedal:1:6::;throttle:1:6::", "Моё", "", "u1")
        assertEquals(myLook, p.extras[LOOK_EXTRA])
        assertTrue(PresetStore.add(h, p))
        assertEquals(myLook, PresetStore.own(h).single().extras[LOOK_EXTRA])
        // the fuel screen has no look
        assertNull(PresetStore.current(h, "fuelTiles", "", "x", "", "u2").extras[LOOK_EXTRA])
    }

    @Test fun aCodeCarriesTheStyleNotThePicture() {
        val p = BoardPreset("myTiles", "Мой неон", tiles = listOf(TileCfg("coolant", true, 6), TileCfg("oil", true, 6)),
            extras = mapOf(LOOK_EXTRA to myLook))
        val code = PresetCodec.encode(p)
        assertTrue(code.length.toString(), code.length < 400)
        val raw = (PresetCodec.decode(code) as PresetCodec.Decoded.Ok).raw
        val sent = BoardLook.parse(raw.extras[LOOK_EXTRA])
        assertEquals(TileStyle.ICE, sent.tile)
        assertEquals(BoardLook.OWN_ELSEWHERE, sent.bg)
        val checked = (PresetCheck.check(raw, emptyMap(), known) as Checked.Ok).preset
        assertEquals(sent, BoardLook.parse(checked.extras[LOOK_EXTRA]))
    }

    @Test fun aHandMadeCodeCantPointAtAFile() {
        val raw = (PresetCodec.decode(PresetCodec.pack(
            """{"v":1,"b":"myTiles","n":"x","t":"coolant:1:12::","x":{"look":"t=led;bg=f:w1.webp"}}""",
        )) as PresetCodec.Decoded.Ok).raw
        val checked = (PresetCheck.check(raw, emptyMap(), known) as Checked.Ok).preset
        assertEquals(BoardLook.OWN_ELSEWHERE, BoardLook.parse(checked.extras[LOOK_EXTRA]).bg)
    }

    @Test fun oldCodesAndOtherScreensHaveNoLook() {
        // as an older version wrote it: no look at all
        val old = BoardPreset("homeTiles", "Старый", tiles = listOf(TileCfg("coolant", true, 1)), extras = mapOf("clusterSize" to "2"))
        val raw = (PresetCodec.decode(PresetCodec.encode(old)) as PresetCodec.Decoded.Ok).raw
        val checked = (PresetCheck.check(raw, emptyMap(), known) as Checked.Ok).preset
        assertEquals(mapOf("clusterSize" to "2"), checked.extras)
        // a look on a screen that has none is dropped
        val fuel = (PresetCodec.decode(PresetCodec.pack(
            """{"v":1,"b":"fuelTiles","n":"x","t":"inst:1:12::","x":{"look":"t=neon"}}""",
        )) as PresetCodec.Decoded.Ok).raw
        assertNull((PresetCheck.check(fuel, emptyMap(), known) as Checked.Ok).preset.extras[LOOK_EXTRA])
    }

    @Test fun builtInLooksAreWellFormed() {
        val styled = BuiltInPresets.all.filter { it.extras.containsKey(LOOK_EXTRA) }
        assertTrue(styled.size >= 6)
        for (p in styled) {
            assertTrue(p.id, p.board in kg.forester.sg.data.LOOK_BOARDS)
            val l = BoardLook.parse(p.extras[LOOK_EXTRA])
            assertEquals(p.id, p.extras[LOOK_EXTRA], l.format())
            assertNull("no file in a built-in", l.file)
        }
        // «Кокпит» on both widget screens with the round dial in the middle
        for (b in listOf("homeTiles", "myTiles")) {
            val c = BuiltInPresets.all.first { it.id == "$b/cockpit" }
            assertEquals(TileStyle.COCKPIT, BoardLook.parse(c.extras[LOOK_EXTRA]).tile)
            assertEquals(1, c.tiles.count { it.style == "cockpit" })
        }
    }

    // ---- the preset file with its picture

    private val picture = ByteArray(50_000) { (it * 31 + 7).toByte() }
    private fun message() = "Пресет CarPulse «Мой неон» для экрана «Мой экран»:\n" +
        PresetCodec.encode(BoardPreset("myTiles", "Мой неон", tiles = listOf(TileCfg("coolant", true, 12)), extras = mapOf(LOOK_EXTRA to myLook)))

    @Test fun aFileCarriesThePicture() {
        val file = PresetFile.write(message(), picture)
        val back = PresetFile.read(file)
        assertEquals(message(), back.text)
        assertArrayEquals(picture, back.image)
        assertFalse(back.damaged)
        assertTrue(PresetCodec.decode(back.text) is PresetCodec.Decoded.Ok)
    }

    @Test fun anOlderVersionStillReadsTheCodeAtTheTop() {
        // it read the first 8 KB of a file as the code's text
        val file = PresetFile.write(message(), picture)
        val old = String(file.toByteArray(Charsets.UTF_8).copyOf(8192), Charsets.UTF_8)
        assertEquals("Мой неон", (PresetCodec.decode(old) as PresetCodec.Decoded.Ok).raw.name)
    }

    @Test fun aFileWithoutAPictureIsTheMessageAsBefore() {
        assertEquals(message(), PresetFile.write(message(), null))
        val back = PresetFile.read(message())
        assertEquals(message(), back.text)
        assertNull(back.image)
        assertFalse(back.damaged)
        // too big a picture isn't written
        assertEquals(message(), PresetFile.write(message(), ByteArray(PresetFile.MAX_IMAGE + 1)))
    }

    @Test fun aCutOrChangedPictureIsRefusedTheCodeStays() {
        val file = PresetFile.write(message(), picture)
        val cut = PresetFile.read(file.substring(0, file.length - 2000))
        assertNull(cut.image)
        assertTrue(cut.damaged)
        assertTrue(PresetCodec.decode(cut.text) is PresetCodec.Decoded.Ok)
        val at = file.indexOf(PresetFile.IMAGE_PREFIX) + PresetFile.IMAGE_PREFIX.length + 100
        val changed = file.substring(0, at) + (if (file[at] == 'A') 'B' else 'A') + file.substring(at + 1)
        assertTrue(PresetFile.read(changed).damaged)
        assertNull(PresetFile.read(changed).image)
        // the reader takes all a file of the biggest picture
        assertTrue(PresetFile.MAX_FILE >= PresetFile.write(message(), ByteArray(PresetFile.MAX_IMAGE)).toByteArray().size)
    }
}

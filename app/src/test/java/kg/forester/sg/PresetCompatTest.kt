package kg.forester.sg

import kg.forester.sg.data.BuiltInPresets
import kg.forester.sg.data.PresetCodec
import kg.forester.sg.data.PresetCodec.Decoded
import kg.forester.sg.data.PresetFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What 1.0-beta20 added to the presets (the line, «На стоянке», «Новый») stays on this unit: codes and files are as they were. */
class PresetCompatTest {
    @Test fun theNewFieldsDoNotTravel() {
        BuiltInPresets.all.forEach { p ->
            val bare = p.copy(short = "", parkedOnly = false, since = 0)
            assertEquals(p.id, PresetCodec.encode(bare, app = "1.0"), PresetCodec.encode(p, app = "1.0"))
        }
    }

    @Test fun everyBuiltInGoesThroughACodeWhole() {
        BuiltInPresets.all.forEach { p ->
            val raw = (PresetCodec.decode(PresetCodec.encode(p)) as Decoded.Ok).raw
            assertEquals(p.id, p.board, raw.board)
            assertEquals(p.id, p.name, raw.name)
            assertEquals(p.id, p.extras, raw.extras)
        }
    }

    @Test fun aFileWithAPictureStillReads() {
        val p = BuiltInPresets.all.first { it.id == "myTiles/sakura" }
        val text = "Пресет:\n" + PresetCodec.encode(p)
        val back = PresetFile.read(PresetFile.write(text, byteArrayOf(1, 2, 3, 4)))
        assertEquals(text, back.text)
        assertTrue(back.image!!.contentEquals(byteArrayOf(1, 2, 3, 4)))
        assertTrue(PresetCodec.decode(back.text) is Decoded.Ok)
    }
}

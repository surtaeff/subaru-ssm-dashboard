package kg.forester.sg

import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.PresetCodec
import kg.forester.sg.data.ThemeCode
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.TileStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeCodeTest {
    private val t = ThemeSpec(
        "t-abc", "Сакура ночью", "graphite", accent = 0xFF7AB6, surface = 0x16121A,
        looks = mapOf("myTiles" to BoardLook(TileStyle.NEON, "b:petals"), "homeTiles" to BoardLook(bg = "f:pic_1.webp", dim = 50)),
    )

    private fun ok(d: ThemeCode.Decoded) = (d as ThemeCode.Decoded.Ok).theme

    @Test fun aCodeComesBackAsACopyWithItsPictureLeftBehind() {
        val code = ThemeCode.encode(t)
        assertTrue(code.startsWith(ThemeCode.PREFIX))
        assertTrue("fits a QR a phone reads: ${code.length}", code.length < 700)
        val back = ok(ThemeCode.decode("Тема:\n$code", newId = "t-new"))
        assertEquals("t-new", back.id)
        assertEquals(t.copy(id = "t-new", looks = t.looks.mapValues { it.value.portable() }), back)
        assertEquals(BoardLook.OWN_ELSEWHERE, back.looks.getValue("homeTiles").bg)
    }

    @Test fun aMessengerBreakingTheLinesDoesNoHarm() {
        val code = ThemeCode.encode(t)
        val broken = "«" + code.chunked(37).joinToString("\n ") + "»"
        assertEquals(ok(ThemeCode.decode(code, "t-1")), ok(ThemeCode.decode(broken, "t-1")))
    }

    @Test fun damageIsTold() {
        val code = ThemeCode.encode(t)
        assertEquals(ThemeCode.Decoded.NoCode, ThemeCode.decode("просто текст"))
        assertEquals(ThemeCode.Decoded.Damaged, ThemeCode.decode(code.dropLast(9)))
        val flipped = code.replaceRange(12, 13, if (code[12] == 'A') "B" else "A")
        assertEquals(ThemeCode.Decoded.Damaged, ThemeCode.decode(flipped))
    }

    @Test fun aPresetCodeAndAThemeCodeAreToldApart() {
        assertTrue(ThemeCode.isTheme(ThemeCode.encode(t)))
        assertNotEquals(ThemeCode.PREFIX, PresetCodec.PREFIX)
        assertEquals(ThemeCode.Decoded.NoCode, ThemeCode.decode("CPP1:AAAA.BBBB"))
    }

    @Test fun aLaterVersionsThemeStillComesIn() {
        val later = ThemeCode.pack("""{"v":3,"id":"t-old","n":"Из будущего","b":"noir","holo":1,"a":"39E6D2"}""")
        val back = ok(ThemeCode.decode(later, "t-here"))
        assertEquals("Из будущего", back.name)
        assertEquals(0x39E6D2, back.accent)
        assertEquals("t-here", back.id)
    }

    @Test fun aFileCarriesThePictureForTheLookThatHadIt() {
        val picture = ByteArray(3000) { (it * 7).toByte() }
        val text = ThemeCode.file(t, picture)
        val f = ThemeCode.readFile(text, "t-f")!!
        assertTrue(f.picture!!.contentEquals(picture))
        assertEquals(ThemeCode.PICTURE_IN_FILE, f.theme.looks.getValue("homeTiles").bg)
        val saved = ThemeCode.withPicture(f.theme, "got_2.webp")
        assertEquals("f:got_2.webp", saved.looks.getValue("homeTiles").bg)
        assertEquals("b:petals", saved.looks.getValue("myTiles").bg)
        assertEquals(50, saved.looks.getValue("homeTiles").dim)
        // the picture could not be kept: the look says one was left behind
        assertEquals(BoardLook.OWN_ELSEWHERE, ThemeCode.withPicture(f.theme, null).looks.getValue("homeTiles").bg)
    }

    @Test fun aFileWithoutAPictureIsTheCodeAlone() {
        val noPic = t.copy(looks = mapOf("myTiles" to BoardLook(TileStyle.ICE)))
        val f = ThemeCode.readFile(ThemeCode.file(noPic, null), "t-g")!!
        assertNull(f.picture)
        assertEquals(TileStyle.ICE, f.theme.looks.getValue("myTiles").tile)
        assertNull(ThemeCode.readFile("CPP1:nothing.here"))
    }
}

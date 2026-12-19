package kg.forester.sg

import kg.forester.sg.data.BoardLook
import kg.forester.sg.data.PresetCodec
import kg.forester.sg.data.PresetFile
import kg.forester.sg.data.SharedImport
import kg.forester.sg.data.SharedImport.Kind
import kg.forester.sg.data.ThemeCode
import kg.forester.sg.data.ThemeSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** One «Импорт» for presets and themes: what came in is told by what is in it (d2-theme2 item 6). */
class SharedImportTest {
    private val theme = ThemeSpec("t-si1", "Лагуна", "lagoon", accent = 0x2FE0A8, looks = mapOf("homeTiles" to BoardLook(bg = "f:own_1.webp")))
    private val picture = ByteArray(300) { (it * 7).toByte() }

    @Test fun codesAreToldApart() {
        assertEquals(Kind.THEME, SharedImport.kind(ThemeCode.message(theme)))
        assertEquals(Kind.THEME, SharedImport.kind("глянь " + ThemeCode.encode(theme) + " норм?"))
        assertEquals(Kind.PRESET, SharedImport.kind("Пресет CarPulse «Город»:\nCPP1:AbCd.EfGh"))
        assertEquals(Kind.NONE, SharedImport.kind("просто текст"))
        assertEquals(Kind.NONE, SharedImport.kind(""))
        assertEquals(Kind.NONE, SharedImport.kind(null))
        // both in one message: the first one
        assertEquals(Kind.PRESET, SharedImport.kind("CPP1:aa.bb и ещё CPT1:cc.dd"))
        assertEquals(Kind.THEME, SharedImport.kind("CPT1:cc.dd и ещё CPP1:aa.bb"))
    }

    @Test fun filesAreToldApartByContentNotName() {
        val themeFile = ThemeCode.file(theme, picture)
        assertTrue(themeFile.contains(PresetFile.IMAGE_PREFIX))
        assertEquals(Kind.THEME, SharedImport.kind(themeFile))
        val presetFile = PresetFile.write("Пресет CarPulse «Город»:\nCPP1:AbCd.EfGh", picture)
        assertEquals(Kind.PRESET, SharedImport.kind(presetFile))
        // the picture's own characters never make it a code
        assertEquals(Kind.NONE, SharedImport.kind(PresetFile.write("ничего", picture)))
    }

    @Test fun aThemeFileReadByThePresetsWindowComesThroughWhole() {
        // the presets window reads a file into its message and its picture; put back together, it is the theme's file
        val parts = PresetFile.read(ThemeCode.file(theme, picture))
        val again = ThemeCode.readFile(PresetFile.write(parts.text, parts.image), newId = "t-again")!!
        assertArrayEquals(picture, again.picture)
        assertEquals("Лагуна", again.theme.name)
        assertEquals(0x2FE0A8, again.theme.accent)
        assertEquals(ThemeCode.PICTURE_IN_FILE, again.theme.looks["homeTiles"]!!.bg)
    }

    @Test fun thePresetsWindowHandsThemesOn() {
        val ui = File("src/main/java/kg/forester/sg/ui/PresetsUi.kt").readText()
        val dialog = ui.substringAfter("internal fun ImportDialog(").substringBefore("CarDialog(")
        assertTrue(dialog.contains("SharedImport.kind(text) != kg.forester.sg.data.SharedImport.Kind.THEME"))
        assertTrue(dialog.contains("ThemeImportDialog(initial = kg.forester.sg.data.PresetFile.write(text, picture), onPreset = { t ->"))
        assertTrue(dialog.contains("}, onClose = onClose)"))
        // a whole code goes at once, one still being typed waits for a pause
        assertTrue(dialog.contains("ThemeCode.decode(text) !is kg.forester.sg.data.ThemeCode.Decoded.Ok) kotlinx.coroutines.delay(THEME_HANDOVER_MS)"))
        // the page goes when the editor opens over the app
        val page = File("src/main/java/kg/forester/sg/ui/PresetsPage.kt").readText()
        assertTrue(page.substringAfter("fun PresetsPage(").substringBefore("PageWindow(").contains("if (ThemeEditor.session != null) onClose()"))
        // and the theme's import tells a preset when it gets one
        val share = File("src/main/java/kg/forester/sg/ui/ThemeShare.kt").readText()
        assertTrue(share.contains("SharedImport.kind(text) == SharedImport.Kind.PRESET"))
    }

    @Test fun aCodeHandedOverMidTypingGoesOnAtItsEnd() {
        // typed in the presets window, the code turns into a theme's at «CPT1:» and the theme's window takes it: the
        // cursor after the text and the field focused, or the rest lands before «CPT1:» (seen on the emulator)
        val share = File("src/main/java/kg/forester/sg/ui/ThemeShare.kt").readText()
        val dialog = share.substringAfter("fun ThemeImportDialog(").substringBefore("CarDialog(")
        assertTrue(dialog.contains("TextFieldValue(start, TextRange(start.length))"))
        assertTrue(dialog.contains("ThemeCode.decode(start) !is ThemeCode.Decoded.Ok"))
        assertTrue(dialog.contains("focus.requestFocus()"))
        assertTrue(share.contains(".focusRequester(focus)"))
    }

    @Test fun aPresetCodeGivenToTheThemesImportOpensThePresetsImport() {
        val share = File("src/main/java/kg/forester/sg/ui/ThemeShare.kt").readText()
        val dialog = share.substringAfter("fun ThemeImportDialog(").substringBefore("CarDialog(")
        // a whole preset code, or a preset file: on, from the theme sheet to the presets window; from that window back to it
        assertTrue(dialog.contains("text.takeIf { presetCodeWhole(it) }"))
        assertTrue(dialog.contains("if (onPreset != null) onPreset(given) else { onClose(); openPresetImport(given) }"))
        val open = share.substringAfter("fun openPresetImport(").substringBefore("\n}\n")
        assertTrue(open.contains("presetImportAsked.value = text"))
        assertTrue(open.contains("presetsAsked.value = board"))
        // the presets window opens with «Импорт» and the code in it, the theme sheet goes
        assertTrue(File("src/main/java/kg/forester/sg/ui/PresetsPage.kt").readText().contains("var importing by remember { mutableStateOf(presetImportAsked.value != null) }"))
        assertTrue(File("src/main/java/kg/forester/sg/ui/PresetsUi.kt").readText().contains("presetImportAsked.value?.also { presetImportAsked.value = null }"))
        assertTrue(File("src/main/java/kg/forester/sg/ui/ThemePicker.kt").readText().contains("LaunchedEffect(presetsOpen) { if (presetsOpen != null) onClose() }"))
        // only a whole code is handed on: a damaged one stays and says what it is
        val code = PresetCodec.encode(kg.forester.sg.data.BuiltInPresets.all.first())
        assertTrue(kg.forester.sg.ui.presetCodeWhole(code))
        assertFalse(kg.forester.sg.ui.presetCodeWhole(code.dropLast(6)))
        assertFalse(kg.forester.sg.ui.presetCodeWhole(ThemeCode.encode(theme)))
    }
}

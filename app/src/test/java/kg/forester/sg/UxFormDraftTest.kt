package kg.forester.sg

import kg.forester.sg.ui.FormDrafts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/uxfix #9: the fuel, LPG and assistant-name forms keep what was typed until «Сохранить», across leaving the tab. */
class UxFormDraftTest {
    @After fun clean() { listOf("t", "fuel", "lpg", "wake").forEach { FormDrafts.clear(it) } }

    @Test fun anEditOutlivesTheScreenUntilSaved() {
        FormDrafts.edit("t", "tank", "60", saved = "50")
        // the tab is left and opened again: a new composition reads the same draft
        assertEquals(mapOf("tank" to "60"), FormDrafts.of("t"))
        assertTrue(FormDrafts.dirty("t"))
        FormDrafts.clear("t")
        assertFalse(FormDrafts.dirty("t"))
        assertEquals(emptyMap<String, String>(), FormDrafts.of("t"))
    }

    @Test fun typedBackToTheSavedValueIsNoChange() {
        FormDrafts.edit("t", "k", "1.100", saved = "1.000")
        FormDrafts.edit("t", "price", "60", saved = "55")
        FormDrafts.edit("t", "k", "1.000", saved = "1.000")
        assertEquals(mapOf("price" to "60"), FormDrafts.of("t"))
        FormDrafts.edit("t", "price", "55", saved = "55")
        assertFalse("nothing left to save", FormDrafts.dirty("t"))
    }

    @Test fun onlyChangedFieldsAreKept() {
        // a refill may calibrate the coefficient meanwhile: an untouched field must read the settings anew
        FormDrafts.edit("t", "tank", "60", saved = "50")
        assertFalse(FormDrafts.of("t").containsKey("k"))
    }

    @Test fun formsAreApart() {
        FormDrafts.edit("fuel", "tank", "60", saved = "50")
        assertFalse(FormDrafts.dirty("lpg"))
        assertFalse(FormDrafts.dirty("wake"))
    }

    @Test fun theThreeFormsUseIt() {
        val ui = File("src/main/java/kg/forester/sg/ui")
        val fuel = File(ui, "LogSettingsScreens.kt").readText().let { it.substring(it.indexOf("internal fun FuelSettings"), it.indexOf("FuelSenderMarks()\n}")) }
        assertTrue(fuel.contains("rememberDraft(\"fuel\"") && fuel.contains("d.saved()") && fuel.contains("UnsavedNote(d)"))
        assertFalse("no field state of its own that a tab switch drops", fuel.contains("by remember { mutableStateOf(fmt("))
        val lpg = File(ui, "LpgUi.kt").readText().let { it.substring(it.indexOf("internal fun LpgSettings"), it.length) }
        assertTrue(lpg.contains("rememberDraft(\"lpg\"") && lpg.contains("d.saved()") && lpg.contains("UnsavedNote(d)"))
        assertFalse(lpg.contains("var tank by remember"))
        val voice = File(ui, "VoiceUi.kt").readText()
        assertTrue(voice.contains("rememberDraft(\"wake\"") && voice.contains("nameDraft.saved()"))
        assertFalse(voice.contains("var wake by remember"))
        // the saves clear the draft only after the form went through: a bad figure keeps what was typed
        val save = fuel.substring(fuel.indexOf("ActionButton(\"Сохранить\""))
        assertTrue(save.indexOf("return@ActionButton") < save.indexOf("d.saved()"))
    }
}

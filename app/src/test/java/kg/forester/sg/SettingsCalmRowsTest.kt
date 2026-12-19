package kg.forester.sg

import kg.forester.sg.ui.CarTokens
import kg.forester.sg.ui.MM_PER_DP_UNKNOWN
import kg.forester.sg.ui.SETTING_TITLE_CALM
import kg.forester.sg.ui.Ui
import kg.forester.sg.ui.parkedSp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The settings list in the calm themes (design-v2 A3): rows of 72 dp, names in the body size, quiet section heads. */
class SettingsCalmRowsTest {
    private fun src(path: String) = File("src/main/java/kg/forester/sg/$path").readText()

    @Test fun aNameComesOutInTheBodySizeOnAParkedPage() {
        // 10" (what is known with no diagonal), 8" and 7": the body size is the secondary one and about 2 sp
        for (mm in listOf(MM_PER_DP_UNKNOWN, 0.15f, 0.13f)) {
            val car = CarTokens(mm)
            val shown = parkedSp(SETTING_TITLE_CALM.value, car)
            val body = car.secondary.value * 1.11f
            assertEquals("$mm", body, shown, body * 0.04f)
        }
        // 20 sp on the 10" screen
        assertEquals(20f, parkedSp(SETTING_TITLE_CALM.value, CarTokens(MM_PER_DP_UNKNOWN)), 0.3f)
    }

    @Test fun aSwitchRowIsTallerAndLinedInTheCalmThemesOnly() {
        val c = src("ui/Components.kt")
        val row = c.substringAfter("fun SwitchRow(").substringBefore("\n}\n")
        assertTrue(row.contains("heightIn(min = if (calm) maxOf(Ui.rowMin, LocalMinTap.current) else LocalMinTap.current)"))
        assertTrue(row.contains("T(title, if (calm) SETTING_TITLE_CALM else 15.sp)"))
        assertTrue(row.contains("drawLine(hair"))
        assertEquals(72f, Ui.rowMin.value, 0f)
    }

    @Test fun theSettingsPagesNameTheirSettingsOneWay() {
        for (f in listOf("ui/LogSettingsScreens.kt", "ui/CarSetup.kt", "ui/VoiceUi.kt", "ui/BrandLogo.kt", "ui/OtherCar.kt")) {
            val t = src(f)
            assertFalse(f, Regex("(?m)^\\s*T\\(\"[^\"]*\", 15\\.sp\\)$").containsMatchIn(t))
        }
        assertTrue(src("ui/LogSettingsScreens.kt").contains("SettingTitle(\"Карусель экранов\")"))
    }

    @Test fun aSectionHeadIsQuietInTheCalmThemes() {
        val s = src("ui/LogSettingsScreens.kt").substringAfter("internal fun SettingsSection(").substringBefore("\n}\n")
        val calm = s.substringAfter("if (p.calm) {").substringBefore("return")
        assertTrue(calm, calm.contains("LocalCar.current.secondary, C.Sub"))
        assertFalse("no band in the calm head", calm.contains("titleBand"))
    }

    @Test fun calmListsHaveTwoLinesOfHintBeforeTheInfo() {
        // design-v2 A3: up to two lines of description in the calm themes' rows, one elsewhere as before
        assertEquals(2, kg.forester.sg.ui.hintLines(true))
        assertEquals(1, kg.forester.sg.ui.hintLines(false))
        assertEquals(kg.forester.sg.ui.HINT_MAX, kg.forester.sg.ui.hintMax(false))
        assertEquals(kg.forester.sg.ui.HINT_MAX_TWO, kg.forester.sg.ui.hintMax(true))
        val long = "Опрос ЭБУ, расход, поездки, логи и уведомление о работе остаются, пока магнитола включена и приложение свёрнуто"
        val (one, _) = kg.forester.sg.ui.hintLine(long, kg.forester.sg.ui.hintMax(false))
        val (two, rest) = kg.forester.sg.ui.hintLine(long, kg.forester.sg.ui.hintMax(true))
        assertTrue(two.length > one.length)
        assertTrue(two.length <= kg.forester.sg.ui.HINT_MAX_TWO)
        assertEquals(null, rest)
        val c = java.io.File("src/main/java/kg/forester/sg/ui/Components.kt").readText()
        assertTrue(c.contains("HintLine(line, { overflow = true }, lines = hintLines(calmHint))"))
        assertTrue(c.contains("HintLine(line, { overflow = true }, Modifier.weight(1f, fill = false), lines = hintLines(calm))"))
    }
}

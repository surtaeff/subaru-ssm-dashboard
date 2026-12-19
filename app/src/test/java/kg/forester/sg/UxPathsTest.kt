package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.ui.SETTINGS_TABS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * wip/uxfix #1: the «A → B» paths in hints, messages and add-on descriptions lead to places that exist. Checked against
 * the code itself: the settings tabs, the menu's screens and the tab chips of «Замеры» and «Мониторинг».
 */
class UxPathsTest {
    private val main = File("src/main/java/kg/forester/sg")
    /** The string literals of each source, one per line: what the person reads, not the comments. */
    private val sources: Map<String, String> by lazy {
        val lit = Regex("\"((?:[^\"\\\\\n]|\\\\.)*)\"")
        main.walkTopDown().filter { it.extension == "kt" }.associate { f ->
            f.relativeTo(main).path to f.readLines().filter { l -> l.trimStart().let { !it.startsWith("//") && !it.startsWith("*") && !it.startsWith("/**") } }
                .flatMap { l -> lit.findAll(l.substringBefore(" // ")).map { it.groupValues[1] } }.joinToString("\n")
        }
    }
    private val tabs = SETTINGS_TABS.map { it.title }.toSet()
    private val screens = Screen.entries.map { it.title }.toSet()

    /** The chips of a screen's own tabs: `Chip("Круги", tab == 2, …)`. */
    private fun tabChips(file: String): Set<String> =
        Regex("Chip\\(\"([^\"]+)\", tab == \\d").findAll(File(main, file).readText()).map { it.groupValues[1] }.toSet()

    /** Every "Настройки → X" in the sources: X is a settings tab. */
    @Test fun settingsPathsStartAtATab() {
        val bad = mutableListOf<String>()
        val re = Regex("(?m)Настройк(?:и|ах) → «?([^»→\"(.,\\n]+?)»?\\s*(?:→|[.,)]|$)")
        sources.forEach { (f, t) -> re.findAll(t).forEach { m -> if (m.groupValues[1].trim() !in tabs) bad += "$f: ${m.value}" } }
        assertEquals(emptyList<String>(), bad)
    }

    /** «Замеры» → «X» and Мониторинг → X name a tab of that screen. */
    @Test fun screenTabPathsExist() {
        val perf = tabChips("ui/PerfScreen.kt")
        val health = tabChips("ui/HealthScreen.kt")
        assertTrue(perf.toString(), "G-метр и крен" in perf && "Круги" in perf)
        assertTrue(health.toString(), "Шины" in health && "Предупреждения" in health)
        val bad = mutableListOf<String>()
        sources.forEach { (f, t) ->
            Regex("«?Замеры»? → «([^»]+)»").findAll(t).forEach { if (it.groupValues[1] !in perf) bad += "$f: ${it.value}" }
            Regex("(?m)«?Мониторинг»? → «?([А-Яа-яЁё ]+?)»?(?=[.,)]|$)").findAll(t).forEach { if (it.groupValues[1].trim() !in health) bad += "$f: ${it.value}" }
        }
        assertEquals(emptyList<String>(), bad)
    }

    /** An add-on's «Настройки: …» lines start at a settings tab or a screen of the menu. */
    @Test fun addonSettingsPathsExist() {
        val bad = AddonCatalog.list.flatMap { a -> a.settings.filter { it.substringBefore(" → ") !in tabs + screens }.map { "${a.id}: $it" } }
        assertEquals(emptyList<String>(), bad)
        val lpg = AddonCatalog.list.first { it.id == AddonCatalog.LPG }
        assertEquals(listOf("Машина и адаптер → ГБО (газ)"), lpg.settings)
    }

    /** #10: «Перейти к настройкам» goes to the tab the add-on's «Настройки:» line names first; the LPG card has one. */
    @Test fun goToSettingsMatchesTheSettingsLine() {
        AddonCatalog.list.forEach { a ->
            val tab = a.settings.firstOrNull()?.substringBefore(" → ")?.let { t -> SETTINGS_TABS.firstOrNull { it.title == t }?.id }
            if (tab != null) assertEquals(a.id, tab, kg.forester.sg.ui.settingsTabOf(a.id))
        }
        assertEquals("car", kg.forester.sg.ui.settingsTabOf(AddonCatalog.LPG))
    }

    /** The empty screens name the button by what it says: «Добавить». */
    @Test fun emptyHintsNameTheAddButton() {
        val bad = sources.filter { (_, t) -> "«Добавить виджет»" in t }.keys
        assertEquals(emptySet<String>(), bad)
        assertTrue(File(main, "ui/HomeEditor.kt").readText().contains("Chip(\"Добавить\", false, { adding = true }"))
    }

    /** Gone for good: the places the manual found wrong. */
    @Test fun knownWrongPathsAreGone() {
        val wrong = listOf("Область видео", "Расход → ГБО", "(Настройки, Машина и адаптер), его добавят", "«G-метр и крен» в функциях", "Настройках → Адаптер")
        val bad = sources.flatMap { (f, t) -> wrong.filter { it in t }.map { "$f: $it" } }
        assertEquals(emptyList<String>(), bad)
    }
}

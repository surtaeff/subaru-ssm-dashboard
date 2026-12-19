package kg.forester.sg

import kg.forester.sg.data.SettingsBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/uxfix #12: Back in «Настройки» goes out, to the screen the driver came from, whatever tab is open. */
class UxSettingsBackTest {
    private val menu = listOf("Home", "Fuel", "Media", "Settings")

    @Test fun backToWhereTheDriverCameFrom() {
        assertEquals("Fuel", SettingsBack.target("Fuel", menu, "Home"))
        assertEquals("Media", SettingsBack.target("Media", menu, "Home"))
    }

    @Test fun unknownOrHiddenGoesToTheUsualPlace() {
        assertEquals("Home", SettingsBack.target(null, menu, "Home"))
        // hidden from the menu meanwhile
        assertEquals("Home", SettingsBack.target("Video", menu, "Home"))
        assertEquals("Home", SettingsBack.target("Settings", menu, "Home"))
        // Home hidden: the first of the menu, as the app's own Back does
        assertEquals("Fuel", SettingsBack.target(null, listOf("Fuel", "Settings"), "Fuel"))
    }

    @Test fun theAppAsksItFirstOnTheSettings() {
        val app = File("src/main/java/kg/forester/sg/MainActivity.kt").readText()
        val general = app.indexOf("BackHandler(enabled = screen != backTo")
        val settings = app.indexOf("BackHandler(enabled = screen == Screen.Settings)")
        // the later handler of the two is asked first
        assertTrue(general in 1 until settings)
        assertTrue(app.contains("LaunchedEffect(screen) { if (screen != Screen.Settings) beforeSettings = screen }"))
        val ui = File("src/main/java/kg/forester/sg/ui/LogSettingsScreens.kt").readText()
        val screen = ui.substring(ui.indexOf("fun SettingsScreen"), ui.indexOf("class SettingsTab"))
        assertTrue("no tab-level Back that would go to the first tab", !screen.contains("BackHandler"))
    }
}

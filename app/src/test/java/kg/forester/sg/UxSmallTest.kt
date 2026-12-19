package kg.forester.sg

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/uxfix: the small ones, checked in the code. */
class UxSmallTest {
    private val ui = File("src/main/java/kg/forester/sg/ui")
    private fun src(f: String) = File(ui, f).readText()

    /** #7: the button to the 3D car's look shows only while the 3D car is on, as the section it leads to. */
    @Test fun lookButtonFollowsThe3dAddon() {
        val car = src("CarSetup.kt")
        val chip = car.indexOf("Chip(\"3D-модель, цвет и номер: Внешний вид\"")
        val guard = car.lastIndexOf("if (kg.forester.sg.addons.Addons.state.collectAsState().value.on.contains(kg.forester.sg.addons.AddonCatalog.CAR3D))", chip)
        assertTrue(chip > 0 && guard > 0 && chip - guard < 200)
        val look = src("LogSettingsScreens.kt")
        val section = look.indexOf("SettingsSection(\"Машина на экране\")")
        assertTrue(look.lastIndexOf("AddonCatalog.CAR3D", section) in section - 200..section)
    }
}

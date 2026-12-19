package kg.forester.sg

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * wip/uxfix #3, #4, #6: the settings stay where they are; where a topic goes on in another tab, a line says where.
 * And «Опрос АКПП» is not offered with a manual gearbox, which has no unit to poll.
 */
class UxCrossRefTest {
    private val ui = File("src/main/java/kg/forester/sg/ui")
    private fun src(f: String) = File(ui, f).readText()
    private fun body(f: String, from: String, to: String): String = src(f).let { it.substring(it.indexOf(from), it.indexOf(to, it.indexOf(from))) }

    @Test fun pollSettingsPointBothWays() {
        val tcu = body("LogSettingsScreens.kt", "private fun TcuRateSetting", "\n}\n")
        assertTrue(tcu.contains("\"Ещё: Машина и адаптер → «Адаптер» и «Шина»\""))
        val car = body("CarSetup.kt", "fun CarAdapterSettings", "\n}\n")
        assertTrue(car.contains("Ещё: Функции → «Быстрый опрос», «AVCS», «Опрос АКПП»"))
    }

    @Test fun transmissionPollOnlyWithAnAutomatic() {
        val tcu = body("LogSettingsScreens.kt", "private fun TcuRateSetting", "\n}\n")
        val guard = tcu.indexOf("if (!mt) {")
        assertTrue(guard > 0 && guard < tcu.indexOf("SettingTitle(\"Опрос АКПП\")") && guard < tcu.indexOf("\"Только температура ATF\""))
        // the fast poll and its care stay for every gearbox
        assertTrue(tcu.indexOf("\"Быстрый опрос (K-Line)\"") < guard && tcu.indexOf("StreamCareSwitch()") > tcu.indexOf("\"Только температура ATF\""))
        val ecu = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue("the service polls no TCU with a manual", ecu.contains("Repo.settings.gearbox != \"mt\") pollTcu(client, now)"))
    }

    @Test fun updatesTpmsAndInjectorsPointToTheOtherPlace() {
        assertTrue(src("LogSettingsScreens.kt").contains("Ещё: Система → «Обновление приложения»"))
        assertTrue(src("HealthScreen.kt").contains("Ещё: Настройки → Функции → «Давление в шинах (TPMS)»"))
        assertTrue(src("LogSettingsScreens.kt").contains("Ещё: размер форсунок виден в Система → «Доработки машины»"))
        assertTrue(src("CanUi.kt").contains("Это же поле — слева в «Топливо»"))
        // the Функции switch's own hint already leads to the tyres tab
        assertTrue(src("LogSettingsScreens.kt").contains("Разрешение и порог — в «Мониторинг» → «Шины»"))
    }
}

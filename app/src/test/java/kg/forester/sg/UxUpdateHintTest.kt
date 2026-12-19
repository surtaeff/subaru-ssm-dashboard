package kg.forester.sg

import kg.forester.sg.ui.updateHint
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/uxfix #5: «Обновление приложения» says what the code does with «Проверять обновления» on and off. */
class UxUpdateHintTest {
    @Test fun theHintFollowsTheSwitch() {
        val on = updateHint(true)
        val off = updateHint(false)
        assertTrue(on, on.contains("Раз в сутки") && on.contains("показывает уведомление"))
        assertTrue(off, off.contains("не ищет") && off.contains("выключено «Проверять обновления»"))
        // both lead to the switch in the other tab
        listOf(on, off).forEach { assertTrue(it, it.endsWith("Ещё: Функции → «Проверять обновления»")) }
    }

    @Test fun theDailyLookIsTheSwitchs() {
        // the hint is only true while checkDaily stops at once with the switch off
        val src = File("src/main/java/kg/forester/sg/data/Updater.kt").readText()
        val daily = src.substring(src.indexOf("fun checkDaily"), src.indexOf("private fun fromApi"))
        assertTrue(daily.contains("if (!s.feature(\"update\") ||"))
        val ui = File("src/main/java/kg/forester/sg/ui/LogSettingsScreens.kt").readText()
        assertFalse("the old hint said it checks daily even when off", ui.contains("Приложение раз в день само проверяет"))
        assertTrue(ui.contains("SettingHint(updateHint(Repo.settings.feature(\"update\")))"))
    }
}

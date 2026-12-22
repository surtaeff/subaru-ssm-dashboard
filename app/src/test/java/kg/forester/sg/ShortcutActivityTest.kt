package kg.forester.sg

import kg.forester.sg.data.InstalledApp
import kg.forester.sg.data.Shortcut
import kg.forester.sg.data.Shortcuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A package with two launcher icons (Maxim's head unit: the settings and «Перезагрузка»): each one can be chosen. */
class ShortcutActivityTest {
    private val pkg = "com.syu.settings"
    private val main = "com.syu.settings.Main"
    private val boot = "com.syu.settings.Reboot"
    private val settings = InstalledApp("Настройки", pkg, null, main)
    private val reboot = InstalledApp("Перезагрузка", pkg, null, boot)
    private val navi = InstalledApp("Навигатор", "ru.yandex.yandexnavi", null, "ru.yandex.yandexnavi.Splash")

    @Test fun bothIconsAreOfferedAndASoleOneGoesByItsPackage() {
        assertEquals(listOf(settings, reboot, navi.copy(activity = null)), Shortcuts.soleAsPackage(listOf(settings, reboot, navi)))
    }

    @Test fun whatWasKeptIsMarked() {
        assertTrue(Shortcuts.isChosen(reboot, pkg, boot, main))
        assertFalse(Shortcuts.isChosen(settings, pkg, boot, main))
        // kept by the package alone: the icon it opens
        assertTrue(Shortcuts.isChosen(settings, pkg, null, main))
        assertFalse(Shortcuts.isChosen(reboot, pkg, null, main))
        assertTrue(Shortcuts.isChosen(navi.copy(activity = null), navi.pkg, null, navi.activity))
        assertFalse(Shortcuts.isChosen(navi, pkg, null, main))
    }

    @Test fun openingThePackageNeverTakesItsOtherIcon() {
        val b = Shortcut(1, "Перезагрузка", pkg, "app", false, activity = boot)
        val s = Shortcut(2, "Настройки", pkg, "wrench", false, activity = main)
        assertNull(Shortcuts.ofPackage(listOf(b), pkg) { main })
        assertEquals(s, Shortcuts.ofPackage(listOf(b, s), pkg) { main })
        assertEquals(s.copy(activity = null), Shortcuts.ofPackage(listOf(b, s.copy(activity = null)), pkg) { null })
    }

    @Test fun savedButtonsOldAndNew() {
        // as beta21 wrote it
        val old = """[{"id":1,"label":"Навигатор","pkg":"ru.yandex.yandexnavi","icon":"navigation","split":true,"phrase":"поехали"}]"""
        val nav = Shortcut(1, "Навигатор", "ru.yandex.yandexnavi", "navigation", true, "поехали")
        assertEquals(listOf(nav), Shortcuts.parse(old))
        assertFalse(Shortcuts.format(listOf(nav)).contains("activity"))
        val both = listOf(nav, Shortcut(2, "Перезагрузка", pkg, "app", false, activity = boot))
        assertEquals(both, Shortcuts.parse(Shortcuts.format(both)))
    }
}

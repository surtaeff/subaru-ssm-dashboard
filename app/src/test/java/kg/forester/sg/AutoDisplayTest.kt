package kg.forester.sg

import kg.forester.sg.data.AutoDisplay
import kg.forester.sg.data.LinkState
import kg.forester.sg.data.ScreenLayout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AutoDisplayTest {
    private val id = AutoDisplay.ID

    @After fun back() { AutoDisplay.load("{}", true); AutoDisplay.pages.value = emptyMap() }

    @Test fun thePageKeepsOffWhatTheCarDrawsItself() {
        val all = intArrayOf(0, 0, 800, 480)
        assertArrayEquals(intArrayOf(0, 90, 800, 480), AutoDisplay.area(800, 480, intArrayOf(0, 90, 800, 480), all))
        assertArrayEquals("no stable part told", intArrayOf(10, 0, 800, 480), AutoDisplay.area(800, 480, null, intArrayOf(10, 0, 900, 480)))
        assertArrayEquals("an empty one is no answer", all, AutoDisplay.area(800, 480, intArrayOf(0, 0, 0, 0), null))
    }

    @Test fun theNoteSaysWhyNothingMoves() {
        assertEquals("", AutoDisplay.note(true, false, LinkState.CONNECTED))
        assertEquals("Откройте CarPulse на телефоне", AutoDisplay.note(false, false, LinkState.NO_CABLE))
        assertEquals("Демо-режим", AutoDisplay.note(false, true, LinkState.NO_CABLE))
        for (l in LinkState.entries - LinkState.CONNECTED) assertTrue("$l", AutoDisplay.note(true, false, l).isNotEmpty())
    }

    @Test fun pagesTurnBothWays() {
        val n = AutoDisplay.cfgOf(id).pages.size
        AutoDisplay.next(id, -1)
        assertEquals(n - 1, AutoDisplay.pageOf(id))
        AutoDisplay.next(id)
        assertEquals(0, AutoDisplay.pageOf(id))
    }

    @Test fun theFirstPagesGoByTheEngine() {
        assertTrue("boost" in AutoDisplay.defaults(true).pages[0].items)
        assertFalse(AutoDisplay.defaults(false).pages.any { "boost" in it.items })
        for (t in listOf(true, false)) for (p in AutoDisplay.defaults(t).pages) if (!p.layout.own) assertEquals(p.layout.slots, p.items.size)
    }

    @Test fun oneSetOfPagesWhateverTheId() {
        val p = AutoDisplay.addPage(id, ScreenLayout.BIG)
        assertEquals(4, AutoDisplay.screens.value.getValue(id).pages.size)
        AutoDisplay.pages.value = mapOf(id to 3)
        AutoDisplay.removePage(id, p.id)
        assertEquals("the page shown is one that is left", 2, AutoDisplay.pageOf(id))
    }

    @Test fun androidAutoFindsTheService() {
        val m = File("src/main/AndroidManifest.xml").readText()
        for (s in listOf("androidx.car.app.CarAppService", "androidx.car.app.category.NAVIGATION", "androidx.car.app.NAVIGATION_TEMPLATES",
            "androidx.car.app.ACCESS_SURFACE", "com.google.android.gms.car.application", "@xml/automotive_app_desc")) assertTrue(s, s in m)
        assertTrue("name=\"template\"" in File("src/main/res/xml/automotive_app_desc.xml").readText())
    }
}

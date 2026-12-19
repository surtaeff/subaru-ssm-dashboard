package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.ComponentPlan
import kg.forester.sg.addons.GpsRate
import org.junit.Assert.assertEquals
import org.junit.Test

class ComponentPlanTest {
    @Test fun everythingOnWantsEverything() =
        assertEquals(setOf(true), ComponentPlan.of(AddonCatalog.registry.ids.toSet()).values.toSet())

    @Test fun nothingOnWantsNothing() = assertEquals(setOf(false), ComponentPlan.of(emptySet()).values.toSet())

    @Test fun theListenerServesMediaMapsAndTheAssistant() {
        listOf("media", "maps", "voice_assistant").forEach { assertEquals(it, true, ComponentPlan.of(setOf(it))[ComponentPlan.MEDIA_LISTENER]) }
        assertEquals(false, ComponentPlan.of(setOf("car3d", "perf", "voice_alerts"))[ComponentPlan.MEDIA_LISTENER])
    }

    @Test fun thePlayersAreTheMedias() {
        val maps = ComponentPlan.of(setOf("maps"))
        assertEquals(false, maps[ComponentPlan.PLAYER])
        assertEquals(false, maps[ComponentPlan.FYT_MUSIC])
        assertEquals(true, ComponentPlan.of(setOf("media"))[ComponentPlan.PLAYER])
    }

    /** The class names are written as text: a moved class would silently stay switched on. */
    @Test fun theNamesAreTheClasses() {
        listOf(ComponentPlan.PLAYER, ComponentPlan.FYT_MUSIC, ComponentPlan.MEDIA_LISTENER).forEach { Class.forName(it) }
    }
}

class GpsRateTest {
    @Test fun runsAndTheMapAreFast() {
        assertEquals(100L, GpsRate.ms(setOf("perf")))
        assertEquals(100L, GpsRate.ms(setOf("maps")))
        assertEquals(100L, GpsRate.ms(AddonCatalog.registry.ids.toSet()))
    }

    @Test fun theRestOnceASecond() {
        assertEquals(1000L, GpsRate.ms(emptySet()))
        assertEquals(1000L, GpsRate.ms(setOf("car3d", "media", "motion")))
    }
}

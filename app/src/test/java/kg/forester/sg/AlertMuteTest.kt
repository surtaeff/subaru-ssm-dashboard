package kg.forester.sg

import kg.forester.sg.data.AlertKinds
import kg.forester.sg.data.AlertMute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AlertMuteTest {
    private val none = AlertMute()

    @Test
    fun nothingSwitchedOffGoesEverywhere() {
        assertEquals(AlertMute.ALL_ON, AlertMute.route(none, "cold", danger = false, firstThisTrip = true))
        assertEquals(AlertMute.ALL_ON, AlertMute.route(none, "hot", danger = true, firstThisTrip = false))
    }

    @Test
    fun anOrdinaryWarningSwitchedOffGoesNowhere() {
        val m = none.show("cold", false)
        // not on the screen, not spoken, not even in the history (a chatty one would push the rest out of its 50 lines)
        assertEquals(AlertMute.NOWHERE, AlertMute.route(m, "cold", danger = false, firstThisTrip = true))
        assertEquals(AlertMute.NOWHERE, AlertMute.route(m, "cold", danger = false, firstThisTrip = false))
        // another kind is not touched
        assertEquals(AlertMute.ALL_ON, AlertMute.route(m, "hot", danger = false, firstThisTrip = true))
    }

    @Test
    fun aSilencedWarningIsShownNotSpoken() {
        val m = none.voice("service", false)
        assertEquals(AlertMute.Route(banner = true, voice = false, history = true), AlertMute.route(m, "service", danger = false, firstThisTrip = true))
    }

    @Test
    fun aDangerSwitchedOffStillComesOnceATripAndAlwaysToTheHistory() {
        val m = none.show("hot", false)
        assertEquals(AlertMute.Route(banner = true, voice = true, history = true), AlertMute.route(m, "hot", danger = true, firstThisTrip = true))
        assertEquals(AlertMute.Route(banner = false, voice = false, history = true), AlertMute.route(m, "hot", danger = true, firstThisTrip = false))
    }

    @Test
    fun aSilencedDangerIsAlwaysShownAndSpokenOnceATrip() {
        val m = none.voice("oilPress", false)
        assertEquals(AlertMute.Route(banner = true, voice = true, history = true), AlertMute.route(m, "oilPress", danger = true, firstThisTrip = true))
        assertEquals(AlertMute.Route(banner = true, voice = false, history = true), AlertMute.route(m, "oilPress", danger = true, firstThisTrip = false))
    }

    @Test
    fun aKindThatCanBeRedIsMutedLikeAnyOtherAtItsOrdinaryLevel() {
        // oil pressure is WARN below the norm and DANGER near zero: off hides the first, keeps the second once a trip
        val m = none.show("oilPress", false)
        assertEquals(AlertMute.NOWHERE, AlertMute.route(m, "oilPress", danger = false, firstThisTrip = true))
        assertTrue(AlertMute.route(m, "oilPress", danger = true, firstThisTrip = true).banner)
    }

    @Test
    fun switchesAndTheirState() {
        val m = none.show("cold", false).voice("service", false)
        assertFalse(m.shown("cold")); assertFalse(m.voiced("cold"))
        assertTrue(m.shown("service")); assertFalse(m.voiced("service"))
        assertTrue(m.any)
        // shown again, it speaks again unless its voice was off by itself
        val back = m.show("cold", true)
        assertTrue(back.voiced("cold"))
        assertFalse(back.show("service", false).show("service", true).voiced("service"))
        assertFalse(AlertMute().any)
    }

    @Test
    fun keptAsTextAndBack() {
        val set = setOf("cold", "tyre", "home-lost")
        assertEquals(set, AlertMute.parse(AlertMute.format(set)))
        assertEquals(emptySet<String>(), AlertMute.parse(""))
        assertEquals(setOf("a", "b"), AlertMute.parse(" a, ,b,"))
    }

    @Test
    fun idsToKinds() {
        assertEquals("tyre", AlertKinds.keyOf("tyreFL"))
        assertEquals("leak", AlertKinds.keyOf("leakRR"))
        // the front/rear speeds rule is its own kind, not a tyre sensor's
        assertEquals("tyres", AlertKinds.keyOf("tyres"))
        assertEquals("test", AlertKinds.keyOf("test1734512345678"))
        assertEquals("testMode", AlertKinds.keyOf("testMode"))
        assertEquals("iam", AlertKinds.keyOf("iamDrop"))
        assertEquals("idleRpm", AlertKinds.keyOf("idleHunt"))
        assertEquals("underboost", AlertKinds.keyOf("underTarget"))
        assertEquals("somethingNew", AlertKinds.keyOf("somethingNew"))
    }

    @Test
    fun theListHasEachIdOnce() {
        val ids = AlertKinds.ALL.flatMap { it.ids }
        assertEquals(ids.size, ids.toSet().size)
        val keys = AlertKinds.ALL.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        AlertKinds.ALL.forEach { assertTrue(it.key, it.title.isNotBlank() && it.sub.isNotBlank()) }
    }

    /** Every id the sources raise (by Alerts.raise or the analyzer's say) has its line in «Предупреждения». */
    @Test
    fun everyRaisedIdIsInTheList() {
        val root = File("src/main/java/kg/forester/sg")
        val raise = Regex("""Alerts\.raise\(\s*"([^"$]+)(\$?)""")
        // the analyzer's own say(); the voice assistant has a say() of its own that is no warning
        val say = Regex("""(?<![.\w])say\(\s*"([^"$]+)(\$?)""")
        val found = HashSet<String>()
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.forEach { f ->
            val calls = if (f.name == "Analyzer.kt") listOf(raise, say) else listOf(raise)
            calls.flatMap { it.findAll(f.readText()).toList() }.forEach { m ->
                val id = m.groupValues[1]
                // a template ("tyre$wheel"): the kind of the id with a wheel in it
                found += if (m.groupValues[2].isNotEmpty()) AlertKinds.keyOf(id + "FL") else id
            }
        }
        assertTrue("the scan found the raises", found.size > 60)
        // "test" + a time: MainActivity's banner for adb screenshots, no warning a driver gets
        val missing = found.filter { it != "test" && AlertKinds.kind(AlertKinds.keyOf(it)) == null }
        assertTrue("not in AlertKinds: $missing", missing.isEmpty())
        assertTrue(AlertKinds.kind(AlertKinds.keyOf(kg.forester.sg.HomeWatch.ALERT_ID)) != null)
    }
}

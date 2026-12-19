package kg.forester.sg

import kg.forester.sg.ui.PermissionPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/uxfix #14: the first run's permissions one at a time with a line of why; experimental adapters marked. */
class UxFirstRunTest {
    private val none: (String) -> Boolean = { false }
    private fun ids(l: List<PermissionPlan.Step>) = l.map { it.id }

    @Test fun aNewInstallGetsLocationThenNotifications() {
        assertEquals(listOf("location", "notify"), ids(PermissionPlan.steps(false, 34, none, emptySet(), none)))
        // Android 12 and older have no notification permission
        assertEquals(listOf("location"), ids(PermissionPlan.steps(false, 31, none, emptySet(), none)))
    }

    @Test fun theMicrophoneOnlyWithTheAssistant() {
        assertEquals(listOf("location", "mic", "notify"), ids(PermissionPlan.steps(true, 34, none, emptySet(), none)))
        assertFalse("mic" in ids(PermissionPlan.steps(false, 34, none, emptySet(), none)))
    }

    @Test fun grantedOrDeniedForGoodIsNotAskedAgain() {
        val granted: (String) -> Boolean = { it.contains("LOCATION") }
        assertEquals(listOf("notify"), ids(PermissionPlan.steps(false, 34, granted, emptySet(), none)))
        // asked before and the system would not show its prompt (denied for good): not at each start
        assertEquals(emptyList<String>(), ids(PermissionPlan.steps(false, 34, none, setOf("location", "notify"), none)))
        // denied once: Android still asks, so the line comes again at a later start
        assertEquals(listOf("location"), ids(PermissionPlan.steps(false, 34, none, setOf("location", "notify"), { it.contains("FINE") })))
        // but not twice in one run
        assertEquals(emptyList<String>(), ids(PermissionPlan.steps(false, 34, none, setOf("location"), { true }, answered = setOf("location", "notify"))))
    }

    @Test fun eachStepHasItsLine() {
        assertTrue(PermissionPlan.LOCATION.line.contains("GPS") && PermissionPlan.LOCATION.line.contains("дня и ночи"))
        assertTrue(PermissionPlan.MICROPHONE.line.contains("голосовой помощник"))
        assertTrue(PermissionPlan.NOTIFICATIONS.line.contains("службы") && PermissionPlan.NOTIFICATIONS.line.contains("предупреждения"))
    }

    @Test fun noMorePromptsOverTheWelcome() {
        val main = File("src/main/java/kg/forester/sg/MainActivity.kt").readText()
        val create = main.substring(main.indexOf("override fun onCreate"), main.indexOf("setContent {"))
        assertFalse(create.contains("requestPermissions("))
        // after the setup, not under it
        assertTrue(main.contains("if (setup) kg.forester.sg.ui.FirstRunSetup { setup = false }\n                            kg.forester.sg.ui.PermissionSteps(!setup)"))
    }

    @Test fun experimentalAdaptersAreMarked() {
        assertEquals(setOf("canable", "mt_bt"), kg.forester.sg.ui.EXPERIMENTAL_ADAPTERS)
        val car = File("src/main/java/kg/forester/sg/ui/CarSetup.kt").readText()
        val first = car.substring(car.indexOf("fun FirstRunSetup"))
        assertTrue(first.contains("adapterChoices.forEach"))
        assertTrue(car.contains("ChoiceRow(\"Адаптер\", adapterChoices, adapter)"))
        assertTrue(car.contains("\"\$l · экспериментально\""))
    }
}

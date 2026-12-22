package kg.forester.sg

import kg.forester.sg.ui.PermissionPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The independent review of wip/uxfix, #14: what it found, fixed. */
class UxReviewPermissionTest {
    @Test fun notNowIsNotKeptAsAsked() {
        // «Продолжить» shows Android's prompt and is kept; «Не сейчас» or a tap beside the box only for this run
        assertTrue(PermissionPlan.persistAsked(true))
        assertFalse(PermissionPlan.persistAsked(false))
        val none: (String) -> Boolean = { false }
        // this run: answered, not again
        assertEquals(emptyList<String>(), PermissionPlan.steps(false, 31, none, emptySet(), none, answered = setOf("location")).map { it.id })
        // not kept as asked: the line may come again once its month is over (see below)
        assertEquals(listOf("location"), PermissionPlan.steps(false, 31, none, emptySet(), none).map { it.id })
    }

    /** Mikhail (TG, 2026-12-22): «После каждого запуска магнитолы просит дать ему каких-то разрешений». */
    @Test fun aNoIsNotAskedAgainAtEveryStart() {
        val none: (String) -> Boolean = { false }
        assertEquals(listOf("notify"), PermissionPlan.steps(false, 34, none, emptySet(), none, postponed = { it == "location" }).map { it.id })
        // denied once: Android's rationale is due at every start, it does not bring the line back either
        assertEquals(emptyList<String>(), PermissionPlan.steps(false, 31, none, setOf("location"), { true }, postponed = { true }).map { it.id })
        val at = 1_000_000L
        assertFalse(PermissionPlan.postponed(0, 0L, at))
        assertTrue(PermissionPlan.postponed(1, at, at + 60_000L))
        assertTrue("the unit's clock went back", PermissionPlan.postponed(1, at, 0L))
        assertFalse("a month later, once more", PermissionPlan.postponed(1, at, at + PermissionPlan.LATER_MS))
        assertTrue("the second no is for good", PermissionPlan.postponed(2, at, at + 10 * PermissionPlan.LATER_MS))
    }

    @Test fun theSpectrumAsksTheSameWay() {
        assertEquals("Спектру нужен доступ к микрофону", kg.forester.sg.ui.SPECTRUM_NEEDS_MIC)
        // one permission, one «asked»: the first run's microphone line and the spectrum's are the same step
        assertEquals(PermissionPlan.MICROPHONE.id, PermissionPlan.SPECTRUM.id)
        assertEquals(PermissionPlan.MICROPHONE.perms, PermissionPlan.SPECTRUM.perms)
        assertTrue(PermissionPlan.SPECTRUM.line.contains("спектр"))
    }

    @Test fun deniedForGoodGoesToAndroidsSettings() {
        // asked, refused twice: Android shows nothing, so «Разрешить» opens the app's settings
        assertTrue(PermissionPlan.deniedForGood(asked = true, granted = false, rationale = false))
        // refused once: Android still asks, the line and the prompt again
        assertFalse(PermissionPlan.deniedForGood(asked = true, granted = false, rationale = true))
        // never asked from here: the line and the prompt
        assertFalse(PermissionPlan.deniedForGood(asked = false, granted = false, rationale = false))
        assertFalse(PermissionPlan.deniedForGood(asked = true, granted = true, rationale = false))
    }
}

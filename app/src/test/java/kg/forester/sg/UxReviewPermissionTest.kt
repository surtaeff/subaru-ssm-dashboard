package kg.forester.sg

import kg.forester.sg.ui.PermissionPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The independent review of wip/uxfix, #14: what it found, fixed. */
class UxReviewPermissionTest {
    @Test fun notNowAsksAgainAtTheNextStart() {
        // «Продолжить» shows Android's prompt and is kept; «Не сейчас» or a tap beside the box only for this run
        assertTrue(PermissionPlan.persistAsked(true))
        assertFalse(PermissionPlan.persistAsked(false))
        val none: (String) -> Boolean = { false }
        // this run: answered, not again
        assertEquals(emptyList<String>(), PermissionPlan.steps(false, 31, none, emptySet(), none, answered = setOf("location")).map { it.id })
        // the next start: nothing kept, the line comes again (the GPS card says «откройте приложение и разрешите»)
        assertEquals(listOf("location"), PermissionPlan.steps(false, 31, none, emptySet(), none).map { it.id })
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

package kg.forester.sg

import kg.forester.sg.service.NavGuidance
import kg.forester.sg.service.NavHint
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Notification access taken back mid-route (review of wip/d2-scene, pre-existing): no removal comes for the
 * navigator's notification after that, and its last turn stayed on the dashboard («Приборка с картой», the nav face).
 */
class NavAccessTest {
    @After fun off() { NavGuidance.hint.value = null }

    @Test fun forgettingTheListenerClearsTheTurn() {
        NavGuidance.hint.value = NavHint("ru.yandex.yandexnavi", "300 м", "Поверните направо на Киевскую", "", null)
        assertNotNull(NavGuidance.hint.value)
        NavGuidance.forget()
        assertNull(NavGuidance.hint.value)
    }

    /** The listener's disconnect goes there, on the hints' own thread after any read still queued. */
    @Test fun theListenerDisconnectClearsIt() {
        val listener = File("src/main/java/kg/forester/sg/service/MediaSessions.kt").readText()
        val body = listener.substringAfter("override fun onListenerDisconnected()", "").substringBefore("}")
        assertTrue("MediaListener.onListenerDisconnected calls NavGuidance.disconnected()", "NavGuidance.disconnected()" in body)
        val guidance = File("src/main/java/kg/forester/sg/service/NavGuidance.kt").readText()
        assertTrue("fun disconnected() = onWorker(::forget)" in guidance)
    }
}

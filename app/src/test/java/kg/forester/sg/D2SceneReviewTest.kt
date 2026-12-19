package kg.forester.sg

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Review of wip/d2-scene: what the code must keep, read from its source (the parts that need a device to run). */
class D2SceneReviewTest {
    private fun src(path: String) = File("src/main/java/kg/forester/sg/$path").readText()

    /**
     * MainActivity is exported: in a release any app could start it with these extras. A made-up turn on the dashboard
     * («navHint») or a start-up picture that never goes («splashStay») are for screenshots of debug builds only.
     */
    @Test fun theScreenshotExtrasWorkOnlyInDebugBuilds() {
        val lines = src("MainActivity.kt").lines()
        for (extra in listOf("\"navHint\"", "\"splashStay\"")) {
            val uses = lines.filter { extra in it && ("getStringExtra" in it || "getBooleanExtra" in it) }
            assertTrue("$extra is read", uses.isNotEmpty())
            for (u in uses) assertTrue("$extra gated by FLAG_DEBUGGABLE: $u", "FLAG_DEBUGGABLE" in u)
        }
    }

    /**
     * The navigation face's «Разрешите доступ к уведомлениям» goes once access is given: it was asked once when the
     * face came up, so after «Разрешить» → the system's settings → back it still asked for what was already allowed.
     */
    @Test fun theNavFaceAsksForNotificationAccessAgainOnReturn() {
        val nav = src("ui/SceneNav.kt")
        assertFalse("asked only once", "remember { kg.forester.sg.service.MediaSessions.allowed(ctx) }" in nav)
        assertTrue("asked again on resume", "Lifecycle.Event.ON_RESUME" in nav && "remember(resumed) { kg.forester.sg.service.MediaSessions.allowed(ctx) }" in nav)
    }
}

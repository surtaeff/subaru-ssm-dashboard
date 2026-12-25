package kg.forester.sg

import kg.forester.sg.data.FrameLog
import kg.forester.sg.data.TierStep
import kg.forester.sg.data.TierSteps
import kg.forester.sg.data.frameBudgetMs
import kg.forester.sg.ui.serviceFirst
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app's own speed: the order of the start, the tier's steps down and the line of frames in the log (beta28). */
class Beta28UiSpeedTest {

    // ---- the start ----

    @Test fun theAppWaitsForTheServiceButNotForLong() = runBlocking {
        var asked = 0
        assertTrue("up on the third look", serviceFirst(capMs = 5_000) { ++asked >= 3 })
        assertEquals(3, asked)
        val t0 = System.nanoTime()
        assertFalse("never up: the app is shown all the same", serviceFirst(capMs = 60) { false })
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 3_000)
    }

    @Test fun aServiceThatIsUpCostsNothing() = runBlocking {
        var asked = 0
        assertTrue(serviceFirst { asked++; true })
        assertEquals(1, asked)
    }

    // ---- the tier ----

    /** [seconds] of 60 frames of [ms] each from [from]; the steps asked for. */
    private fun TierSteps.run(from: Long, seconds: Int, ms: Float): List<TierStep> {
        val steps = ArrayList<TierStep>()
        for (i in 0 until seconds * 60) frame(from + i * 1000L / 60, ms).let { if (it != TierStep.NONE) steps += it }
        return steps
    }

    @Test fun aFastScreenIsJudgedAsOneOfSixtyHertz() {
        assertEquals(33.3f, frameBudgetMs(60f), 0.1f)
        assertEquals(33.3f, frameBudgetMs(120f), 0.1f)
        assertEquals(66.7f, frameBudgetMs(30f), 0.1f)
        // the TECNO's frames of 21-25 ms on 120 Hz
        assertEquals(emptyList<TierStep>(), TierSteps(frameBudgetMs(120f)).run(0, 120, 25f))
    }

    @Test fun aStepThatHelpsStays() {
        val s = TierSteps(budgetMs = 33.3f)
        assertEquals(listOf(TierStep.DOWN), s.run(0, 31, 50f))
        assertEquals(50f, s.before, 0f)
        assertTrue(s.trying)
        assertEquals(emptyList<TierStep>(), s.run(31_000, 60, 28f))
        assertFalse(s.trying)
    }

    @Test fun aStepThatChangesNothingIsTakenBack() {
        val s = TierSteps(budgetMs = 33.3f)
        assertEquals(listOf(TierStep.DOWN), s.run(0, 31, 42f))
        assertEquals(listOf(TierStep.BACK), s.run(31_000, 27, 41f))
        assertEquals(41f, s.now, 0f)
        assertFalse(s.trying)
    }

    @Test fun fasterButStillSlowGoesOnDown() {
        val s = TierSteps(budgetMs = 33.3f)
        assertEquals(listOf(TierStep.DOWN), s.run(0, 31, 90f))
        // a third faster and not enough: the next step is asked for in its turn
        assertEquals(listOf(TierStep.DOWN), s.run(31_000, 40, 60f))
    }

    @Test fun aNewSessionForgetsTheTry() {
        val s = TierSteps(budgetMs = 33.3f)
        assertEquals(listOf(TierStep.DOWN), s.run(0, 31, 42f))
        s.reset()
        assertFalse(s.trying)
        assertEquals(emptyList<TierStep>(), s.run(60_000, 25, 42f))
    }

    // ---- the line of frames ----

    @Test fun oneLineAMinuteWithItsScreen() {
        val lines = ArrayList<String>()
        val log = FrameLog(60_000L) { lines += it }
        for (i in 0..3600) log.frame(i * 1000L / 60, if (i % 100 == 0) 150f else 12f, "Home")
        assertEquals(1, lines.size)
        assertTrue(lines[0], lines[0].startsWith("Home: 3600 in 60 s, p50 12, p95 12, p99 12 ms, over 100 ms: 36"))
    }

    @Test fun aScreenLeftGetsItsOwnLine() {
        val lines = ArrayList<String>()
        val log = FrameLog(60_000L) { lines += it }
        for (i in 0 until 1200) log.frame(i * 1000L / 60, 12f, "Home") // 20 s
        for (i in 0 until 120) log.frame(20_000 + i * 1000L / 60, 40f, "Map") // 2 s: passed through, no line
        for (i in 0 until 1200) log.frame(22_000 + i * 1000L / 60, 30f, "Drive")
        log.frame(42_000, 30f, "Home")
        assertEquals(listOf("Home", "Drive"), lines.map { it.substringBefore(':') })
    }

    @Test fun aScreenThatStandsStillIsNotReported() {
        val lines = ArrayList<String>()
        val log = FrameLog(60_000L) { lines += it }
        for (s in 0 until 300) log.frame(s * 2000L, 20f, "Home")
        assertEquals(emptyList<String>(), lines)
    }

    // ---- a reading redraws what shows it ----

    @Test fun theBusyScreensReadNoValueForTheWholeScreen() {
        // read with «by» in a screen's own body, every reading (7-13 a second) had all of it worked out again
        val whole = Regex("val (\\(?\\w+\\)?) by (Repo\\.(live|guard|rrValues)\\.collectAsState\\(\\)|rememberMetricCtx\\(\\))")
        fun body(file: String, from: String) = java.io.File("src/main/java/kg/forester/sg/ui/$file").readText()
            .substringAfter(from).also { assertTrue("$file: $from", it.length > 100) }.substringBefore("\n}\n")
        for ((file, from) in listOf(
            "Engine3D.kt" to "fun Engine3DTab(", "SensorsScreen.kt" to "fun SensorsScreen(", "LogSettingsScreens.kt" to "fun LogScreen(",
            "LogSettingsScreens.kt" to "private fun CurrentValues(", "PerfTabs.kt" to "fun SpoolTab(", "SceneNav.kt" to "private fun SpeedAndLimit(",
            "HealthScreen.kt" to "private fun BoostCards(",
        )) assertFalse("$file: $from", whole.containsMatchIn(body(file, from)))
    }

    /** A small board's picture is drawn again when a value is another one, when the link went stale, and once a second. */
    @Test fun aPictureOfTheSameValuesIsNotDrawnAgain() {
        val e = kg.forester.sg.ssm.EcuSnapshot(rpm = 800)
        val trip = kg.forester.sg.data.TripState()
        val guard = kg.forester.sg.service.GuardState()
        val rr = mapOf("P8" to 1.0)
        val wide = kg.forester.sg.data.WidebandState()
        fun at(ms: Long, ecu: kg.forester.sg.ssm.EcuSnapshot = e, params: Map<String, Double> = rr, stale: Boolean = false) =
            kg.forester.sg.ui.MetricCtx(ecu, null, trip, null, guard, params, wideband = wide, elapsedMs = ms, stale = stale)
        val a = at(5000)
        assertTrue(a.sameAs(at(5100), 1000))
        assertFalse("another reading", a.sameAs(at(5100, e.copy(rpm = 900)), 1000))
        assertFalse("another parameter", a.sameAs(at(5100, params = mapOf("P8" to 2.0)), 1000))
        assertFalse("the values are old now: the veil", a.sameAs(at(5100, stale = true), 1000))
        assertFalse("a second has passed", a.sameAs(at(6000), 1000))
        assertFalse("never by a clock that went back", a.sameAs(at(4000), 1000))
    }
}

package kg.forester.sg

import kg.forester.sg.data.RrAge
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.GuardState
import kg.forester.sg.service.StreamExtras
import kg.forester.sg.service.afterLinkLoss
import kg.forester.sg.ui.Metrics
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 4QGQ9K3N on beta27 (2026-12-25): «правая показывает угол, а левая сторона 0–1 градус». Its ECU is silent to a stream of 46
 * addresses, so the left angle (0x3D) was read every 30 s, mostly at idle, and stood beside a right one read ten times a second.
 */
class Beta28AvcsSidesLiveTest {
    @After fun clear() = RrAge.clear()

    private val roles = mapOf("fbkc" to "E39", "flkc" to "E41", "iam" to "E1", "avcsInL" to "P49", "ocvInR" to "P52", "ocvInL" to "P53")

    @Test fun theOtherCamshaftsRideBesideTheRightOne() {
        assertEquals(listOf("P49"), EngineGuard.sideRolesOf(roles, 1))
        assertEquals(listOf("P49", "P52", "P53"), EngineGuard.sideRolesOf(roles, 2))
        assertTrue(EngineGuard.sideRolesOf(roles, 0).isEmpty())
        // that ECU's list with them: well under the 46 it is silent to
        assertEquals(38, 23 + StreamExtras.GUARD_ROOM + EngineGuard.sideRolesOf(roles, 2).size)
        assertTrue(EngineGuard.AVCS_ROLES.size + EngineGuard.OCV_ROLES.size <= StreamExtras.SIDES_ROOM)
    }

    /** The whole list silent, the regular one streams: the guard's few and the sides are tried from the next start on. */
    private fun dropped() = StreamExtras().apply {
        assertTrue(silent(withExtras = true, run = 0))
        framed(withExtras = false)
        assertTrue(guardIn())
    }

    @Test fun aStreamSilentWithThemLosesTheCurrentsThenTheAnglesThenTheGuards() {
        val x = dropped()
        assertEquals(2, x.sides)
        assertTrue(x.silent(withExtras = false, run = 0, withGuard = true, withSides = 2))
        assertEquals(1, x.sides)
        assertTrue("the knock values stay in", x.guardIn())
        assertTrue(x.silent(withExtras = false, run = 0, withGuard = true, withSides = 1))
        assertEquals(0, x.sides)
        assertTrue(x.guardIn())
        assertTrue(x.silent(withExtras = false, run = 0, withGuard = true, withSides = 0))
        assertFalse(x.guardIn())
        // the regular list silent as well: it was the ECU, everything goes back
        assertFalse(x.silent(withExtras = false, run = 0))
        assertTrue(x.guardIn())
        assertEquals(2, x.sides)
    }

    @Test fun onceStreamedALaterSilenceIsTheEcus() {
        val x = dropped()
        x.framed(withExtras = false, withGuard = true, withSides = true)
        assertFalse(x.silent(withExtras = false, run = 0, withGuard = true, withSides = 2))
        assertEquals(2, x.sides)
        x.listChanged()
        assertEquals(2, x.sides)
    }

    @Test fun aSideOfHalfAMinuteAgoIsNotOfNow() {
        RrAge.note(listOf("P49"), now = 100_000L)
        assertFalse(RrAge.old("P49", RrAge.SIDES_MS, now = 103_900L))
        assertTrue(RrAge.old("P49", RrAge.SIDES_MS, now = 104_100L))
        assertFalse("never noted: the demo, OBD-II, a temperature", RrAge.old("P2", now = 1_000_000L))
        assertEquals(mapOf("P2" to 80.0), RrAge.fresh(mapOf("P49" to 1.0, "P2" to 80.0), now = 130_000L))
        val all = mapOf("P49" to 1.0, "P2" to 80.0)
        assertTrue("nothing copied while all is of now", RrAge.fresh(all, now = 101_000L) === all)
        // shorter than the 15 s a difference of the sides takes to be told as a jumped belt
        assertTrue(RrAge.SIDES_MS < 15_000L)
        val guard = File("src/main/java/kg/forester/sg/service/EngineGuard.kt").readText()
        for (r in listOf("avcsInL", "avcsExL", "avcsExR", "camInL", "camInR", "camExL", "camExR"))
            assertTrue(r, "side(\"$r\")" in guard && " v(\"$r\")" !in guard)
    }

    @Test fun theCardSaysTheLeftSideIsNotKnownNow() {
        assertEquals("впуск Л — П 25°", Metrics.avcsSidesText(null, 25f, null, null, old = true))
        assertEquals("впуск Л 25° П 25°", Metrics.avcsSidesText(25f, 25f, null, null))
        assertFalse(GuardState(avcsOthersOld = true).afterLinkLoss().avcsOthersOld)
    }

    /** «В «Мой экран» карточка AVCS показывает одну сторону»: a dial got no line with the sides. */
    @Test fun aDialHasTheLineToo() {
        val ui = "src/main/java/kg/forester/sg/ui/"
        assertTrue("note = sub), t.style, mm)" in File(ui + "MyScreen.kt").readText())
        assertTrue("note = extra.takeIf { info == \"home.avcs\" })" in File(ui + "HomeScreen.kt").readText())
        assertTrue("m.note?.let { FitText(it" in File(ui + "CardValue.kt").readText())
    }
}

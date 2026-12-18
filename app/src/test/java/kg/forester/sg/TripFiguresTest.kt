package kg.forester.sg

import kg.forester.sg.data.TripState
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.GuardState
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import kg.forester.sg.ui.Metrics
import kg.forester.sg.ui.plateAlpha
import kg.forester.sg.ui.warmBadgeOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The styled cards' trip figures (min / average / max) and their «ПРОГРЕВ» badge. */
class TripFiguresTest {
    /** «Синий LED» promises min/max on every card: the injectors' duty, IAM and the knock corrections were never kept. */
    @Test fun theCardsOfTheLookPresetsHaveTheirFigures() {
        val e = EcuSnapshot(rpm = 3000, injPwMs = 4f, mafGs = 20f)
        val s = EngineGuard.rangeSample(e, null, TripState(), null, GuardState(iam = 1f, fbkc = -1.4f, flkc = -0.35f))
        assertEquals(10f, s["injDuty"]!!, 1e-4f) // 4 ms × 3000 / 1200
        assertEquals(1f, s["iamV"]!!, 0f)
        assertEquals(-1.4f, s["fbkc"]!!, 0f)
        assertEquals(-0.35f, s["flkc"]!!, 0f)
        for (id in listOf("afr", "afcorr", "aflearn", "battery", "fbkc", "flkc", "iamV", "timing", "boost", "intake", "coolant", "oil",
            "rpm", "load", "maf", "injDuty")) assertTrue(id, id in EngineGuard.RANGE_KEYS)
    }

    @Test fun theTransmissionsToo() {
        val s = EngineGuard.rangeSample(EcuSnapshot(rpm = 2000), TcuSnapshot(lockUpPct = 100f, slipPct = 3f, transferPct = 40f),
            TripState(), null, GuardState())
        assertEquals(100f, s["lockupPct"]!!, 0f)
        assertEquals(3f, s["slip"]!!, 0f)
        assertEquals(40f, s["transfer"]!!, 0f)
    }

    /** Every id kept is one a card shows by (a catalogue value or a «Динамика» card): a misspelt one would keep nothing. */
    @Test fun everyKeptIdIsACardsId() {
        val drive = setOf("pedal", "throttle", "boost", "load", "rpm", "avcs", "injDuty", "maf", "throttleMotor", "wgdc")
        for (id in EngineGuard.RANGE_KEYS) assertTrue(id, Metrics.of(id, emptyList()) != null || id in drive)
        assertNotNull(Metrics.of("gaugeKpa", emptyList()))
    }

    @Test fun warmUpBadgeOnlyWhileTheEngineRuns() {
        // cold and running: both cards
        assertTrue(warmBadgeOn("coolant", running = true, cold = true, oilC = 30f))
        assertTrue(warmBadgeOn("oil", running = true, cold = true, oilC = 30f))
        // the coolant warm, the oil not yet: only the oil
        assertFalse(warmBadgeOn("coolant", running = true, cold = false, oilC = 60f))
        assertTrue(warmBadgeOn("oil", running = true, cold = false, oilC = 60f))
        // the link lost while cold: the guard keeps «cold», the cards show «—», no badge
        assertFalse(warmBadgeOn("coolant", running = false, cold = true, oilC = null))
        assertFalse(warmBadgeOn("oil", running = false, cold = true, oilC = null))
        // no oil figure: only the guard's own call
        assertFalse(warmBadgeOn("oil", running = true, cold = false, oilC = null))
        assertFalse(warmBadgeOn("battery", running = true, cold = true, oilC = 30f))
    }

    /** A light theme washes the picture out towards white: a styled card's dark plate stays dark enough for its light text. */
    @Test fun platesStayDarkInALightTheme() {
        assertEquals(0.75f, plateAlpha(0.4f, lightTheme = true), 0f)
        assertEquals(0.9f, plateAlpha(0.9f, lightTheme = true), 0f)
        // a dark theme dims the picture towards black: the slider is the driver's
        assertEquals(0.4f, plateAlpha(0.4f, lightTheme = false), 0f)
    }
}

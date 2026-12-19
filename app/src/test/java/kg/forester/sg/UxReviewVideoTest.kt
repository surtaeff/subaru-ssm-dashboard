package kg.forester.sg

import kg.forester.sg.data.GpsFix
import kg.forester.sg.ui.VideoMoving
import kg.forester.sg.video.MoveJudge
import kg.forester.sg.video.VideoDriving
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The independent review of wip/uxfix, #15: what it found, fixed. */
class UxReviewVideoTest {
    private fun fix(kmh: Float, at: Long, accuracyM: Float = 5f, accuracyKnown: Boolean = true) =
        GpsFix(speedKmh = kmh, altitudeM = 0.0, accuracyM = accuracyM, satellites = 8, timeMs = 0L, arrivedMs = at, accuracyKnown = accuracyKnown)

    @Test fun theDemosMadeUpDriveMovesNoFilm() {
        // the demo writes its drive into the ECU's values and the GPS both
        val j = MoveJudge()
        assertNull(j.update(60, fix(60f, 1_000L), demo = true, now = 1_000L))
        assertFalse(j.moving)
        j.update(60, null, demo = false, now = 2_000L)
        assertTrue("the car's own speed counts at once", j.moving)
        j.update(60, fix(60f, 2_500L), demo = true, now = 2_500L)
        assertFalse(j.moving)
    }

    @Test fun gpsAloneMovesOnlyAfterThreeSeconds() {
        val j = MoveJudge()
        // the ECU at 0, the fix at 8 km/h: not yet, look again when the hold is up
        assertEquals(VideoDriving.GPS_HOLD_MS, j.update(0, fix(8f, 10_000L), false, 10_000L))
        assertFalse(j.moving)
        j.update(0, fix(8f, 11_500L), false, 11_500L)
        assertFalse(j.moving)
        j.update(0, fix(8f, 12_999L), false, 12_999L)
        assertFalse(j.moving)
        j.update(0, fix(8f, 12_999L), false, 13_000L)
        assertTrue("a broken speed sensor is still caught by a sustained GPS speed", j.moving)
    }

    @Test fun aDriftSpikeIsNotMoving() {
        val j = MoveJudge()
        j.update(0, fix(7f, 1_000L), false, 1_000L)
        j.update(0, fix(1f, 2_000L), false, 2_000L) // back under 5: the hold starts over
        j.update(0, fix(7f, 2_500L), false, 2_500L)
        j.update(0, fix(7f, 4_500L), false, 4_500L)
        assertFalse(j.moving)
        // no ECU at all: the same rule
        val n = MoveJudge()
        n.update(null, fix(9f, 0L + 1), false, 1)
        n.update(null, fix(9f, 3_001L), false, 3_001L)
        assertTrue(n.moving)
    }

    @Test fun aPoorFixDoesNotCount() {
        val j = MoveJudge()
        j.update(0, fix(30f, 1_000L, accuracyM = 45f), false, 1_000L)
        j.update(0, fix(30f, 4_500L, accuracyM = 45f), false, 4_500L)
        assertFalse(j.moving)
        // a receiver that tells no accuracy is taken as it is
        val u = MoveJudge()
        u.update(0, fix(30f, 1_000L, accuracyM = 99f, accuracyKnown = false), false, 1_000L)
        u.update(0, fix(30f, 4_000L, accuracyM = 99f, accuracyKnown = false), false, 4_000L)
        assertTrue(u.moving)
    }

    @Test fun theEcuStillPausesAtOnceAndStopsTheCar() {
        val j = MoveJudge()
        j.update(6, null, false, 1_000L)
        assertTrue(j.moving)
        j.update(1, fix(1f, 2_000L), false, 2_000L)
        assertFalse(j.moving)
    }

    @Test fun thePauseBoxGoesWhenTheFilmPlaysAgainParked() {
        // the player's own ▶ with the car standing: the box must not stay over the picture
        assertTrue(VideoMoving.release(moving = false, playWhenReady = true))
        assertFalse(VideoMoving.release(moving = true, playWhenReady = true))
        assertFalse(VideoMoving.release(moving = false, playWhenReady = false))
        // and on the move a ▶ is still paused again
        assertTrue(VideoMoving.hold(on = true, moving = true, playWhenReady = true))
    }
}

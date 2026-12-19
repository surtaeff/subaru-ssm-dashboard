package kg.forester.sg

import kg.forester.sg.ui.VideoMoving
import kg.forester.sg.video.VideoDriving
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The independent review of wip/uxfix, #15: what it found, fixed. */
class UxReviewVideoTest {
    @Test fun theDemosMadeUpSpeedMovesNoFilm() {
        // the demo drives at 60: a car standing in the yard, no GPS, must not count as moving
        assertNull(VideoDriving.ecuSpeed(60, demo = true))
        assertFalse(VideoDriving.moving(false, VideoDriving.speed(VideoDriving.ecuSpeed(60, demo = true), null, 1_000L)))
        // the car's own speed still counts
        assertEquals(60, VideoDriving.ecuSpeed(60, demo = false))
        assertTrue(VideoDriving.moving(false, VideoDriving.speed(VideoDriving.ecuSpeed(60, demo = false), null, 1_000L)))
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

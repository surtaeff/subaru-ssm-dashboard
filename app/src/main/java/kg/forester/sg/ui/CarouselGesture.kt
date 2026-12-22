package kg.forester.sg.ui

import kotlin.math.abs

/**
 * «Карусель»'s decision on one finger's gesture, fed from the Final pass of the screen's box (MainActivity.carouselSwipe).
 *
 * TRACKING: the finger is watched, nothing is taken. A move a child consumed first (a slider, a row scrolled sideways, the
 * 3D model turned, a card dragged) or a second finger gives the gesture up for good. Once the finger has gone [claimPx]
 * sideways, at least twice as far as up or down, the gesture is CLAIMED: from that move on every change is consumed, so
 * the tap a card or a gauge was waiting for is cancelled and nothing opens at the end of the swipe. On release a claimed
 * gesture that went [goPx] sideways switches the screen. A finger lifted inside a clickable card (its tap detector
 * consumes the up) no longer cancels anything: only consumed moves before the claim do.
 */
class CarouselGesture(private val claimPx: Float, private val goPx: Float) {
    enum class Phase { TRACKING, CLAIMED, OFF }

    var phase = Phase.TRACKING
        private set
    var dx = 0f
        private set
    var dy = 0f
        private set

    private fun sideways() = abs(dx) > 2 * abs(dy)

    /**
     * The first finger moved by ([mx], [my]); [consumed]: a child consumed this move; [fingers]: pointers down now.
     * True when this change is to be consumed (the gesture is the carousel's).
     */
    fun move(mx: Float, my: Float, consumed: Boolean, fingers: Int): Boolean {
        if (phase == Phase.OFF) return false
        // two fingers: a pinch or a two-finger gesture of the unit, not a swipe (a claimed one stops switching too)
        if (fingers > 1) { phase = Phase.OFF; return false }
        if (phase == Phase.TRACKING && consumed) { phase = Phase.OFF; return false }
        dx += mx
        dy += my
        if (phase == Phase.TRACKING) {
            when {
                abs(dx) > claimPx && sideways() -> phase = Phase.CLAIMED
                // up or down first: a scroll or a drag of something else, not the carousel's
                abs(dy) > claimPx && !sideways() -> { phase = Phase.OFF; return false }
            }
        }
        return phase == Phase.CLAIMED
    }

    /**
     * The finger lifted, ([mx], [my]) past its last move: +1 the next screen (swiped left), -1 the previous (swiped
     * right), 0 none. A gesture not claimed by now stays the child's: it has had this up already.
     */
    fun up(mx: Float = 0f, my: Float = 0f): Int {
        val claimed = phase == Phase.CLAIMED
        dx += mx
        dy += my
        phase = Phase.OFF
        return if (claimed && abs(dx) > goPx && sideways()) (if (dx < 0) 1 else -1) else 0
    }

    /** True while every change is to be consumed (the up of a claimed gesture too). */
    val claimed get() = phase == Phase.CLAIMED
}

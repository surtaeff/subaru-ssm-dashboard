package kg.forester.sg.ssm

import kotlin.math.abs

/**
 * A cam angle whose byte is junk. With the engine stopped the phaser is on its stop, near 0°; a byte well off it then
 * and still the same with the engine running is no angle (F87H4RUJ: 68–70° in six samples of six, the first of them
 * with the engine off). It shows as nothing until it moves.
 */
class StuckAngle {
    private var still: Float? = null

    fun feed(v: Float?, rpm: Int?): Float? {
        if (v == null || rpm == null) return v
        if (rpm == 0) {
            still = v.takeIf { abs(it) > OFF_STOP }
            return if (still != null) null else v
        }
        val s = still ?: return v
        if (abs(v - s) <= SAME) return null
        still = null
        return v
    }

    fun reset() { still = null }

    companion object {
        /** Further from 0° than any phaser rests, and how close a second reading is the same one. */
        const val OFF_STOP = 10f
        const val SAME = 2f
    }
}

package kg.forester.sg.data

/** How the shift light looks: the driver's choice. */
enum class ShiftStyle(val id: String, val title: String) {
    /** The screen's edges flash at the shift point: all there was up to beta36. */
    EDGES("edges", "Мигают края"),
    /** Lights along the top run from both sides to the middle on the way there, as on a racing wheel. */
    LIGHTS("lights", "Огоньки к центру");

    companion object { fun of(id: String?): ShiftStyle = entries.firstOrNull { it.id == id } ?: EDGES }
}

/** The shift light now: [lit] pairs of lights from the sides in, [over] the shift point. */
data class ShiftNow(val lit: Int = 0, val over: Boolean = false)

object RevLights {
    const val PAIRS = 8
    /** How far under the shift point the first pair comes on. */
    private const val SPAN = 2000
    /** A light goes out only this far under where it came on: a needle held steady trembles by some twenty. */
    private const val HOLD = 50

    /** Where the first pair comes on for a shift point of [at]; set low, for economy, idle stays dark. */
    fun from(at: Int): Int = maxOf(at - SPAN, at * 13 / 20)

    /** Where [pair] comes on: the last one a step before the shift point, where all of them flash. */
    private fun rise(pair: Int, at: Int): Int = from(at).let { it + (at - it) * pair / PAIRS }

    /** What is shown at [rpm] after [was]. */
    fun next(was: ShiftNow, on: Boolean, style: ShiftStyle, rpm: Int, at: Int): ShiftNow {
        if (!on) return ShiftNow()
        val over = rpm >= if (was.over) at - HOLD else at
        if (style == ShiftStyle.EDGES) return ShiftNow(0, over)
        if (over) return ShiftNow(PAIRS, true)
        return ShiftNow((0 until PAIRS).count { rpm >= rise(it, at) - if (it < was.lit) HOLD else 0 })
    }

    /**
     * A line for the log when the lamp comes on or goes out, null in between: on one unit (2026-12-30) the lights stayed on
     * after the revs had fallen, and nothing in its log said whether the app had put them out.
     */
    fun note(was: ShiftNow, now: ShiftNow, style: ShiftStyle, rpm: Int, at: Int): String? {
        val lit = now.lit > 0 || now.over
        if (lit == (was.lit > 0 || was.over)) return null
        return "shift light: ${if (lit) "on" else "out"} at $rpm rpm (${style.id}, point $at)"
    }

    /** The colour of [pair], counted from the side: 0 green, 1 yellow, 2 red. */
    fun zone(pair: Int): Int = when { pair < 3 -> 0; pair < 6 -> 1; else -> 2 }
}

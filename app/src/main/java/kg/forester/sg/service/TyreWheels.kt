package kg.forester.sg.service

/**
 * One frame of a tyre sensor as it is on the air: [index] is the wheel it says it is made for (0 front left … 3 rear
 * right), [alarm] its own «no pressure» flag. [tempC] null when what it sent is no temperature.
 */
data class TyreFrame(val id: String, val index: Int, val bar: Float, val tempC: Float?, val battery: Int, val alarm: Boolean) {
    companion object {
        /** The manufacturer data after company 0x0100: 80…83 + 5-byte id | Pa int32 LE | 0.01 °C int32 LE | battery % | alarm. */
        fun of(d: ByteArray): TyreFrame? {
            if (d.size < 16 || (d[0].toInt() and 0xF0) != 0x80) return null
            fun le32(at: Int) = (d[at].toInt() and 0xFF) or ((d[at + 1].toInt() and 0xFF) shl 8) or ((d[at + 2].toInt() and 0xFF) shl 16) or (d[at + 3].toInt() shl 24)
            val bar = le32(6) / 100_000f
            if (bar !in -1f..15f) return null
            // a sensor that sends the temperature in two bytes: below zero the other two are not filled with the sign, and
            // −5 °C read as 650 °C
            val wide = le32(10) / 100f
            val short = ((d[10].toInt() and 0xFF) or (d[11].toInt() shl 8)).toShort() / 100f
            val temp = wide.takeIf { it in TEMP } ?: short.takeIf { it in TEMP }
            return TyreFrame((0 until 6).joinToString("") { "%02X".format(d[it].toInt() and 0xFF) }, d[0].toInt() and 0x0F,
                bar.coerceAtLeast(0f), temp, d[14].toInt() and 0xFF, d[15].toInt() == 1)
        }

        private val TEMP = -60f..150f
    }
}

/**
 * Which sensor sits on which of our wheels. The sensors send to everybody, and every kit of this kind numbers its
 * wheels the same way: a neighbour's «1» in the yard or the next lane was our front left wheel, with its pressure and its
 * alarm. So a wheel has its own sensor: the one the driver placed ([hand], sensor to wheel), else one that has ridden
 * with the car for [LEARN_MS] ([own], wheel to sensor). Once it has, another one's frames are not its business.
 *
 * Until then the first one heard is shown (as it always was), [Place.sure] false: it raises no alarm while the car stands.
 * A sensor that was changed: its old one is silent for [GONE_MS] of driving, a new one rides along, and takes the wheel.
 */
class TyreWheels(hand: Map<String, String>, own: Map<String, String>) {
    class Place(val wheel: String, val sure: Boolean)

    private val hand = HashMap(hand)
    private val own = HashMap(own)
    private val shown = HashMap<String, String>()

    /** When a sensor was heard: by the clock, and by the time driven ([drivenMs]) for its first and last frame on the road. */
    private class Heard(var lastMs: Long, var road0: Long = -1L, var road1: Long = -1L, var frames: Int = 0, var at: Long = 0L)
    private val heard = HashMap<String, Heard>()
    private var drivenMs = 0L
    private var tickMs = 0L

    val handPlaced: Map<String, String>
        @Synchronized get() = HashMap(hand)
    val learned: Map<String, String>
        @Synchronized get() = HashMap(own)

    /**
     * The wheel of the sensor [id] heard at [now], null for somebody else's. [moving]: the car moves; null when nothing
     * tells its speed (then nothing is learned, and the first one heard keeps its wheel).
     */
    @Synchronized fun place(id: String, index: Int, now: Long, moving: Boolean?): Place? {
        val gap = (now - tickMs).coerceIn(0L, TICK_MAX_MS)
        if (moving == true && tickMs != 0L) drivenMs += gap
        tickMs = now
        if (heard.size > 300) heard.entries.removeAll { now - it.value.lastMs > 30 * 60_000L && it.key !in own.values && it.key !in hand }
        val h = heard.getOrPut(id) { Heard(now) }
        h.lastMs = now
        if (moving == true) {
            // out of hearing for long on the road: another meeting, not the same ride
            if (h.road0 < 0 || drivenMs - h.road1 > LOST_MS) { h.road0 = drivenMs; h.frames = 0 }
            h.road1 = drivenMs
            h.frames++
        }
        h.at = drivenMs
        hand[id]?.let { w ->
            // the driver's own word comes back: whoever took the wheel meanwhile leaves it
            own.remove(w)
            return Place(w, true)
        }
        own.entries.firstOrNull { it.value == id }?.let { return Place(it.key, true) }
        val wheel = WHEELS.getOrElse(index) { "FL" }
        if (h.frames >= LEARN_FRAMES && h.road1 - h.road0 >= LEARN_MS) {
            val to = if (sensorsOf(wheel).isEmpty() || gone(wheel)) wheel
                // its number's wheel has a sensor that speaks: it replaces the only one that doesn't (moved wheels)
                else WHEELS.singleOrNull { sensorsOf(it).isNotEmpty() && gone(it) }
            if (to != null) {
                hand.values.removeAll { it == to }
                own[to] = id
                shown.remove(to)
                return Place(to, true)
            }
            return null
        }
        if (sensorsOf(wheel).isNotEmpty()) return null
        val first = shown[wheel]
        if (first != null && first != id && now - (heard[first]?.lastMs ?: 0L) in 0..KEEP_MS) return null
        shown[wheel] = id
        return Place(wheel, false)
    }

    private fun sensorsOf(w: String): List<String> = listOfNotNull(own[w]) + hand.filterValues { it == w }.keys

    /** None of the wheel's sensors heard for [GONE_MS] of driving in this run. */
    private fun gone(w: String): Boolean = sensorsOf(w).all { drivenMs - (heard[it]?.at ?: 0L) >= GONE_MS }

    /** The driver put sensor [id] on wheel [to]. */
    @Synchronized fun putByHand(id: String, to: String) {
        own.values.removeAll { it == id }
        own.remove(to)
        hand[id] = to
        shown.values.removeAll { it == id }
    }

    companion object {
        val WHEELS = listOf("FL", "FR", "RL", "RR")

        /** So much driving with a sensor in hearing makes it ours: a car beside us in the traffic is gone sooner. */
        const val LEARN_MS = 3 * 60_000L
        const val LEARN_FRAMES = 3
        /** So much driving without a word from the wheel's sensor before another may take the wheel. */
        const val GONE_MS = 10 * 60_000L
        /** A sensor not heard for so much driving starts its ride with us over. */
        private const val LOST_MS = 5 * 60_000L
        /** The first sensor heard keeps an unknown wheel for so long after its last frame. */
        private const val KEEP_MS = 10 * 60_000L
        /** The longest pause between two frames that still counts as driven. */
        private const val TICK_MAX_MS = 60_000L

        /**
         * Low pressure to tell of: under [min], or gone altogether, which had been left out (a tyre at 0 bar raised
         * nothing). At 0 bar only for a sensor that had pressure in it ([had]) or says itself it has lost it, and not on
         * a standing car: its cap is off while the tyre is pumped. [sure]: the wheel's own sensor (see [Place]).
         */
        fun low(f: TyreFrame, min: Float, had: Boolean, sure: Boolean, moving: Boolean?): Boolean = when {
            !sure && moving == false -> false
            f.bar >= 0.3f -> f.bar <= min
            else -> moving != false && (had || (sure && f.alarm))
        }
    }
}

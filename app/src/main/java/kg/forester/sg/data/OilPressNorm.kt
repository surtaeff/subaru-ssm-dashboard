package kg.forester.sg.data

/**
 * What oil pressure is usual for this car at each engine speed with the oil warm, learned from the car itself: for
 * another make, whose factory limits we don't have (a Subaru is judged by the EJ manual's). By steps of [STEP] rpm, each
 * known after [READY_S] seconds in it; then a pressure under [LOW] of the usual one for [LOW_MS] is told ([sample]).
 *
 * What is well under the usual is not learned, or a pump giving up slowly would become the norm. Nor is a pressure no
 * engine runs with ([tooLow]): that one is told without any norm.
 */
class OilPressNorm(car: String = "", avg: FloatArray = FloatArray(BINS), seconds: FloatArray = FloatArray(BINS)) {
    /** The car and its sensor: another of either starts over. */
    var car = car
        private set
    private val avg = avg.copyOf(BINS)
    private val seconds = seconds.copyOf(BINS)

    /** Changes when what [format] gives is worth storing: about once a minute of learning. */
    var revision = 0
        private set

    private var bin = -1
    private var binSince = NONE
    private var lastMs = NONE
    private var lowSince = NONE
    private var unsaved = 0f

    fun forCar(id: String) {
        if (id == car) return
        if (car.isNotEmpty()) { avg.fill(0f); seconds.fill(0f); bin = -1; lowSince = NONE }
        car = id
        revision++
    }

    /** The usual pressure at [rpm], bar; null: not known yet. */
    fun usual(rpm: Int): Float? = binOf(rpm)?.let { usualIn(it) }

    /** One reading with the engine running; the usual pressure when this one has been far under it long enough, else null. */
    fun sample(nowMs: Long, rpm: Int, bar: Float, warm: Boolean): Float? {
        val dt = if (lastMs == NONE) 0L else nowMs - lastMs
        lastMs = nowMs
        if (dt !in 0L..GAP_MS) { bin = -1; lowSince = NONE }
        val b = binOf(rpm)
        if (!warm || b == null || bar.isNaN() || bar.isInfinite()) { bin = -1; lowSince = NONE; return null }
        if (b != bin) { bin = b; binSince = nowMs }
        // the pressure follows the pump with a delay
        if (nowMs - binSince < SETTLE_MS) return null
        val usual = usualIn(b)
        if (usual != null && bar < usual * LOW) {
            if (lowSince == NONE) lowSince = nowMs
            return if (nowMs - lowSince >= LOW_MS) usual else null
        }
        lowSince = NONE
        if (bar >= NONE_BAR && !tooLow(rpm, bar) && (usual == null || bar >= usual * LEARN)) learn(b, bar, dt.coerceAtLeast(0L) / 1000f)
        return null
    }

    private fun learn(b: Int, bar: Float, s: Float) {
        if (s <= 0f) return
        avg[b] += (bar - avg[b]) * s / (seconds[b] + s)
        seconds[b] = (seconds[b] + s).coerceAtMost(MEMORY_S)
        unsaved += s
        if (unsaved >= 60f) { unsaved = 0f; revision++ }
    }

    private fun usualIn(b: Int): Float? = avg[b].takeIf { seconds[b] >= READY_S }
    private fun binOf(rpm: Int): Int? = (rpm - FIRST).floorDiv(STEP).takeIf { it in 0 until BINS }

    fun format(): String = car + "\n" + (0 until BINS).joinToString(",") { "${seconds[it].toInt()}:${avg[it]}" }

    companion object {
        private const val FIRST = 500
        const val STEP = 500
        const val BINS = 12
        const val READY_S = 120f
        /** The older readings weigh as this many seconds: the usual follows a new oil within some drives. */
        private const val MEMORY_S = 600f
        /** Hot oil after hard driving and a thinner one together take off about a third. */
        const val LOW = 0.55f
        private const val LEARN = 0.8f
        const val LOW_MS = 5000L
        private const val SETTLE_MS = 700L
        private const val GAP_MS = 3000L
        private const val NONE_BAR = 0.4f
        private const val NONE = Long.MIN_VALUE

        /** From these revs on warm oil every make asks for more than a bar (the least of a two-stage pump is about 1.2). */
        private const val FLOOR_RPM = 2500
        private const val FLOOR_BAR = 1f

        /** Under what any engine needs at [rpm] with warm oil, whatever its make. */
        fun tooLow(rpm: Int, bar: Float): Boolean = rpm >= FLOOR_RPM && bar < FLOOR_BAR

        fun parse(s: String): OilPressNorm {
            val at = s.lastIndexOf('\n')
            val f = if (at >= 0) s.substring(at + 1).split(',') else emptyList()
            if (f.size != BINS) return OilPressNorm()
            val v = f.map { p -> (p.substringBefore(':').toFloatOrNull() ?: 0f) to (p.substringAfter(':', "").toFloatOrNull()?.takeIf { it in 0f..30f } ?: 0f) }
            return OilPressNorm(s.substring(0, at), FloatArray(BINS) { v[it].second }, FloatArray(BINS) { if (v[it].second > 0f) v[it].first.coerceIn(0f, MEMORY_S) else 0f })
        }
    }
}

package kg.forester.sg.data

/**
 * The trip's average of each card value, beside the lowest and highest the guard keeps (Repo.tripRange): a sum and a
 * count per key, nothing allocated for a sample once a key has been seen. Fed by the guard on the poll's thread and
 * cleared by a new trip, which a reset of the trip (EcuService.ACTION_RESET_TRIP) starts on another thread: every call
 * holds the lock.
 */
class TripStats {
    private val acc = LinkedHashMap<String, DoubleArray>()

    /** One sample; a missing or NaN value isn't one. */
    @Synchronized
    fun add(key: String, v: Float?) {
        if (v == null || v.isNaN() || v.isInfinite()) return
        val a = acc.getOrPut(key) { DoubleArray(2) }
        a[0] += v
        a[1] += 1.0
    }

    @Synchronized
    fun avg(key: String): Float? = acc[key]?.takeIf { it[1] > 0.0 }?.let { (it[0] / it[1]).toFloat() }

    /** Every average there is, for the screens. */
    @Synchronized
    fun averages(): Map<String, Float> {
        val out = HashMap<String, Float>(acc.size * 2)
        for ((k, a) in acc) if (a[1] > 0.0) out[k] = (a[0] / a[1]).toFloat()
        return out
    }

    @Synchronized
    fun reset() = acc.clear()
}

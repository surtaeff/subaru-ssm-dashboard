package kg.forester.sg.service

/**
 * When the GPS watchdog subscribes again (EcuService.gpsWatchdog, asked every half minute). After the head unit's sleep
 * the GPS module comes back but the old subscription often stays dead, hence the re-subscription after a minute without
 * a fix; then twice as long each time nothing came of it, up to [maxMs]. Never while Android has no location provider
 * on (F87H4RUJ: «gps silent» 743 times in one log with «enabled []»), and at once when one comes on.
 */
internal class GpsRetry(private val firstMs: Long = 60_000L, private val maxMs: Long = 30 * 60_000L) {
    enum class Act { NONE, SUBSCRIBE, PROVIDERS_OFF }

    private var gapMs = firstMs
    private var providersOn = true

    /** The wait before the next re-subscription if this one brings no fix either. */
    val nextGapMs: Long get() = gapMs

    /**
     * [sinceFixMs]: since the last fix (or ever), [sinceStartMs]: since the last subscription, [enabled]: a location
     * provider is on. [Act.PROVIDERS_OFF] once when they all went off, [Act.SUBSCRIBE] when it is time.
     */
    fun next(sinceFixMs: Long, sinceStartMs: Long, enabled: Boolean): Act {
        if (!enabled) {
            if (!providersOn) return Act.NONE
            providersOn = false
            return Act.PROVIDERS_OFF
        }
        if (!providersOn) {
            providersOn = true
            gapMs = firstMs
            return Act.SUBSCRIBE
        }
        // fixes come: the next silence starts from a minute again
        if (sinceFixMs < firstMs) { gapMs = firstMs; return Act.NONE }
        if (sinceStartMs < gapMs) return Act.NONE
        gapMs = minOf(gapMs * 2, maxMs)
        return Act.SUBSCRIBE
    }
}

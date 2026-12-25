package kg.forester.sg.ssm

/**
 * When a silent engine unit's last values have to leave the screen. It answered nothing for 20 s and more with the key
 * off or the plug out, and the last speed and temperature stood there as if just read: only the fifth silent poll in a
 * row ended the session, and each waited out every parameter's timeout.
 *
 * By two things together, so that a slow car doesn't blink: requests unanswered (a poll that brings nothing is
 * [Obd2.SILENT] of them), and the time since the last good poll against this car's usual one (about 2 s for a round on an
 * ISO 9141 car: 3 s there, 2 s on CAN).
 */
class ObdSilence {
    private var goodMs = 0L
    private var usualMs = 0.0
    private var missed = 0
    /** The values have been taken off and no poll has brought new ones since. */
    var gone = false
        private set

    /** A poll that brought values ended at [now]; true when they come back after a silence that had taken them off. */
    fun good(now: Long): Boolean {
        val d = now - goodMs
        if (goodMs != 0L && missed == 0 && d in 1..MAX_ROUND_MS) usualMs = if (usualMs == 0.0) d.toDouble() else usualMs * 0.8 + d * 0.2
        goodMs = now
        missed = 0
        return gone.also { gone = false }
    }

    /** A poll that brought nothing ended at [now]; true once, when the last values have to go. */
    fun silent(now: Long): Boolean {
        missed++
        if (gone || goodMs == 0L || now - goodMs < maxOf(MIN_MS, (usualMs * 1.5).toLong())) return false
        gone = true
        return true
    }

    companion object {
        const val MIN_MS = 2_000L
        /** Longer than any round: a pause for something else (the codes read, a sensor search), not this car's usual. */
        private const val MAX_ROUND_MS = 10_000L
    }
}

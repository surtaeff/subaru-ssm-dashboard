package kg.forester.sg.service

/**
 * Whether the engine runs, for the usual log's file. An rpm that didn't come is no stopped engine: on a slow link (SSM1)
 * it goes missing for a second or two while the revs change, and each time the log was closed and a new one begun.
 * The file ends at a real 0, or when the rpm has been unknown for [HOLD_MS].
 */
class LogRun {
    private var on = false
    private var knownMs = 0L

    /** [now] by the clock that never jumps. */
    fun running(rpm: Int?, now: Long): Boolean {
        if (rpm != null) { on = rpm > 0; knownMs = now }
        else if (now - knownMs > HOLD_MS) on = false
        return on
    }

    companion object { const val HOLD_MS = 60_000L }
}

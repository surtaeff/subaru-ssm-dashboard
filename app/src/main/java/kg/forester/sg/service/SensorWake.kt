package kg.forester.sg.service

/**
 * Whether the A/F sensor has yet to give a number since the engine was started. Until it is hot the ECU sends the lean end
 * of the byte (λ 1.70, AFR 25), and it does so on a warm engine too: the sensor cools in a stop of minutes, the coolant does
 * not (Z259PJUQ at 88 °C for 166 s, MSK992LU at 79 °C for 81 s, Q5255HMQ driving off at 88 °C for 70 s).
 * Once a real number has come, the same 1.70 is air in the exhaust after a fuel cut, and is told as read.
 */
class SensorWake {
    private var running = false
    private var awake = false
    private var startMs = 0L
    private var seenMs = Long.MIN_VALUE / 2

    /** [rpm] null: not in this sample. [nowMs]: a clock that only goes on ([kg.forester.sg.data.Mono]). */
    @Synchronized fun asleep(lambda: Float?, rpm: Int?, nowMs: Long): Boolean {
        // away for long: the engine may have been stopped and started meanwhile
        if (nowMs - seenMs > AWAY_MS) running = false
        seenMs = nowMs
        if (rpm != null) {
            val turns = rpm >= RUNS_RPM
            if (turns && !running) { awake = false; startMs = nowMs }
            running = turns
        }
        if (!running || lambda == null) return false
        if (lambda < LEAN_END) awake = true
        return !awake && nowMs - startMs < WARMING_MS
    }

    @Synchronized fun reset() { running = false; awake = false; seenMs = Long.MIN_VALUE / 2 }

    companion object {
        /** The top of the byte's real scale: 0xD9 / 128 = 1.695. */
        const val LEAN_END = 1.69f
        const val RUNS_RPM = 400
        const val AWAY_MS = 60_000L
        /** The longest wait seen is 166 s; a sensor silent for longer than this is not warming up. */
        const val WARMING_MS = 300_000L
    }
}

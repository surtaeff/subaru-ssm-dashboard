package kg.forester.sg.addons

/**
 * What the SensorBox link says last when its session ends because «SensorBox» was switched off in «Дополнениях».
 *
 * Silence alone is not enough: after 3 s the box puts each output in its own «lost» state, and the fan templates have
 * «включить» there (a frozen head unit must not cook the engine), «оставить как было» keeps an output on. Switched off
 * on purpose, nothing of the box may stay on: `X` switches every output off now, `H 0` disarms the heartbeat so the
 * box does not go to its failsafe after it. Switched on again, the relay engine sets the outputs up anew and arms the
 * heartbeat with `H 3000` (a new session). Any other end (the cable out, the service stopped, the app frozen) keeps
 * the failsafe: that is what it is for.
 */
object BoxRelease {
    /** [known]: the session talked to the box; [addonOn]: «SensorBox» is on now. */
    fun lines(known: Boolean, addonOn: Boolean): List<String> = if (known && !addonOn) listOf("X", "H 0") else emptyList()
}

package kg.forester.sg.addons

/** How often the GPS is asked: as often as the receiver gives for the runs and the map, once a second otherwise. */
object GpsRate {
    const val FAST_MS = 100L
    const val CALM_MS = 1000L

    fun ms(on: Set<String>): Long = if (AddonCatalog.PERF in on || AddonCatalog.MAPS in on) FAST_MS else CALM_MS
}

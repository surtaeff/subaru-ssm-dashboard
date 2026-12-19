package kg.forester.sg.data

/**
 * The clock for intervals (how long since, when next): it never jumps. NTKFT86J's head unit boots with its clock at
 * 01-01 and sets it to the date a minute later; every interval measured by the wall clock across that took a year.
 * The wall clock stays for what is shown and for file names. [clock] is swapped in the tests.
 *
 * SystemClock.elapsedRealtime on the device: it goes on through deep sleep, as the clocks of UnitPower, MuteMemory and
 * the wake watch do, and [ms] meets them (EcuService gives KLineTransport.ecuSilentForMs to UnitPower.keyOff, which takes
 * it from its own now). System.nanoTime stops in deep sleep: a silence with a suspend in it came out shorter by it, and
 * the screen going off with the key was no longer next to it.
 */
object Mono {
    /** [elapsed] where it runs (the device); [nano] where SystemClock is a stub (the JVM tests: 0, or it throws). */
    internal fun pick(elapsed: () -> Long, nano: () -> Long): () -> Long =
        if (runCatching { elapsed() > 0L }.getOrDefault(false)) elapsed else nano

    @Volatile var clock: () -> Long = pick({ android.os.SystemClock.elapsedRealtime() }, { System.nanoTime() / 1_000_000L })

    fun ms(): Long = clock()
}

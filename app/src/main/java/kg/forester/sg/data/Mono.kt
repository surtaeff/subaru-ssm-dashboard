package kg.forester.sg.data

/**
 * The clock for intervals (how long since, when next): it never jumps. NTKFT86J's head unit boots with its clock at
 * 01-01 and sets it to the date a minute later; every interval measured by the wall clock across that took a year.
 * The wall clock stays for what is shown and for file names. [clock] is swapped in the tests.
 */
object Mono {
    @Volatile var clock: () -> Long = { System.nanoTime() / 1_000_000L }

    fun ms(): Long = clock()
}

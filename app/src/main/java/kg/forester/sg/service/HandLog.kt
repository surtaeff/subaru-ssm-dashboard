package kg.forester.sg.service

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * «Начать запись» on the «Лог» page: a CSV of the driver's own from one press to the next, beside the usual log (which
 * goes on by its switch). With the engine stopped too: a start, or the sensors with the key on. Works on any link; the
 * defogger button ([DefogLog]) only where the ECU tells of it, which an SSM1 unit doesn't.
 */
object HandLog {
    /** After the start's date in the file's name: «2026-05-01_18-30-00_rec.csv». */
    const val FILE_SUFFIX = "_rec"
    /** No sample for so long: the key was turned off on a recording left on. The next drive isn't recorded with it. */
    const val FORGOTTEN_MS = 10 * 60_000L

    val on = MutableStateFlow(false)
    /** The file being written; null while no sample has come yet. */
    val file = MutableStateFlow<String?>(null)
    private var lastMs = 0L

    /** The button, at [now] by the clock that never jumps. */
    @Synchronized
    fun press(now: Long) { lastMs = now; on.value = !on.value }

    /** Whether the sample at [now] goes to the file. */
    @Synchronized
    fun wanted(now: Long): Boolean {
        if (on.value && now - lastMs > FORGOTTEN_MS) on.value = false
        lastMs = now
        return on.value
    }
}

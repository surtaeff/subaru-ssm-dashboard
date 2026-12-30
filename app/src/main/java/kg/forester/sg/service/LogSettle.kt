package kg.forester.sg.service

/**
 * When a running log may begin a new file for other columns. Parameters are ticked on «Датчики» one after another, and
 * each tick cut the file: a drive of 2026-12-30 left pieces of one row and of three kilobytes before the real one. The
 * open file goes on with its own columns until the choice has stood still for [SETTLE_MS].
 */
class LogSettle {
    private var columns: Any? = null
    private var sinceMs = 0L

    /** [wanted] the columns chosen now, [now] by the clock that never jumps; asked on every row. */
    fun settled(wanted: Any, now: Long): Boolean {
        if (wanted != columns) { columns = wanted; sinceMs = now }
        return now - sinceMs >= SETTLE_MS
    }

    companion object { const val SETTLE_MS = 15_000L }
}

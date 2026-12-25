package kg.forester.sg.ssm

/**
 * What is remembered of an ELM327 and the car on it, so that a link made again reads the car in a few seconds: the
 * adapter's [habits], and how sure it is that this car is no SSM one ([alone]: connections in which SSM was silent and
 * OBD-II answered right after). A Bluetooth link that broke went through the SSM tries and the whole protocol search
 * again, half a minute without a value.
 *
 * Kept as text in the settings, a line per adapter: `key<TAB>protocol<TAB>flags<TAB>saved protocol's failures<TAB>alone<TAB>car`.
 */
data class ObdLinkMemo(val habits: ElmHabits = ElmHabits(), val alone: Int = 0, val car: String = "") {
    /**
     * Straight to OBD-II, before SSM is asked: a car known as another make ([other]), or one that has twice been silent
     * to SSM and answered OBD-II (an old Toyota gives no VIN to know it by), never one that may be a Subaru ([subaru]).
     * Not without a protocol that worked: the first connection goes its old way.
     */
    fun obdFirst(other: Boolean, subaru: Boolean): Boolean =
        habits.protocol.isNotEmpty() && habits.savedFails < ElmObd.SAVED_FAILS && (other || (!subaru && alone >= SURE))

    companion object {
        const val SURE = 2
        const val KEEP = 10

        fun get(text: String, key: String): ObdLinkMemo {
            val f = lines(text).lastOrNull { it[0] == key } ?: return ObdLinkMemo()
            return ObdLinkMemo(ElmHabits(f[1], 'c' in f[2], 'a' in f[2], f[3].toIntOrNull() ?: 0), f[4].toIntOrNull() ?: 0, f[5])
        }

        /** [text] with [key]'s line set to [m]; an empty memo takes the line out. */
        fun put(text: String, key: String, m: ObdLinkMemo): String {
            val rest = lines(text).filter { it[0] != key }.takeLast(KEEP - 1)
            val h = m.habits
            val line = listOf(key, h.protocol, (if (h.noCount) "c" else "") + (if (h.noAddress) "a" else ""), h.savedFails.toString(), m.alone.toString(), m.car)
            return (if (m == ObdLinkMemo()) rest else rest + listOf(line)).joinToString("\n") { it.joinToString("\t") }
        }

        private fun lines(text: String): List<List<String>> = text.lines().map { it.split('\t') }.filter { it.size == 6 && it[0].isNotEmpty() }
    }
}

/** The memo of the adapter in use ([key]) for the time of a connection; every change is [write]n at once. */
class ObdLinkNote(private val key: String, private val read: () -> String, private val write: (String) -> Unit) {
    var memo = ObdLinkMemo.get(read(), key)
        private set

    private fun set(m: ObdLinkMemo) {
        if (m == memo) return
        memo = m
        write(ObdLinkMemo.put(read(), key, m))
    }

    fun habits(h: ElmHabits) = set(memo.copy(habits = h))

    /** SSM was asked and silent, OBD-II answered. */
    fun ssmSilent() = set(memo.copy(alone = (memo.alone + 1).coerceAtMost(9)))

    /** An ECU answered SSM through this adapter: all of it is another car's, or was a mistake. */
    fun ssmAnswered() = set(ObdLinkMemo())

    /**
     * The car as it names itself ([ObdScaleMemo.key]); true when the memo was another car's. A VIN that did not come this
     * time, or came for the first time, is no other car: names of the same kind only are compared, the VIN is the one kept.
     */
    fun car(id: String?): Boolean {
        if (id == null || id == memo.car) return false
        val was = memo.car
        if (was.isNotEmpty() && was.substringBefore(':') != id.substringBefore(':')) {
            if (id.startsWith("vin:")) set(memo.copy(car = id))
            return false
        }
        set(if (was.isEmpty()) memo.copy(car = id) else memo.copy(car = id, alone = 0))
        return was.isNotEmpty()
    }
}

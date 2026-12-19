package kg.forester.sg.data

/**
 * Undo and redo for an editor: the states one after another, at most [max] kept (the oldest go first). A slider being
 * dragged [replace]s the top state and counts as one step once the finger lets go ([push] then starts the next).
 */
class EditHistory<T>(start: T, private val max: Int = 50) {
    private val past = ArrayDeque<T>()
    private val future = ArrayDeque<T>()

    var current: T = start
        private set

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** A new state as its own step; the redo list is gone, as anywhere. An equal state is no step. */
    fun push(v: T) {
        if (v == current) return
        past.addLast(current)
        while (past.size > max) past.removeFirst()
        future.clear()
        current = v
    }

    /** The state changes again within the same step (a slider still moving). */
    fun replace(v: T) { current = v }

    fun undo(): T {
        if (past.isEmpty()) return current
        future.addLast(current)
        current = past.removeLast()
        return current
    }

    fun redo(): T {
        if (future.isEmpty()) return current
        past.addLast(current)
        current = future.removeLast()
        return current
    }
}

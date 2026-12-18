package kg.forester.sg.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The [BoardLook] of each widget screen, kept in the settings ([BoardLook.key]) and as one state for the screens: a change
 * redraws the cards and the background at once, nothing restarts. Read from the settings at the first use.
 */
object BoardLooks {
    private val state = MutableStateFlow<Map<String, BoardLook>>(emptyMap())
    @Volatile private var loaded = false

    private fun load() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            state.value = LOOK_BOARDS.associateWith { BoardLook.parse(Repo.settings.text(BoardLook.key(it))) }
            loaded = true
        }
    }

    /** Every screen's look, by board key. */
    fun flow(): StateFlow<Map<String, BoardLook>> { load(); return state }

    fun get(board: String): BoardLook { load(); return state.value[board] ?: BoardLook() }

    /**
     * Puts [look] on [board]. [persist] false only shows it (a slider being dragged): the settings are written when the
     * finger lets go, not on every step of it.
     */
    fun set(board: String, look: BoardLook, persist: Boolean = true) {
        if (board !in LOOK_BOARDS) return
        load()
        state.value = state.value + (board to look)
        if (persist) Repo.settings.setText(BoardLook.key(board), look.format())
    }

    /** The setting [prefKey] was written from elsewhere (a preset, its undo): the screens take it up. */
    fun reload(prefKey: String) {
        val board = LOOK_BOARDS.firstOrNull { BoardLook.key(it) == prefKey } ?: return
        load()
        state.value = state.value + (board to BoardLook.parse(Repo.settings.text(prefKey)))
    }

    /** Pictures some look of a screen uses now, so a clean-up never takes one away. */
    fun filesInUse(): Set<String> { load(); return state.value.values.mapNotNull { it.file }.toSet() }
}

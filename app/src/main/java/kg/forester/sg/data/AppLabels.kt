package kg.forester.sg.data

import java.util.concurrent.ConcurrentHashMap

/**
 * Names that were read, kept for the process: another app's name comes from its own resources, and loading them took
 * seconds on weak units (once into an ANR, from the shortcut settings). A name that couldn't be read isn't kept: the app
 * may be installed by the next look. Thread-safe.
 */
class LabelCache {
    private val known = ConcurrentHashMap<String, String>()

    /** What is known of [key], at once. */
    fun cached(key: String): String? = known[key]

    /** [read] once per [key], off the main thread; [key] itself while it can't be read. */
    fun get(key: String, read: (String) -> String?): String = known[key] ?: read(key)?.also { known[key] = it } ?: key
}

/** The names of the other apps on the unit, by package. */
val AppLabels = LabelCache()

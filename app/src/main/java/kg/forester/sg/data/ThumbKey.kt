package kg.forester.sg.data

import java.security.MessageDigest

/**
 * All that changes how a preset's picture comes out (see ui/Thumbs): the same inputs, the same picture, so it is drawn
 * once and kept on disk under [ThumbKey.of]. [layout] is the adapted layout this car gets, so another car (or a 7"
 * screen) draws anew by itself; [car3d] only for a board that shows the 3D car.
 */
data class ThumbInputs(
    val board: String,
    val presetId: String,
    val layout: String,
    val lookFormat: String,
    val paletteId: String,
    val accentId: String,
    val mirror: Boolean,
    val small: Boolean,
    val wDp: Int,
    val hDp: Int,
    val versionCode: Int,
    /** "model|paint|plate" of the 3D car; empty for a board without it. */
    val car3d: String = "",
    val clusterSize: Int = 0,
    /** The look's own picture's last change, 0 for none. */
    val pictureMtime: Long = 0L,
    /** Anything else the picture goes by (Home's dial designs, a car without a turbine); in any order. */
    val extras: Map<String, String> = emptyMap(),
)

object ThumbKey {
    /** Bumped when the drawing of the cards or of the preview itself changes: every picture is drawn anew. */
    const val RENDERER_VERSION = 1

    /** The key's text, before hashing: kept apart for the tests. */
    fun text(i: ThumbInputs): String = listOf(
        "thumb", "v1", RENDERER_VERSION, i.versionCode, i.board, i.presetId, i.layout, i.lookFormat, i.paletteId, i.accentId,
        if (i.mirror) 1 else 0, if (i.small) 1 else 0, "${i.wDp}x${i.hDp}", i.car3d, i.clusterSize, i.pictureMtime,
        i.extras.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" },
    ).joinToString("|")

    /** 40 hex digits: a safe file name on any file system. */
    fun of(i: ThumbInputs): String {
        val d = MessageDigest.getInstance("SHA-1").digest(text(i).toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(40)
        for (b in d) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 15])
        }
        return sb.toString()
    }

    private const val HEX = "0123456789abcdef"
}

/**
 * The order the presets' pictures are drawn in, one at a time: the cards in sight first, then the rest of the list
 * shown, then the board's other presets. Pure: the window tells it what is where, it says what is next.
 */
class ThumbQueue<K> {
    private var order: List<K> = emptyList()
    private val done = HashSet<K>()
    private val failed = HashSet<K>()
    /** While the list scrolls (or a try-on is on) nothing new starts: a frame of the board costs what a frame of the scroll needs. */
    var paused = false

    /**
     * What waits, best first: [visible] (in sight), then [shown] (this list), then [others]; each once, the drawn ones left out.
     * A card in sight whose picture memory let go meanwhile ([have] false: the memory keeps only so many) comes again (from
     * the disk, at once); one that failed doesn't.
     */
    fun plan(visible: List<K>, shown: List<K>, others: List<K>, have: (K) -> Boolean = { true }) {
        for (k in visible) if (k in done && k !in failed && !have(k)) done -= k
        val seen = LinkedHashSet<K>()
        for (k in visible) if (k !in done) seen += k
        for (k in shown) if (k !in done) seen += k
        for (k in others) if (k !in done) seen += k
        order = seen.toList()
    }

    /** The next to draw, null when paused or nothing waits. */
    fun next(): K? = if (paused) null else order.firstOrNull()

    /** [k] is drawn, or has failed ([ok] false): then it isn't tried again while this window is open. */
    fun finished(k: K, ok: Boolean = true) {
        done += k
        if (!ok) failed += k
        order = order.filter { it != k }
    }

    fun isDone(k: K) = k in done

    val waiting: Int get() = order.size

    companion object {
        /** Frames between two pictures: a weak unit draws one every 8 frames, so the window stays smooth. */
        fun framesBetween(t: Tier): Int = when (t) {
            Tier.HIGH -> 2
            Tier.MID -> 4
            Tier.LOW -> 8
        }

        /** The pictures kept in memory, in bytes. */
        fun memoryBytes(t: Tier): Int = if (t == Tier.LOW) 6 * 1024 * 1024 else 16 * 1024 * 1024

        /** On disk at most: the least recently used go first. */
        const val DISK_FILES = 250
        const val DISK_BYTES = 24L * 1024 * 1024

        /**
         * The files to delete to keep within [maxFiles] and [maxBytes], given each one's (name, size, last use):
         * the least recently used first.
         */
        fun prune(files: List<Triple<String, Long, Long>>, maxFiles: Int = DISK_FILES, maxBytes: Long = DISK_BYTES): List<String> {
            val byUse = files.sortedByDescending { it.third }
            var bytes = 0L
            val out = ArrayList<String>()
            byUse.forEachIndexed { i, f ->
                bytes += f.second
                if (i >= maxFiles || bytes > maxBytes) out += f.first
            }
            return out
        }
    }
}

/**
 * The pictures kept in memory: at most [maxBytes], the least recently used let go first, but never one of the cards in
 * sight (put's keep). An LruCache alone let the first pictures go while the rest of the board's were drawn behind them:
 * the cards on the screen went back to their sketches and stayed so. Main thread only.
 */
class ThumbMemory<K, V>(private val maxBytes: Long, private val sizeOf: (V) -> Long) {
    private val map = LinkedHashMap<K, V>(16, 0.75f, true)

    var bytes = 0L
        private set

    val size: Int get() = map.size

    operator fun get(k: K): V? = map[k]

    /** Keeps [v] as [k], [keep] as just used; returns the keys let go to stay within [maxBytes]. */
    fun put(k: K, v: V, keep: Collection<K> = emptyList()): List<K> {
        map.remove(k)?.let { bytes -= sizeOf(it) }
        for (c in keep) map[c]
        map[k] = v
        bytes += sizeOf(v)
        if (bytes <= maxBytes) return emptyList()
        val gone = ArrayList<K>()
        val it = map.entries.iterator()
        while (bytes > maxBytes && it.hasNext()) {
            val e = it.next()
            if (e.key == k || e.key in keep) continue
            bytes -= sizeOf(e.value)
            gone += e.key
            it.remove()
        }
        return gone
    }

    /** Lets everything go (the window closed): returns the keys. */
    fun clear(): List<K> = map.keys.toList().also { map.clear(); bytes = 0L }
}

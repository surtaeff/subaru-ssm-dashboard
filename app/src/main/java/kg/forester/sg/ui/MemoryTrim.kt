package kg.forester.sg.ui

import android.content.ComponentCallbacks2

/**
 * What goes when Android says memory is short (onTrimMemory): «memory: trim level 5/15/20» came 71 times on 9 head
 * units in the logs of 2026-12, and WX55SX7S and Z259PJUQ were killed for low memory after it, while the app gave back
 * only the 3D frames and the app icons. Now also the map's tiles, the screens' background pictures and the voice model
 * (that one not while the ECU is connected unless it is [critical]).
 */
object MemoryTrim {
    /** Maps alive now, to empty their tile memory (osmdroid keeps the tiles it drew as bitmaps). */
    private val maps = java.util.Collections.newSetFromMap(java.util.WeakHashMap<org.osmdroid.views.MapView, Boolean>())

    fun mapMade(m: org.osmdroid.views.MapView) = synchronized(maps) { maps += m }

    /** The level at which even what is on screen gives back what can be read again: Android is about to kill. */
    fun critical(level: Int): Boolean = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE

    /** The app's window is not seen ([level] UI_HIDDEN and above): what only the screen needs can go whole. */
    fun hidden(level: Int): Boolean = level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN

    /** What a trim gives back (see [plan]). */
    enum class Part {
        /** osmdroid's pool of tile bitmaps kept for reuse, none of them drawn. */
        MAP_POOL,
        /** The tiles a map has drawn: read from the disk cache again when it is seen. */
        MAP_TILES,
        /** The screens' background pictures held in memory (Wallpapers). */
        PICTURES,
        /** The voice model, when no phrase is on its way (see SpeechMemory). */
        VOICE,
        /** ... even while the ECU is connected (the next phrase loads it again, seconds late). */
        VOICE_EVEN_LINKED,
    }

    /**
     * What goes at [level]: nothing below RUNNING_LOW (the activity calls no trim there); the pools, the pictures and an
     * unused voice from it on; the tiles drawn when the window is not seen or Android is about to kill; the voice even
     * with the ECU connected only then ([critical]).
     */
    fun plan(level: Int): Set<Part> {
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return emptySet()
        val p = mutableSetOf(Part.MAP_POOL, Part.PICTURES, Part.VOICE)
        if (critical(level) || hidden(level)) p += Part.MAP_TILES
        if (critical(level)) p += Part.VOICE_EVEN_LINKED
        return p
    }

    /** Off the main thread: the pools and caches that are only copies of what the disk or the code can make again. */
    fun trim(level: Int) {
        val p = plan(level)
        if (Part.MAP_POOL in p) runCatching { org.osmdroid.tileprovider.BitmapPool.getInstance().clearBitmapPool() }
        if (Part.MAP_TILES in p) {
            val live = synchronized(maps) { maps.toList() }
            live.forEach { m -> runCatching { m.post { runCatching { m.tileProvider.clearTileCache() } } } }
        }
        if (Part.PICTURES in p) runCatching { Wallpapers.trim() }
        if (Part.VOICE in p) kg.forester.sg.service.Speech.trim(critical = Part.VOICE_EVEN_LINKED in p)
    }
}

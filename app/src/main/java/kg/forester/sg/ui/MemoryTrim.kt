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
        /**
         * The tiles a map has drawn but those on screen now and around them (osmdroid's protected areas): the window is
         * seen, and emptying the whole cache blanked the visible map until its tiles came off the disk again.
         */
        MAP_TILES_UNSEEN,
        /** The screens' background pictures held in memory (Wallpapers). */
        PICTURES,
        /** The voice model, when no phrase is on its way (see SpeechMemory). */
        VOICE,
        /** ... even while the ECU is connected (the next phrase loads it again, seconds late). */
        VOICE_EVEN_LINKED,
    }

    /**
     * What goes at [level]: nothing below RUNNING_LOW (the activity calls no trim there); the pools, the pictures and an
     * unused voice from it on; the tiles drawn when the window is not seen, all but the visible ones when it is and
     * Android is about to kill (RUNNING_CRITICAL); the voice even with the ECU connected only then ([critical]).
     */
    fun plan(level: Int): Set<Part> {
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return emptySet()
        val p = mutableSetOf(Part.MAP_POOL, Part.PICTURES, Part.VOICE)
        if (hidden(level)) p += Part.MAP_TILES else if (critical(level)) p += Part.MAP_TILES_UNSEEN
        if (critical(level)) p += Part.VOICE_EVEN_LINKED
        return p
    }

    /** What a map's tile memory loses: nothing, all but what is on screen, or all of it. */
    enum class Tiles { KEEP, ALL_BUT_SHOWN, ALL }

    /** For a map [shown] on screen now, by the plan [p]: a map not shown (another screen's, its window hidden) loses all. */
    fun tiles(p: Set<Part>, shown: Boolean): Tiles = when {
        Part.MAP_TILES in p -> Tiles.ALL
        Part.MAP_TILES_UNSEEN in p -> if (shown) Tiles.ALL_BUT_SHOWN else Tiles.ALL
        else -> Tiles.KEEP
    }

    /** Off the main thread: the pools and caches that are only copies of what the disk or the code can make again. */
    fun trim(level: Int) {
        val p = plan(level)
        if (Part.MAP_POOL in p) runCatching { org.osmdroid.tileprovider.BitmapPool.getInstance().clearBitmapPool() }
        if (Part.MAP_TILES in p || Part.MAP_TILES_UNSEEN in p) {
            val live = synchronized(maps) { maps.toList() }
            // on the map's own thread, where osmdroid draws and collects its cache
            live.forEach { m -> runCatching { m.post { runCatching {
                when (tiles(p, m.isShown)) {
                    Tiles.ALL -> m.tileProvider.clearTileCache()
                    Tiles.ALL_BUT_SHOWN -> allButShown(m.tileProvider.tileCache)
                    Tiles.KEEP -> Unit
                }
            } } } }
        }
        if (Part.PICTURES in p) { runCatching { Wallpapers.trim() }; runCatching { ThemeThumbs.trim() } }
        if (Part.VOICE in p) kg.forester.sg.service.Speech.trim(critical = Part.VOICE_EVEN_LINKED in p)
    }

    /**
     * osmdroid's collection «with stressed memory»: every cached tile goes but the protected ones (the screen's area, its
     * border and the next zoom levels, MapTileProviderBasic's computers). Back to normal after it: MapTileProviderBasic
     * sets it off and nothing else turns it on.
     */
    private fun allButShown(c: org.osmdroid.tileprovider.MapTileCache) {
        c.setStressedMemory(true)
        try { c.garbageCollection() } finally { c.setStressedMemory(false) }
    }
}

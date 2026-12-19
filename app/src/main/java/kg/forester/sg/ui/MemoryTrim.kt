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

    /** Off the main thread: the pools and caches that are only copies of what the disk or the code can make again. */
    fun trim(level: Int) {
        // tile bitmaps kept for reuse, none of them drawn
        runCatching { org.osmdroid.tileprovider.BitmapPool.getInstance().clearBitmapPool() }
        // the tiles drawn: from the disk cache again when the map is seen
        if (critical(level) || hidden(level)) {
            val live = synchronized(maps) { maps.toList() }
            live.forEach { m -> runCatching { m.post { runCatching { m.tileProvider.clearTileCache() } } } }
        }
        runCatching { Wallpapers.trim() }
        kg.forester.sg.service.Speech.trim(critical = critical(level))
    }
}

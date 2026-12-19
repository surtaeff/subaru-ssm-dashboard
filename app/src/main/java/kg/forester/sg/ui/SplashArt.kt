package kg.forester.sg.ui

/**
 * The pictures of the start-up screen in «Случайная»: the app's own CarPulse art and the owner's five.
 *
 * The five live in assets/splash_art/ and in [owner] only — the one folder and this one list, so taking them out is one
 * commit (their marks are the owner's call, see the design spec). They are 1672×941 WebP at q72 (≈ 220–300 KB each).
 * [path] is the only place their file names are made: an add-on pack moving them elsewhere changes that line alone.
 */
object SplashArt {
    const val CARPULSE = "carpulse"
    /** The driver's own picture («Своя картинка»), when it is in the pool. */
    const val OWN = "own"
    const val FOLDER = "splash_art"
    const val W = 1672
    const val H = 941

    /** One picture: its id, a name for the settings, and where the car and the face are (source px), kept in any crop. */
    class Pic(val id: String, val name: String, val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
        val art: SplashFrame.Art by lazy { SplashFrame.Art(W, H, x0, y0, x1, y1, 0, 0, 0, 0, 0, 0, SplashFrame.Overlay.PILL) }
    }

    val owner = listOf(
        Pic("sakura_sg", "Сакура и Forester", 93, 0, 1533, 836),
        Pic("neon_fuji", "Неоновая Фудзи", 23, 0, 1393, 848),
        Pic("cyber_sakura", "Киберпанк-сакура", 23, 46, 1625, 790),
        Pic("red_moons", "Алые луны", 23, 0, 1393, 848),
        Pic("poster_fuji", "Постер у Фудзи", 58, 70, 1393, 813),
    )

    /** Every picture of the pool, the app's own first. */
    val ids: List<String> = listOf(CARPULSE) + owner.map { it.id }

    fun pic(id: String): Pic? = owner.firstOrNull { it.id == id }

    /** The asset a picture is read from. */
    fun path(id: String): String = "$FOLDER/$id.webp"

    /** The stored list of pictures switched on ("" = all of them), as ids known now, in their order; [own] adds the driver's. */
    fun enabled(stored: String, own: Boolean): List<String> {
        if (stored.isBlank()) return ids
        val on = stored.split(',').map { it.trim() }.toSet()
        return (ids + OWN).filter { it in on && (it != OWN || own) }
    }

    /** The stored list with the driver's own picture switched on as well. */
    fun withOwn(stored: String): String = (enabled(stored, true) + OWN).distinct().joinToString(",")

    /** [id] switched on or off in the stored list; the last one left stays on. */
    fun toggled(stored: String, id: String, own: Boolean): String {
        val now = enabled(stored, own)
        val next = if (id in now) now - id else (ids + OWN).filter { it in now || it == id }
        return (if (next.isEmpty()) now else next).joinToString(",")
    }
}

/** Which picture a start shows: uniform, and never the one of the last start again (unless it is the only one). */
object SplashPicker {
    fun next(pool: List<String>, last: String?, roll: Int): String {
        if (pool.isEmpty()) return SplashArt.CARPULSE
        val choices = pool.filter { it != last }.ifEmpty { pool }
        return choices[Math.floorMod(roll, choices.size)]
    }
}

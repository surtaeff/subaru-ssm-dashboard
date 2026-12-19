package kg.forester.sg.data

import kotlin.math.pow

/**
 * Keeps a theme the driver made readable (specs/design-v2.md B2). A colour that doesn't read on what it lies on is moved
 * in lightness only, in OKLCH ([Oklch]), just as far as it takes: the hue the driver picked stays, so a teal stays teal.
 * The status colours (норма, внимание, опасно) keep their hue whatever happens: only their shade may change.
 *
 * All colours are 0xRRGGBB; a surface may carry an alpha (0xAARRGGBB), and is measured as laid over the background.
 */
object ContrastFix {
    /** Values and titles: read in a glance, on a card. */
    const val TEXT = 7f
    /** Text elsewhere, captions, the accent as text or an icon. */
    const val READ = 4.5f
    /** What isn't text: ticks, a switch's track, a bar on its panel (WCAG 1.4.11). */
    const val GRAPHIC = 3f

    enum class Role(val title: String) {
        TEXT("Текст"), SUB("Подписи"), GRAY("Деления"), ACCENT("Акцент"), FILL("Кнопки"), ON_FILL("Текст на кнопках"),
        GREEN("Норма"), ORANGE("Внимание"), RED("Опасно"), BLUE("Холодно"), CARD("Карточки"),
    }

    /** The colours of a theme the fixer looks at. */
    data class Colours(
        val bg: Int, val card: Int, val cardHi: Int, val sheet: Int,
        val text: Int, val sub: Int, val gray: Int,
        val accent: Int, val fill: Int, val onFill: Int,
        val green: Int, val orange: Int, val red: Int, val blue: Int,
    )

    /** One change: [role] went from [from] to [to], its contrast from [before] to [after]. */
    data class Fix(val role: Role, val from: Int, val to: Int, val before: Float, val after: Float)

    class Result(val colours: Colours, val fixes: List<Fix>)

    /** How [role] reads now against what it must ([min]) on its worst surface. */
    data class Check(val role: Role, val ratio: Float, val min: Float) {
        val ok: Boolean get() = ratio >= min - 0.005f
    }

    enum class Warn(val text: String) {
        ACCENT_LIKE_ALARM("Акцент похож на цвет тревоги: шкалы в норме будут белыми"),
        LIGHT_AT_NIGHT("Светлая тема ночью слепит: для ночи выберите тёмную"),
        PICTURE_UNDER_TEXT("Текст на картинке может теряться: добавьте затемнение или плотность карточек"),
    }

    // ---------------------------------------------------------------- the measures

    /** The WCAG 2 contrast of two colours (alpha ignored). */
    fun ratio(a: Int, b: Int): Float {
        val x = luminance(a)
        val y = luminance(b)
        return ((maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)).toFloat()
    }

    fun luminance(rgb: Int): Double {
        fun ch(v: Int) = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(rgb shr 16 and 255) + 0.7152 * ch(rgb shr 8 and 255) + 0.0722 * ch(rgb and 255)
    }

    /** [argb] laid over the solid [under]: what the eye gets from a see-through card. No alpha written (0) is solid. */
    fun over(argb: Int, under: Int): Int {
        val a = argb ushr 24
        val alpha = if (a == 0) 1.0 else a / 255.0
        fun mix(s: Int) = ((argb shr s and 255) * alpha + (under shr s and 255) * (1 - alpha) + 0.5).toInt().coerceIn(0, 255)
        return (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    private fun solid(c: Int) = c and 0xFFFFFF

    /**
     * [rgb] if it reads on [against] at [min] already; else the nearest shade of it, in OKLCH lightness and the same hue,
     * that does, towards white on a dark ground and towards black on a light one. When no shade can (a mid grey asked
     * for 7:1), the end itself: white or black. [keepSide]: it stays lighter (or darker) than [against], as it is, and
     * gives the end of its own side rather than cross over: text on several surfaces must not flip on one of them.
     */
    fun tone(rgb: Int, against: Int, min: Float, keepSide: Boolean = false): Int {
        val c = solid(rgb)
        val bg = solid(against)
        if (ratio(c, bg) >= min) return c
        val up = if (keepSide) luminance(c) >= luminance(bg) else ratio(0xFFFFFF, bg) >= ratio(0x000000, bg)
        val o = Oklch.of(c)
        val end = if (up) 1.0 else 0.0
        val endRgb = if (up) 0xFFFFFF else 0x000000
        if (ratio(endRgb, bg) < min) return endRgb
        // the lightness nearest to the colour's own that reads: between where it is and the end
        var near = o.l
        var far = end
        repeat(26) {
            val mid = (near + far) / 2
            if (ratio(Oklch(mid, o.c, o.h).toRgb(), bg) >= min) far = mid else near = mid
        }
        val out = Oklch(far, o.c, o.h).toRgb()
        return if (ratio(out, bg) >= min) out else endRgb
    }

    /** The lowest contrast of [fg] over all of [on]. */
    private fun worst(fg: Int, on: List<Int>): Pair<Float, Int> = on.map { ratio(fg, it) to it }.minBy { it.first }

    private class Need(val role: Role, val min: Float, val on: (Surfaces) -> List<Int>)

    private class Surfaces(val bg: Int, val card: Int, val cardHi: Int, val sheet: Int)

    private fun surfaces(c: Colours): Surfaces {
        val bg = solid(c.bg)
        return Surfaces(bg, over(c.card, bg), over(c.cardHi, bg), over(c.sheet, bg))
    }

    private val needs = listOf(
        Need(Role.TEXT, TEXT) { listOf(it.card) },
        Need(Role.TEXT, READ) { listOf(it.bg, it.cardHi, it.sheet) },
        Need(Role.SUB, READ) { listOf(it.bg, it.card, it.cardHi, it.sheet) },
        Need(Role.ACCENT, READ) { listOf(it.card, it.cardHi) },
        Need(Role.GRAY, GRAPHIC) { listOf(it.card) },
        Need(Role.GREEN, READ) { listOf(it.card) },
        Need(Role.ORANGE, READ) { listOf(it.card) },
        Need(Role.RED, READ) { listOf(it.card) },
        Need(Role.BLUE, READ) { listOf(it.card) },
    )

    private fun get(c: Colours, r: Role): Int = when (r) {
        Role.TEXT -> c.text; Role.SUB -> c.sub; Role.GRAY -> c.gray; Role.ACCENT -> c.accent
        Role.FILL -> c.fill; Role.ON_FILL -> c.onFill; Role.GREEN -> c.green; Role.ORANGE -> c.orange
        Role.RED -> c.red; Role.BLUE -> c.blue; Role.CARD -> c.card
    }

    private fun set(c: Colours, r: Role, v: Int): Colours = when (r) {
        Role.TEXT -> c.copy(text = v); Role.SUB -> c.copy(sub = v); Role.GRAY -> c.copy(gray = v); Role.ACCENT -> c.copy(accent = v)
        Role.FILL -> c.copy(fill = v); Role.ON_FILL -> c.copy(onFill = v); Role.GREEN -> c.copy(green = v)
        Role.ORANGE -> c.copy(orange = v); Role.RED -> c.copy(red = v); Role.BLUE -> c.copy(blue = v); Role.CARD -> c.copy(card = v)
    }

    /** Every rule, as it reads now: what the editor shows beside each colour. */
    fun check(c: Colours): List<Check> {
        val s = surfaces(c)
        val byRole = LinkedHashMap<Role, Check>()
        for (n in needs) {
            val r = worst(solid(get(c, n.role)), n.on(s)).first
            val prev = byRole[n.role]
            // the strictest shortfall of a role is what is shown
            if (prev == null || r / n.min < prev.ratio / prev.min) byRole[n.role] = Check(n.role, r, n.min)
        }
        byRole[Role.ON_FILL] = Check(Role.ON_FILL, ratio(solid(c.onFill), solid(c.fill)), READ)
        return byRole.values.toList()
    }

    /**
     * Whether the words of a theme on the ground [bg] are light (a dark theme) or dark: the side with more room on it.
     * One answer for the whole theme, since one text colour is written on the ground, the cards and the dialogs alike.
     */
    fun lightText(bg: Int): Boolean = ratio(0xFFFFFF, solid(bg)) >= ratio(0x000000, solid(bg))

    /**
     * [rgb] if it reads on [against] at [min]; else the shade of it, same hue, nearest to it on the [up] side (lighter
     * than [against], or darker) that does; the end itself (white or black) when none does. Unlike [tone] it may cross
     * [against]: a black text on a dark card comes out as the lightest grey that reads there.
     */
    fun toward(rgb: Int, against: Int, min: Float, up: Boolean): Int {
        val c = solid(rgb)
        val bg = solid(against)
        if (ratio(c, bg) >= min) return c
        val endRgb = if (up) 0xFFFFFF else 0x000000
        if (ratio(endRgb, bg) < min) return endRgb
        val o = Oklch.of(c)
        // from the colour's own lightness to the end: what lies between it and [against] reads even less, past [against]
        // the contrast only grows, so the passing part is one stretch next to the end
        var near = o.l
        var far = if (up) 1.0 else 0.0
        repeat(26) {
            val mid = (near + far) / 2
            if (ratio(Oklch(mid, o.c, o.h).toRgb(), bg) >= min) far = mid else near = mid
        }
        val out = Oklch(far, o.c, o.h).toRgb()
        return if (ratio(out, bg) >= min) out else endRgb
    }

    /** [c] made readable, with what was changed. A theme that already reads comes back as it is, with no fixes. */
    fun fix(c: Colours): Result {
        var out = c
        val fixes = ArrayList<Fix>()
        // the ground sets the side of the words: light ones on a dark ground (a night theme), dark ones on a light ground
        val ground = solid(c.bg)
        val light = lightText(ground)
        val end = if (light) 0xFFFFFF else 0x000000
        // the surfaces first: one the words can't read on whatever shade they take (light grey cards in a dark theme)
        // moves away from them, keeping its hue
        fun away(v: Int, need: Float): Int? {
            val surface = over(v, ground)
            if (ratio(end, surface) >= need) return null
            // towards the other end: a white card under white words has no side of its own to keep
            return toward(surface, end, need + 1.5f, up = !light)
        }
        away(out.card, TEXT)?.let { to ->
            fixes += Fix(Role.CARD, out.card, to, ratio(solid(out.text), over(out.card, ground)), ratio(solid(out.text), to))
            out = out.copy(card = to)
        }
        away(out.cardHi, READ)?.let { out = out.copy(cardHi = it) }
        away(out.sheet, READ)?.let { out = out.copy(sheet = it) }
        for (n in needs) {
            val s = surfaces(out)
            val now = solid(get(out, n.role))
            var v = now
            // tone against the worst surface until all of them pass; the surfaces now lie on one side and the colour goes
            // to the other, so every step only adds contrast and it converges; a colour on the wrong side crosses over
            repeat(3) {
                val (r, surface) = worst(v, n.on(s))
                if (r >= n.min) return@repeat
                v = toward(v, surface, n.min, up = light)
            }
            if (v != now) {
                fixes += Fix(n.role, now, v, worst(now, n.on(s)).first, worst(v, n.on(s)).first)
                out = set(out, n.role, v)
            }
        }
        // a filled button: white or near-black on it, whichever reads better, and the fill moved if neither does
        val fill = solid(out.fill)
        val onWhite = ratio(0xFFFFFF, fill)
        val onDark = ratio(0x111111, fill)
        val on = solid(out.onFill)
        if (ratio(on, fill) < READ) {
            val pick = if (onWhite >= onDark) 0xFFFFFF else 0x111111
            if (pick != on) {
                fixes += Fix(Role.ON_FILL, on, pick, ratio(on, fill), ratio(pick, fill))
                out = out.copy(onFill = pick)
            }
            if (ratio(pick, fill) < READ) {
                val to = tone(fill, pick, READ)
                fixes += Fix(Role.FILL, fill, to, ratio(pick, fill), ratio(pick, to))
                out = out.copy(fill = to)
            }
        }
        return Result(out, fixes)
    }

    /** What is worth a word but is no fault: the editor shows it, nothing is changed for it. */
    fun warnings(c: Colours, pictureBehind: Boolean = false, dim: Int = 0, cardOpacity: Int = 100): List<Warn> {
        val w = ArrayList<Warn>()
        val a = Oklch.of(solid(c.accent))
        if (a.c > 0.06) {
            val alarm = listOf(c.red, c.orange).map { Oklch.of(solid(it)).h }
            if (alarm.any { Oklch.hueDistance(it, a.h) < 20.0 }) w += Warn.ACCENT_LIKE_ALARM
        }
        if (luminance(solid(c.bg)) > 0.4) w += Warn.LIGHT_AT_NIGHT
        if (pictureBehind && cardOpacity < 70 && dim < 30) w += Warn.PICTURE_UNDER_TEXT
        return w
    }
}

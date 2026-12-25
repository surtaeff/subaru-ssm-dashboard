package kg.forester.sg.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin

/** What a reading must not touch: a box round ([x], [y]), in shares of the dial's radius from its centre (y down). */
class DialSpot(val x: Float, val y: Float, val halfW: Float, val halfH: Float)

/** A reading's text size and where the middle of its digits goes, in shares of the dial's radius from its centre (y down). */
data class ReadingPlace(val size: Float, val y: Float)

/**
 * How large a round dial's reading can be. It used to be one size whatever was round it, a third of the radius, right over
 * the needle's hub («шрифт в приборах можно пожирнее самих показаний», a 10" landscape unit). Now it is as large as the
 * scale it sits in leaves room for, between the hub and the numbers at the top. Pure arithmetic, no Android here.
 */
internal object ReadingMath {
    /** Half the height of a digit against the text size (cap height 0.71 in Roboto and near it in the themes' fonts). */
    const val HALF_DIGIT = 0.36f
    /** No reading is larger than this, however short, so dials side by side don't differ too much. */
    const val CAP = 0.44f
    /** The size the plain and the thin («Минимализм») dials had before: a reading never gets smaller than it was. */
    const val WAS = 0.3226f
    const val WAS_MINIMAL = 0.40f
    /** The hub with a little air round it. */
    const val HUB = 0.09f
    private const val GAP = 0.03f

    /** The widest a character of a bold number gets against the text size; for a guess where nothing measures the text. */
    fun em(text: String): Float = text.fold(0f) { a, ch ->
        a + when (ch) { '.', ',' -> 0.3f; '-' -> 0.42f; '—' -> 0.88f; else -> 0.6f }
    }

    /** Segment digits: every one is as wide as an «8», a point takes no room of its own. */
    const val SEGMENT = 0.816f
    fun cells(text: String): Int = text.count { it != '.' && it != ',' }

    /** Of the two ends of a scale, the number that takes more room. */
    fun widest(format: String, min: Float, max: Float): String {
        val lo = format.format(min)
        val hi = format.format(max)
        return if (em(lo) > em(hi)) lo else hi
    }

    /** Whether the plain dial writes a number at the [i]-th major tick of a scale of [span]: every other one on a long scale. */
    fun numbered(i: Int, step: Float, span: Float): Boolean = step * 2 > span / 8 || i % 2 == 0

    /** The numbers of the plain dial's scale as spots, where drawDial writes them. */
    fun labels(st: DialStyle, min: Float, max: Float, step: Float, labelDiv: Float): List<DialSpot> {
        if (step <= 0f || max <= min) return emptyList()
        val at = if (st.band != null) 0.80f else 0.86f - (if (st.minimal) 0.035f * 5.5f else 0.07f * 3.9f)
        val size = (if (st.band != null) 0.15f else 0.13f) * st.numberScale
        val own = if (st.marks.isEmpty()) st.marks else DialOptions.onScale(st.marks, min, max)
        val all = if (own.isNotEmpty()) own.map { it to DialOptions.label(it, labelDiv) }
            else (0..round((max - min) / step).toInt()).filter { numbered(it, step, max - min) }
                .map { (min + step * it).let { x -> x to GaugeMath.labelText(x, step, labelDiv) } }
        return all.map { (x, text) ->
            val a = GaugeMath.deg(GaugeMath.share(x, min, max), st.sweep) * (PI / 180.0).toFloat()
            DialSpot(at * cos(a), at * sin(a), em(text) * size / 2f, HALF_DIGIT * size)
        }
    }

    /** How far from the centre the ticks leave the face free. */
    fun inside(st: DialStyle): Float = if (st.band != null) 0.49f else if (st.minimal) 0.75f else 0.66f

    /** A needle on a hub in the middle of the dial; without one the reading may stand right in the centre. */
    fun hasHub(st: DialStyle): Boolean = st.needle.alpha > 0f && !st.segments && !st.shortNeedle

    private fun fits(size: Float, y: Float, em: Float, spots: List<DialSpot>, ring: Float, hub: Float, gap: Float): Boolean {
        val w = em * size / 2f
        val h = HALF_DIGIT * size
        if (hypot(w, abs(y) + h) > ring) return false
        if (hub > 0f && y + h > -hub) return false
        return spots.none { abs(it.x) < w + it.halfW + gap && abs(it.y - y) < h + it.halfH + gap }
    }

    /**
     * The largest place, up to [cap], for a number [em] text sizes wide, inside [ring] and clear of [spots] and of a hub of
     * radius [hub] (0 = none), [gap] of air between them. Of equally large places the one nearest the centre.
     */
    fun place(em: Float, spots: List<DialSpot>, ring: Float, hub: Float, cap: Float, gap: Float = GAP): ReadingPlace {
        var best = ReadingPlace(0f, 0f)
        var y = if (hub > 0f) -hub - 0.05f else 0f
        while (y > -0.5f) {
            if (fits(cap, y, em, spots, ring, hub, gap)) return ReadingPlace(cap, y)
            // smaller always fits where larger did, so the largest is found by halving
            var lo = best.size
            if (lo == 0f || fits(lo, y, em, spots, ring, hub, gap)) {
                var hi = cap
                repeat(8) { val m = (lo + hi) / 2f; if (fits(m, y, em, spots, ring, hub, gap)) lo = m else hi = m }
                if (lo > best.size + 0.002f) best = ReadingPlace(lo, y)
            }
            y -= 0.02f
        }
        return best
    }

    /**
     * The plain dial's reading: over the hub, as large as fits there. [scale] is the driver's own size: a smaller one is just
     * that much smaller; a larger one may go over the hub and right up to the scale's numbers to find room. Where the scale leaves less than the reading had
     * before, it stays as it was, in the middle.
     */
    fun plain(st: DialStyle, em: Float, spots: List<DialSpot>): ReadingPlace {
        val scale = st.reading
        val ring = inside(st)
        val hub = if (hasHub(st)) HUB else 0f
        val usual = place(em, spots, ring, hub, CAP)
        var best = if (scale <= 1f) ReadingPlace(usual.size * scale, usual.y) else {
            val want = usual.size * scale
            val over = place(em, spots, ring, hub, want, 0f)
            val any = if (hub > 0f && over.size < want * 0.98f) place(em, spots, ring, 0f, want, 0f) else over
            if (any.size > over.size * 1.02f) any else over
        }
        val was = minOf((if (st.minimal) WAS_MINIMAL else WAS) * scale, 1.04f / em.coerceAtLeast(0.1f))
        if (best.size < was * 0.95f) best = ReadingPlace(was, 0f)
        return best
    }

    /** The face's edge at the foot of the scale: no numbers and no ticks there. */
    private const val FOOT = 0.93f
    /** The unit stands between the hub and a reading under it. */
    private const val ROOF = 0.40f
    /** A read-out window's height against its width. */
    const val WINDOW_TALL = 0.38f

    /**
     * The largest place, up to [want], in the opening at the foot of the scale: under the hub and its unit, clear of the
     * scale's numbers and of the needle at either end. The needle never comes there, so it neither hides behind a number nor
     * crosses it. The shape is [halfW] and [halfH] of its size to a side; [tight] leaves less air, for a size of the driver's own.
     */
    fun foot(st: DialStyle, halfW: Float, halfH: Float, spots: List<DialSpot>, want: Float, tight: Boolean = false): ReadingPlace {
        val edge = if (tight) 0.97f else FOOT
        val air = if (tight) 0f else GAP
        val roof = if (tight) ROOF - 0.03f else ROOF
        val needle = if (tight) 0.03f else 0.07f
        val slope = kotlin.math.tan(((360f - st.sweep) / 2f).coerceIn(1f, 89f) * (PI / 180.0).toFloat())
        fun fits(size: Float, y: Float): Boolean {
            val w = halfW * size
            val h = halfH * size
            if (y - h < roof || hypot(w, y + h) > edge || w > (y - h) * slope - needle) return false
            return spots.none { abs(it.x) < w + it.halfW + air && abs(it.y - y) < h + it.halfH + air }
        }
        var best = ReadingPlace(0f, 0f)
        var y = ROOF
        while (y < 0.9f) {
            if (fits(want, y)) return ReadingPlace(want, y)
            var lo = 0f
            var hi = want
            repeat(9) { val m = (lo + hi) / 2f; if (fits(m, y)) lo = m else hi = m }
            if (lo > best.size + 0.002f) best = ReadingPlace(lo, y)
            y += 0.01f
        }
        return best
    }

    /** The app's own round dial's reading: at the [foot] of the scale where a needle turns on a hub, else where [plain] has it. */
    fun clear(st: DialStyle, em: Float, spots: List<DialSpot>): ReadingPlace {
        if (!hasHub(st)) return plain(st, em, spots)
        val usual = foot(st, em / 2f, HALF_DIGIT, spots, CAP)
        // a very long number between large numbers of the driver's own: over the hub, as it was
        if (usual.size < 0.26f) return plain(st, em, spots)
        val scale = st.reading
        return if (scale <= 1f) ReadingPlace(usual.size * scale, usual.y)
            else foot(st, em / 2f, HALF_DIGIT, spots, usual.size * scale, tight = true)
    }

    /** A read-out window (its size is its width): at the [foot] of the scale too; with a needle's tip alone, in the middle. */
    fun window(st: DialStyle, spots: List<DialSpot>): ReadingPlace {
        val want = 0.88f * st.reading.coerceAtMost(1.3f)
        if (!hasHub(st)) return if (st.shortNeedle) ReadingPlace(minOf(want, 0.80f), -0.05f) else ReadingPlace(want, 0f)
        return foot(st, 0.5f, WINDOW_TALL / 2f, spots, want, tight = st.reading > 1f)
    }

    /** Whether the reading stands under the hub: its unit goes over it then, and what stood at the foot over the hub. */
    fun atFoot(st: DialStyle, place: ReadingPlace): Boolean = hasHub(st) && place.y > 0f

    /** Where the unit's line starts, under the reading and under the hub; [tall]: half the reading's height against its size. */
    fun unitTop(st: DialStyle, place: ReadingPlace, shown: Boolean, tall: Float = HALF_DIGIT): Float {
        if (shown && atFoot(st, place)) return HUB + 0.02f
        val under = if (hasHub(st)) HUB + 0.02f else if (shown) 0f else -0.1f
        return if (shown) maxOf(under, place.y + tall * place.size + 0.05f) else under
    }

    /** A read-out window always shows room for three digits. */
    const val WINDOW_CELLS = 3
    /** The digits of a read-out window [w] wide and [h] tall: segment ones ([cells] of them) or plain bold ones [em] wide. */
    fun segmentSize(w: Float, h: Float, cells: Int): Float = minOf(h * 0.79f, w * 0.86f / (cells.coerceAtLeast(WINDOW_CELLS) * SEGMENT))
    fun framedSize(w: Float, h: Float, em: Float): Float = minOf(h * 1.1f, w * 0.88f / em.coerceAtLeast(0.1f))

    const val LCD_CELLS = 2
    /** A round digital meter's digits against its side: the widest number of the range always inside the glass. */
    fun lcdSize(cells: Int): Float = minOf(0.26f, 0.62f / (cells.coerceAtLeast(LCD_CELLS) * SEGMENT))

    /** The unlit «8»s behind [text]: as many as the scale's [widest] number has digits, the point where the text has it. */
    fun unlit(text: String, widest: String, least: Int): String {
        val body = lit(if (text.any { it.isDigit() }) text else widest)
        val eights = body.map { if (it.isDigit() || it == '-') '8' else it }.joinToString("")
        return "8".repeat((maxOf(cells(widest), least) - cells(eights)).coerceAtLeast(0)) + eights
    }

    /** [text] in the characters a segment display has: no long dash, no comma (a Russian unit writes «14,7»). */
    fun lit(text: String): String = text.replace('—', '-').replace(',', '.')
}

/** The size of the reading against the design's: the driver's own, else it goes with the scale's numbers as it always did. */
internal val DialStyle.reading: Float get() = readingScale ?: numberScale

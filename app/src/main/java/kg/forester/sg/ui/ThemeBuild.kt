package kg.forester.sg.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import kg.forester.sg.data.ContrastFix
import kg.forester.sg.data.Oklch
import kg.forester.sg.data.ThemeSpec
import kg.forester.sg.data.ThemeStore

/**
 * A theme the driver made, as the [Palette] everything draws with (specs/design-v2.md B2): its base with the changes laid
 * on, the roles it didn't set derived from the ones it did (a raised card from the card, in OKLCH lightness), and then
 * made readable by [ContrastFix]. What comes out always passes: the editor can show a warning, it can't save a theme
 * whose text doesn't read.
 */
object ThemeBuild {
    fun rgb(c: Color): Int = c.toArgb() and 0xFFFFFF
    fun argb(c: Color): Int = c.toArgb()
    fun color(rgb: Int): Color = Color(rgb or (0xFF shl 24))

    /** An int the fixer handed back: with its alpha when it has one written, else solid. */
    private fun keep(v: Int): Color = if (v ushr 24 == 0) color(v) else Color(v)

    /** [rgb] lighter (or darker, negative) by [dl] of OKLCH lightness, same hue. */
    fun shift(rgb: Int, dl: Double): Int = Oklch.of(rgb).let { Oklch((it.l + dl).coerceIn(0.0, 1.0), it.c, it.h).toRgb() }

    /** A hue's three accent shades from one colour picked, for a theme with its own: text, fill, the gradient's far end. */
    fun accentOf(pick: Int, card: Int, dark: Boolean): Triple<Int, Int, Int> {
        val o = Oklch.of(pick)
        val main = ContrastFix.tone(pick, card, ContrastFix.READ)
        // the fill: the hue a little deeper on a dark theme, so white sits on it; the picked one itself on a light one
        val deep = if (dark) Oklch((o.l * 0.82).coerceAtMost(0.62), o.c, o.h).toRgb() else pick
        val second = Oklch(o.l, o.c, (o.h + 320.0) % 360.0).toRgb()
        return Triple(main, deep, second)
    }

    /** A dark theme: light words on its ground. The same answer [ContrastFix.fix] gives, so the raised cards go its way. */
    fun ThemeSpec.isDark(base: Palette): Boolean = bg?.let { ContrastFix.lightText(it) } ?: (base.hair == Color.White)

    /** The theme's palette, readable. [fixes] gets what the fixer changed (for the editor to show), when given. */
    fun build(t: ThemeSpec, fixes: MutableList<ContrastFix.Fix>? = null): Palette {
        val base = Palette.byId(t.base).let { if (it.id == t.base) it else Palette.GRAPHITE }
        val dark = t.isDark(base)
        val bg = t.bg ?: rgb(base.bg)
        // surfaces: a set card gives the raised card and the dialog's panel, one and two steps from it
        val step = if (dark) 1.0 else -1.0
        val cardArgb = t.surface?.let { it or (0xFF shl 24) } ?: argb(base.card)
        val cardHi = t.surface?.let { shift(it, 0.06 * step) or (0xFF shl 24) } ?: argb(base.cardHi)
        val sheet = t.surface?.let { shift(it, 0.03 * step) } ?: rgb(base.sheet)
        val cardSolid = ContrastFix.over(cardArgb, bg)
        val text = t.text ?: rgb(base.text)
        val sub = t.sub ?: rgb(base.sub)
        val gray = if (t.sub != null) mix(sub, cardSolid, 0.45) else rgb(base.gray)
        val own = t.accent?.let { accentOf(it, cardSolid, dark) }
        val baseAccent = base.ownTheme
        val accentMain = own?.first ?: baseAccent?.main?.let(::rgb) ?: rgb(AccentTheme.VIOLET.main)
        val fill = own?.second ?: base.accentFill?.last()?.let(::rgb) ?: baseAccent?.deep?.let(::rgb) ?: rgb(AccentTheme.VIOLET.theme.fill)
        val onFill = rgb(base.onAccent)

        val fixed = ContrastFix.fix(
            ContrastFix.Colours(
                bg, cardArgb, cardHi, sheet, text, sub, gray, accentMain, fill, onFill,
                rgb(base.green), rgb(base.orange), rgb(base.red), rgb(base.blue),
            ),
        )
        fixes?.addAll(fixed.fixes)
        val c = fixed.colours
        val accentSet = own != null
        val theme = when {
            accentSet -> UiTheme(color(c.accent), color(c.fill), color(own!!.third))
            // the base's own accent, its main shade as the fixer left it on these cards (unchanged where it read)
            baseAccent != null && rgb(baseAccent.main) != c.accent -> baseAccent.copy(main = color(c.accent))
            else -> baseAccent
        }
        val border = when (t.borders) {
            ThemeSpec.Borders.NONE -> Color.Transparent
            ThemeSpec.Borders.HAIRLINE -> color(c.text).copy(alpha = if (dark) 0.10f else 0.16f)
            ThemeSpec.Borders.ACCENT -> color(c.fill).copy(alpha = 0.55f)
            ThemeSpec.Borders.BASE -> t.border?.let(::color) ?: base.border
        }
        val ownCorner = t.corner >= 0
        val font = when (t.font) {
            "sys" -> null
            "condensed" -> ThemeFonts.condensed
            "exo" -> ThemeFonts.exo
            "jura" -> ThemeFonts.jura
            else -> base.font
        }
        val charEm = when (t.font) { "sys" -> 0.62f; "condensed" -> 0.5f; "exo" -> 0.74f; "jura" -> 0.64f; else -> base.charEm }
        val digitEm = when (t.font) { "sys", "condensed" -> 0.62f; "exo" -> 0.66f; "jura" -> 0.7f; else -> base.digitEm }
        val bgSet = t.bg != null
        val surfaceSet = t.surface != null
        val solidActive = base.activeFill != null
        return base.copy(
            id = t.id,
            title = t.name,
            bg = color(c.bg),
            bgTop = if (bgSet) color(shift(c.bg, 0.015 * step)) else base.bgTop,
            card = keep(c.card),
            cardHi = keep(c.cardHi),
            sheet = color(c.sheet and 0xFFFFFF),
            border = border,
            text = color(c.text),
            sub = color(c.sub),
            gray = color(c.gray),
            blue = color(c.blue), green = color(c.green), orange = color(c.orange), red = color(c.red),
            ink = if (t.text != null) color(c.text) else base.ink,
            hair = if (dark) Color.White else color(c.text),
            // the words on a filled accent: the base's own, made for its own fill, unless the theme fills in its own accent
            onAccent = if (accentSet) color(c.onFill) else base.onAccent,
            overlay = if (bgSet || surfaceSet) color(c.sheet and 0xFFFFFF).copy(alpha = 0.95f) else base.overlay,
            veil = if (bgSet) color(c.bg).copy(alpha = 0.94f) else base.veil,
            railTop = t.railColor?.let(::color) ?: if (bgSet) color(c.bg) else base.railTop,
            railFoot = t.railColor?.let(::color) ?: if (bgSet) color(c.bg) else base.railFoot,
            lightest = if (bgSet) color(c.bg) else base.lightest,
            backdrop = if (bgSet) Palette.Backdrop.PLAIN else base.backdrop,
            cardGradient = if (surfaceSet) null else base.cardGradient,
            accentFill = if (accentSet) listOf(color(c.fill), color(c.fill)) else base.accentFill,
            activeGlow = when (t.glow) { 0 -> null; 1 -> theme?.main ?: color(c.accent); else -> base.activeGlow },
            thin = when (t.weight) { -1 -> true; 1 -> false; else -> base.thin },
            boldText = when (t.weight) { 1 -> true; -1 -> false; else -> base.boldText },
            corner = if (ownCorner) t.corner.dp else base.corner,
            cornerSmall = if (ownCorner) (t.corner * 0.75f).coerceAtLeast(minOf(t.corner, 4).toFloat()).dp else base.cornerSmall,
            cornerCap = if (ownCorner) (if (t.corner == 0) 0.dp else null) else base.cornerCap,
            hueFollows = !accentSet && base.hueFollows,
            race = t.chamfer ?: base.race,
            solidSmall = if (t.chamfer != null) (t.chamfer || solidActive && base.solidSmall) else base.solidSmall,
            activeFill = if (accentSet && solidActive) color(c.fill) else base.activeFill,
            activeText = if (accentSet && solidActive) color(c.onFill) else base.activeText,
            activeEdge = if (accentSet && base.activeEdge != null) color(c.fill) else base.activeEdge,
            font = font,
            fontFromSp = if (t.font.isNotEmpty()) (if (t.font == "jura") 14f else 0f) else base.fontFromSp,
            titleCase = when (t.caps) { true -> Palette.TitleCase.UPPER; false -> Palette.TitleCase.AS_IS; null -> base.titleCase },
            titleColor = if (accentSet && base.titleColor != null) color(c.accent) else base.titleColor,
            titleBand = if (accentSet && base.titleBand != null) color(c.fill) else base.titleBand,
            navBar = t.railColor?.let(::color) ?: base.navBar,
            highlight = t.highlight?.let(::color) ?: base.highlight,
            charEm = charEm, digitEm = digitEm,
            ownAccent = theme,
            solidAccent = base.solidAccent || accentSet,
            calm = when (t.rail.style) {
                ThemeSpec.RailStyle.PILL, ThemeSpec.RailStyle.PLATES -> true
                ThemeSpec.RailStyle.FRAME -> false
                ThemeSpec.RailStyle.BASE -> base.calm
            },
            railLabels = t.rail.labels,
            railPlates = t.rail.style == ThemeSpec.RailStyle.PLATES,
            headerCompact = t.header.compact,
            headerValues = t.header.values,
            headerHidden = t.header.hidden,
            railScale = t.rail.width.scale,
            // own cards or ground with the driver's hue followed: that hue is lifted where it wouldn't read on them
            // the driver's hue lifted where it doesn't read on the cards: an own theme reads in every hue, also the stock
            // violet on a copy of Неон (4.2:1 there, as in beta19; Неон itself keeps it)
            accentLift = !accentSet,
        )
    }

    /** [a] towards [b] by [k]: a faint grey made from the captions' colour. */
    private fun mix(a: Int, b: Int, k: Double): Int {
        fun ch(s: Int) = ((a shr s and 255) * (1 - k) + (b shr s and 255) * k + 0.5).toInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** The palette for a stored id: an own theme's, built; a built-in look's; Неон when it is neither. */
    fun palette(id: String?): Palette = ThemeStore.get(id)?.let { build(it) } ?: Palette.byId(id)

    /** A new theme starting from the look [p] (a built-in one, or an own theme: a copy of it). */
    fun startFrom(p: Palette, name: String = p.title): ThemeSpec {
        ThemeStore.get(p.id)?.let { return it.copy(id = ThemeSpec.newId(), name = ThemeSpec.cleanName("$name (копия)")) }
        return ThemeSpec(ThemeSpec.newId(), ThemeSpec.cleanName(name), p.id)
    }
}

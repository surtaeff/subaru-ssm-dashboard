package kg.forester.sg.ui

/** What the driver can change on a dial: a row of the designer («Свой дизайн») or of a card's options each. */
enum class DialPart {
    FACE, SCALE, ACCENT, GLOW, NEEDLE, RIM, TICKS, PATTERN, READOUT, MARKS, SCALE_SIZE, READING_SIZE
}

private val EVERY_PART = DialPart.entries.toSet()

/** An instrument with a drawing of its own; the others, and any with a picture under it, are the plain dial. */
private val DialStyle.drawsItself: Boolean
    get() = image == null && (lcd || meter != null || lumen != null || lens || design != null)

/**
 * The parts of this dial its drawing really goes by. The designer offered every row to every base, and on an instrument
 * that draws itself («Стрелка: тёмная» with its red rim, «Линза», the night ones…) half of them changed nothing: a tester
 * tapped «Треугольники», «Карбон», «LCD-табло» in turn. What a base doesn't have isn't offered now; with a picture under
 * it any design is the plain dial, which has them all.
 */
internal fun DialStyle.parts(): Set<DialPart> {
    // the lit digits of an LCD read-out are in the backlight's colour, also where there is no lit arc
    val lcdDigits = readout?.segments == true
    fun of(vararg p: DialPart) = p.toSet() + DialPart.READING_SIZE
    return when {
        !drawsItself -> EVERY_PART - setOfNotNull(
            // LED blocks light up to the value instead of a needle
            DialPart.NEEDLE.takeIf { segments },
            // the thin dial has no face until it is given one («Фон»)
            DialPart.RIM.takeIf { minimal }, DialPart.PATTERN.takeIf { minimal },
        )
        lcd -> of(DialPart.FACE, DialPart.SCALE, DialPart.RIM)
        meter != null -> of(DialPart.FACE, DialPart.SCALE, DialPart.NEEDLE, DialPart.RIM, DialPart.PATTERN, DialPart.READOUT, DialPart.MARKS, DialPart.SCALE_SIZE) +
            // the ring of segments is its own ticks
            setOfNotNull(DialPart.TICKS.takeIf { meter == Meter.NEEDLE }, DialPart.ACCENT.takeIf { lcdDigits })
        lumen != null -> of(DialPart.FACE, DialPart.SCALE, DialPart.ACCENT) + setOfNotNull(
            DialPart.NEEDLE.takeIf { lumen.needle },
            DialPart.RIM.takeIf { lumen.needle || lumen == Lumen.TURBINE || lumen == Lumen.OCTAGON },
        ) + (if (lumen == Lumen.HUD) emptySet<DialPart>() else setOf(DialPart.MARKS, DialPart.SCALE_SIZE))
        lens -> of(DialPart.FACE, DialPart.SCALE, DialPart.ACCENT, DialPart.RIM, DialPart.MARKS)
        else -> of(DialPart.SCALE, DialPart.READOUT) + setOfNotNull(
            // the white ring and its black middle cover the whole face
            DialPart.FACE.takeIf { design != GaugeDesign.SPORT_WHITE },
            DialPart.ACCENT.takeIf { lcdDigits || design == GaugeDesign.HUD_AMBER || design == GaugeDesign.BLUE_GLOW },
            DialPart.GLOW.takeIf { design == GaugeDesign.HUD_AMBER || design == GaugeDesign.BLUE_GLOW },
            DialPart.NEEDLE.takeIf { design != GaugeDesign.HUD_AMBER },
            // the metal bezels are drawn as metal, whatever the colour
            DialPart.RIM.takeIf { design != GaugeDesign.CHROME && design != GaugeDesign.DOUBLE && design != GaugeDesign.SPORT_WHITE },
        ) + (if (design == GaugeDesign.DOUBLE) emptySet<DialPart>() else setOf(DialPart.MARKS, DialPart.SCALE_SIZE))
    }
}

/** The design has a read-out of its own, so «Число» in «Цифры в центре» is something else than «Как в основе». */
internal fun DialStyle.ownWindow(): Boolean =
    readout != null || (image == null && (design == GaugeDesign.HUD_BLUE || design == GaugeDesign.CHROME))

/**
 * The sizes of the reading worth offering, percent of the design's. Over 100 only where a larger number has somewhere to
 * go: the instruments that give theirs all the room there is can only have it smaller.
 */
internal fun DialStyle.readingSizes(): List<Int> = when {
    drawsItself -> listOf(70, 85, 100)
    else -> listOf(80, 100, 120)
}

/** The one of [sizes] the reading has now: an old design's larger size counts as the largest its dial can show. */
internal fun DialStyle.readingNow(sizes: List<Int> = readingSizes()): Int =
    Math.round(reading * 100).coerceIn(sizes.first(), sizes.last())

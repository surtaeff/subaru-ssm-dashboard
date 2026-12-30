package kg.forester.sg.ssm

/**
 * What an owner of the very same ROM found out about it and no definition says, by the ROM's id. Each is checked against
 * that ROM's own readings before it goes in here, and an address again on the car (see [RomProbe.probe]).
 */
object RomFacts {
    /** Counts of the airflow's standard word (bytes 13 and 14) in one g/s: a hundred by the protocol. */
    const val MAF_COUNTS = 100f

    /**
     * 1904400505 (22611AG380, a Forester SF's turbo): the word is 0…250 g/s. By the protocol's hundredth two drives of
     * 2026-12-27 idled at 8.2 g/s and pulled 407 g/s, 5 g a revolution; this way 3.2, 155 and 1.9.
     */
    fun mafCounts(rom: String): Float = if (rom.uppercase() == "1904400505") 65535f / 250f else MAF_COUNTS

    /** The engine of a ROM the base doesn't know, by its unit's part number: the turbo Forester SF was only ever a 2.0, its owner says EJ205. */
    fun engine(rom: String): EngineInfo? =
        if (rom.uppercase() == "1904400505") EngineInfo("EJ20", true, "EJ205", "ROM", rom.uppercase()) else null

    /**
     * Where to look for the IAM byte besides the definitions' addresses. 80224A was read on cars with 1904400505, and by a
     * tuner of these units (2026-12-30) it holds for every turbo JECS, the twin turbo and the European ones too, but for
     * one Impreza STi's. Where something else stands there, the reading throws it out (see [RomProbe.plausible]).
     */
    fun iam(rom: String): List<Int> = if (jecsTurbo(rom)) listOf(0x80224A) else emptyList()

    /** A turbo's unit of before 2001 (the first byte under 1B; none is in the base), by the bytes [EngineId.fromRomId] goes by. */
    fun jecsTurbo(rom: String): Boolean {
        val b = rom.chunked(2).map { it.toIntOrNull(16) ?: return false }
        return rom.length == 10 && b[0] in 1 until 0x1B && b[0] !in 0x13..0x14 && b[2] in 0x40 until 0xD0 && b[4] == 5
    }

    /**
     * [defs] with the airflow (RomRaider's P12) as this ROM counts it; what is worked out of it follows. One that isn't by
     * the protocol's hundredth is left alone: it comes from the driver's own definition file, put right there already.
     */
    fun fixed(defs: List<RrParam>, rom: String): List<RrParam> {
        val counts = mafCounts(rom)
        if (counts == MAF_COUNTS) return defs
        val k = (MAF_COUNTS / counts).toDouble()
        return defs.map { p -> if (p.id != "P12" || p.expr?.eval(MAF_COUNTS.toDouble()) { _, _ -> null } != 1.0) p else p.copy(expr = p.expr?.scaled(k), conversions = p.conversions.mapValues { it.value.scaled(k) }) }
    }
}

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

    /** Where to look for the IAM byte besides the definitions' addresses. */
    fun iam(rom: String): List<Int> = if (rom.uppercase() == "1904400505") listOf(0x80224A) else emptyList()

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

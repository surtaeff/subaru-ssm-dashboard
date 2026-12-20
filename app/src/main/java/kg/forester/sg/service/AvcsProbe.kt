package kg.forester.sg.service

import kg.forester.sg.ssm.RrParam

/**
 * The AVCS values an ECU's capability bits leave out, read once to see whether it has them after all.
 *
 * «AVCS: обе стороны» reads the left intake (P49, 0x3D) and the exhausts (P83 0x118, P84 0x119) and «Ток клапанов AVCS»
 * the OCV currents (P52 0x40, P53 0x41, P87 0x11C, P88 0x11D) where the init's capability bits list them (RomRaider's
 * rule). Vlad's Legacy GT 2004 (ROM 3C04784316, A2WD012B, EJ20Y) showed only the standard angle while another logger
 * read all four cams there. Its AT sibling (3C04504316, a log of 2026-11-22) does list them (byte 14 = FE, byte 43 = FC),
 * so the bits are the likely suspect only for some revisions; where they are off or the caps answer is too short to
 * reach byte 43, those addresses are read once per run of the service and kept only with a value a camshaft or a valve
 * can have.
 *
 * Which ECUs: the A2WD family ([A2WD], every dual-AVCS EJ20X/EJ20Y Legacy and Liberty GT 2004–2006 of TD-D's SubaruDefs)
 * whatever its bits say; any other ECU only for a value its caps answer is too short to cover (no bit either way), and
 * only when it lists the right intake (P48), the one AVCS value every ECU with AVCS has.
 */
object AvcsProbe {
    /** The other cams of «обе стороны» (P48, the right intake, is the standard poll's 0x3C). */
    val SIDES = listOf("P49", "P83", "P84")

    /** The OCV currents (mA) and the cam each valve turns. */
    val CURRENTS = linkedMapOf("P52" to "P48", "P53" to "P49", "P87" to "P83", "P88" to "P84")

    /**
     * ECU ids of TD-D SubaruDefs' A2WD calibrations (tools/romraider/ecuid_to_rom_TDD_Alpha.json): JDM Legacy GT 2004
     * AT (3C0450…, A2WD000A-012A) and MT (3C0478…, A2WD001B-012B), ADM Liberty GT 2004-2005 (3C5450…, 3C5478…) and 2006
     * (4F54…, A2WD010Y/Z).
     */
    val A2WD = setOf(
        "3C04504006", "3C04504106", "3C04504216", "3C04504316",
        "3C04784106", "3C04784216", "3C04784316",
        "3C54504106", "3C54504216", "3C54504316",
        "3C54784106", "3C54784206", "3C54784216", "3C54784316",
        "4F54507016", "4F54787016",
    )

    /** The description's start for a value this ECU doesn't list but answered: «Датчики» tags it. */
    const val NOTE = "нет в списке ЭБУ, адрес проверен чтением"

    /** The most an OCV draws, mA: a 7 Ω coil on 14 V is 2 A at full duty; 0xFF (8160 mA) is a byte nothing fills. */
    const val OCV_MAX_MA = 2500f

    /** Readings in a row out of range before a probed value is let go (a byte that changed into junk). */
    const val JUNK_READS = 10

    fun family(rom: String): Boolean = rom.uppercase() in A2WD

    /**
     * What to read once for [rom]: the wanted ones ([both]: [SIDES]; [currents]: [CURRENTS]) that [listed] (what
     * RomRaider.available gave, by id) leaves out and the rules above allow, from the standard definitions [defs].
     * A current only with its cam listed or probed too.
     */
    fun candidates(rom: String, caps: ByteArray, defs: List<RrParam>, listed: Set<String>, both: Boolean, currents: Boolean): List<RrParam> {
        val family = family(rom)
        if (!family && "P48" !in listed) return emptyList()
        fun allowed(p: RrParam) = p.kind == RrParam.Kind.STD && p.addr >= 0 && p.id !in listed &&
            (family || (p.capByte >= 8 && p.capByte - 8 !in caps.indices))
        val byId = defs.filter { it.kind == RrParam.Kind.STD }.associateBy { it.id }
        val sides = if (both) SIDES.mapNotNull { byId[it] }.filter(::allowed) else emptyList()
        val camIds = listed + sides.map { it.id }
        val amps = if (currents) CURRENTS.filter { (_, cam) -> family || cam in camIds }.keys.mapNotNull { byId[it] }.filter(::allowed) else emptyList()
        return sides + amps
    }

    /** A byte a camshaft or a valve current can read: not 0x00 / 0xFF for an angle, nor out of its range. */
    fun plausible(p: RrParam, raw: Int): Boolean = when (p.id) {
        in SIDES -> raw != 0x00 && raw != 0xFF && (raw - 50f) in EngineGuard.AVCS_SANE
        in CURRENTS -> raw != 0xFF && raw * 32f <= OCV_MAX_MA
        else -> false
    }

    /**
     * Of [cands], read once in their order ([raw], one byte each), the ones to poll, marked with [NOTE]. A current only
     * where its cam is [listed] or kept here: a valve's 0 mA is a plausible byte at any address.
     */
    fun accepted(cands: List<RrParam>, raw: ByteArray, listed: Set<String>): List<RrParam> {
        val ok = cands.filterIndexed { i, p -> i < raw.size && plausible(p, raw[i].toInt() and 0xFF) }
        val cams = listed + ok.filter { it.id in SIDES }.map { it.id }
        return ok.filter { p -> p.id in SIDES || CURRENTS[p.id] in cams }.map { marked(it) }
    }

    fun marked(p: RrParam): RrParam = if (p.desc.startsWith(NOTE)) p else p.copy(desc = "$NOTE. ${p.desc}".trimEnd())

    /** A value of a probed parameter in its units out of what it can be (the decoded reading). */
    fun junk(id: String, value: Double): Boolean = when (id) {
        in SIDES -> value.isNaN() || value.toFloat() !in EngineGuard.AVCS_SANE
        in CURRENTS -> value.isNaN() || value < 0.0 || value > OCV_MAX_MA
        else -> false
    }

    /**
     * The probed parameters' readings over the poll: one out of range [JUNK_READS] times in a row is let go (the byte
     * was RAM that happened to hold a likely value at the probe).
     */
    class Junk {
        private val run = HashMap<String, Int>()

        /** The ids of [probed] to drop after these [values] (by id; one not read now counts nothing). */
        fun see(probed: Set<String>, values: Map<String, Double>): Set<String> {
            var out: MutableSet<String>? = null
            for (id in probed) {
                val v = values[id] ?: continue
                val n = if (junk(id, v)) (run[id] ?: 0) + 1 else 0
                run[id] = n
                if (n >= JUNK_READS) (out ?: HashSet<String>().also { out = it }) += id
            }
            out?.forEach { run.remove(it) }
            return out ?: emptySet()
        }

        fun clear() = run.clear()
    }
}

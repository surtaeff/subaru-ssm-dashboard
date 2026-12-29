package kg.forester.sg.ssm

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max

/**
 * Extended parameters (IAM, FBKC, FLKC, the stored A/F trims, the wider MAP…) for a ROM no definition lists: most
 * left-hand-drive EDM Legacy/Outback BL/BP, whose ECU ids no public RomRaider or SubaruDefs file has (checked 2026-12:
 * logger v370 and the TD-D fork's Alpha branch, both bundled, are the newest there are).
 *
 * A RAM layout is the code's, not the calibration's: ROMs of one software family (one CPU, one generation) keep their
 * variables at the same addresses whatever the market. So the closest known ROMs are tried as donors, and a donor's
 * addresses are believed only after reading them on this ECU, with the engine running:
 *  1. anchors: the donor's extended copies of values the ECU also gives as standard parameters (MAP, load, injector
 *     pulse, A/F correction and learning) are read in one request with the standard bytes; two of them must agree and
 *     none disagree. In the bundled definitions two ROMs whose anchors sit at the same addresses have the same
 *     IAM/FBKC/FLKC/trim addresses 97 % of the time (1192 of 1228 pairs of the same CPU).
 *  2. targets: IAM, FBKC, FLKC and the stored trims of the donors that passed are read a few times and kept only when
 *     every reading is one that parameter can have; donors that passed but disagree, with more than one plausible
 *     address left, give nothing for it.
 * Read-only: SSM A8 reads of addresses the donors' own definitions read (RAM of this CPU), never a write. What is kept
 * is marked [NOTE] and can be switched off.
 */
object RomProbe {
    /** The start of the description of a parameter found this way: [RomRaider.borrowed] knows it by this. */
    const val NOTE = "подобрано"

    /** Version of the method: a result of an older one is probed again. */
    const val VERSION = 1

    /** Distinct donors (by the addresses they would give) tried, at most: a cable of one address per request gets fewer. */
    const val DONORS = 8
    const val DONORS_SLOW = 3

    /** Addresses per request: SsmClient.MIN_SPLIT, so a refused request never makes the client shorten its regular ones. */
    const val CHUNK = 8

    const val ANCHOR_SAMPLES = 5
    const val TARGET_SAMPLES = 4

    /** An extended parameter that mirrors a standard one, and the standard bytes read with it (the RPM in each). */
    enum class Anchor(val ids: List<String>, val std: IntArray) {
        MAP(listOf("E51", "E88", "E20", "E98"), intArrayOf(EcuParams.MAP, EcuParams.RPM_H, EcuParams.RPM_L)),
        LOAD(listOf("E32", "E87", "E2", "E100", "E86", "E97"), intArrayOf(EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.MAF_H, EcuParams.MAF_L)),
        IPW(listOf("E60", "E99", "E28", "E103"), intArrayOf(EcuParams.INJ_PW, EcuParams.RPM_H, EcuParams.RPM_L)),
        AFC(listOf("E81", "E82", "E30"), intArrayOf(EcuParams.AF_CORR, EcuParams.RPM_H, EcuParams.RPM_L)),
        AFL(listOf("E48", "E83", "E17"), intArrayOf(EcuParams.AF_LEARN, EcuParams.RPM_H, EcuParams.RPM_L)),
    }

    /** What the probe is for; each a group of ids read together (the four stored trims), in the order preferred. */
    enum class Role(val groups: List<List<String>>) {
        IAM(listOf(listOf("E31"), listOf("E96"), listOf("E111"), listOf("E1"))),
        FBKC(listOf(listOf("E39"), listOf("E94"), listOf("E102"), listOf("E10"))),
        FLKC(listOf(listOf("E41"), listOf("E95"), listOf("E101"), listOf("E12"))),
        AFL1(listOf(listOf("E44", "E45", "E46", "E47"), listOf("E13", "E14", "E15", "E16"))),
        AFL2(listOf(listOf("E62", "E63", "E64", "E65"))),
    }

    /** One known ROM as a donor: its anchors and its candidates for each role. */
    class Donor(val rom: String, val anchors: Map<Anchor, RrParam>, val targets: Map<Role, List<RrParam>>)

    // ---------------------------------------------------------------- choosing donors

    private fun hex(addr: Int) = "%06X".format(addr)
    private fun hex(r: String, i: Int) = r.substring(2 * i, 2 * i + 2).toIntOrNull(16) ?: -1

    /**
     * How alike two ECU ids are, or -1 when [known] can't be a donor at all. The last byte must be the same (06 an
     * SH7055, 07 an SH7058…: the CPU and its RAM); then the first (the software generation), the engine nibble of the
     * second (EngineId.fromRomId), turbo or not, the second byte as a whole, the third.
     */
    fun similarity(unknown: String, known: String): Int {
        val a = unknown.uppercase()
        val b = known.uppercase()
        if (a.length != 10 || b.length != 10 || a == b || a.substring(8) != b.substring(8)) return -1
        if ((0 until 5).any { hex(a, it) < 0 || hex(b, it) < 0 }) return -1
        var s = if (a.take(2) == b.take(2)) 8 else max(0, 4 - abs(hex(a, 0) - hex(b, 0)))
        if (hex(a, 1) and 0xF == hex(b, 1) and 0xF) s += 2
        if ((hex(a, 2) >= 0x40) == (hex(b, 2) >= 0x40)) s += 2
        if (a.substring(2, 4) == b.substring(2, 4)) s += 2
        if (a.substring(4, 6) == b.substring(4, 6)) s += 1
        return s
    }

    /** The standard values this ECU gives (its capability bits): an anchor needs its own. */
    fun stdSupported(init: EcuInit): Set<Anchor> {
        fun has(addr: Int) = addr in EcuParams.supported(init)
        return Anchor.entries.filter { a -> a.std.all { has(it) } }.toSet()
    }

    /**
     * The donors to try for [rom], closest first: known ROMs of the same CPU with at least two anchors this ECU can check
     * and something to give, one per distinct set of addresses, at most [limit].
     */
    fun donors(rom: String, byRom: Map<String, List<RrParam>>, std: Set<Anchor>, limit: Int): List<Donor> {
        val u = rom.uppercase()
        val ranked = byRom.keys.map { it to similarity(u, it) }.filter { it.second >= 0 }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }).map { it.first }
        val out = ArrayList<Donor>()
        val seen = HashSet<String>()
        for (r in ranked) {
            if (out.size >= limit) break
            val ps = byRom[r].orEmpty().filter { it.expr != null && it.kind == RrParam.Kind.EXT && it.bit < 0 }.associateBy { it.id }
            val anchors = Anchor.entries.filter { it in std }.mapNotNull { a -> a.ids.firstNotNullOfOrNull { ps[it] }?.let { a to it } }.toMap()
            if (anchors.size < 2) continue
            val targets = Role.entries.mapNotNull { role ->
                role.groups.firstOrNull { g -> g.all { it in ps } }?.let { g -> role to g.map { ps.getValue(it) } }
            }.toMap()
            if (targets.isEmpty()) continue
            val sig = (anchors.values + targets.values.flatten()).map { "${it.id}@${it.addr}/${it.len}" }.sorted().joinToString()
            if (!seen.add(sig)) continue
            out += Donor(r, anchors, targets)
        }
        return out
    }

    // ---------------------------------------------------------------- reading

    /** The bytes of [p] in [mem] as its first conversion gives them; NaN when a byte is missing or a float is junk. */
    fun valueOf(p: RrParam, mem: Map<Int, Byte>): Double {
        val ad = p.addresses
        val b = ByteArray(ad.size) { mem[ad[it]] ?: return Double.NaN }
        val x = p.raw(b)
        // a subnormal float is not a value any ECU variable holds: bytes of something else
        if (p.storage == "float" && x != 0.0 && abs(x) < 1e-30) return Double.NaN
        return p.expr?.eval(x) { _, _ -> null } ?: Double.NaN
    }

    /** One anchor request: the standard bytes, then the extended parameter's (at most [CHUNK] addresses in all). */
    fun anchorRequest(a: Anchor, p: RrParam): IntArray = a.std + p.addresses

    /**
     * Whether the extended value agrees with the standard one read in the same request: null when the standard one says
     * too little (the engine not running, a trim near 0 %), which counts neither way.
     */
    fun agrees(a: Anchor, std: EcuSnapshot, ext: Double): Boolean? {
        val rpm = std.rpm ?: return null
        if (rpm !in 500..7500) return null
        fun near(s: Float, tol: Double) = !ext.isNaN() && abs(ext - s) <= tol
        return when (a) {
            Anchor.MAP -> std.mapKpa?.takeIf { it >= 15f }?.let { near(it, max(3.0, it * 0.04)) }
            Anchor.LOAD -> std.loadGRev?.takeIf { it >= 0.1f }?.let { near(it, max(0.08, it * 0.2)) }
            Anchor.IPW -> std.injPwMs?.takeIf { it >= 1f }?.let { near(it, max(0.35, it * 0.12)) }
            // the standard byte is 0.78 % a step; read in the same request, so only that apart
            Anchor.AFC -> std.afCorrPct?.takeIf { abs(it) >= 2f }?.let { near(it, 1.2) }
            Anchor.AFL -> std.afLearnPct?.takeIf { abs(it) >= 2f }?.let { near(it, 1.0) }
        }
    }

    /** Agreement of one anchor address over the samples: [n] that said something, [m] of them agreeing. */
    data class Tally(val n: Int, val m: Int) {
        val confirmed get() = n >= 2 && m * 4 >= n * 3
        val contradicted get() = n >= 2 && m * 2 < n
        operator fun plus(v: Boolean?) = if (v == null) this else Tally(n + 1, m + if (v) 1 else 0)
    }

    /** The key of an anchor address: donors sharing it are checked by one request. */
    fun key(a: Anchor, p: RrParam) = "${a.name}:${p.id}@${p.addr}"

    /** A donor whose anchors were checked: confirmed ones, and whether it passed (two confirmed, none contradicted). */
    fun passed(d: Donor, tallies: Map<String, Tally>): List<Anchor>? {
        val t = d.anchors.mapValues { (a, p) -> tallies[key(a, p)] ?: Tally(0, 0) }
        if (t.values.any { it.contradicted }) return null
        return t.filterValues { it.confirmed }.keys.toList().takeIf { it.size >= 2 }
    }

    /**
     * Values a role's parameter can have. [values] are the readings that came (one request may be refused), at least
     * [TARGET_SAMPLES] − 1 of them.
     */
    fun plausible(role: Role, p: RrParam, values: List<Double>): Boolean {
        if (values.size < TARGET_SAMPLES - 1 || values.any { it.isNaN() || it.isInfinite() }) return false
        val spread = values.max() - values.min()
        return when (role) {
            Role.IAM -> {
                // 16-bit E1 is raw counts, 16 the full advance; the others a multiplier
                val iam = if (p.units.lowercase().startsWith("raw")) values.map { it / 16.0 } else values
                // a step of 1/16 (1/32 on some): the IAM a ROM keeps is always on that grid, and it doesn't move in a
                // few seconds. 0 is left out on purpose: a zeroed address must not raise an IAM alarm
                iam.all { it > 0.0 && it <= 1.0 && abs(it * 32 - Math.round(it * 32)) < 1e-3 } && iam.max() - iam.min() <= 1.0 / 16 + 1e-6
            }
            // a float correction is a sum of the ROM's steps (0.3515625°, 1.40625°…: multiples of 1/128); bytes of
            // something else land on that grid about once in 30 000
            Role.FBKC, Role.FLKC -> values.all { it in -16.0..2.0 && (p.storage != "float" || abs(it * 256 - Math.round(it * 256)) < 1e-6) }
            // a stored trim is 0 or a real percentage, not the 1e-20 % a junk float's bits give
            Role.AFL1, Role.AFL2 -> values.all { it in -25.0..25.0 && (it == 0.0 || abs(it) >= 0.01) } && spread <= 1.0
        }
    }

    /** A parameter found, for the cache: an id and where this ECU keeps it. */
    data class Pick(val id: String, val addr: Int, val len: Int, val bit: Int)

    /** What the probe kept: the donors that passed, the parameters with their addresses, the anchors confirmed. */
    data class Found(val donors: List<String>, val picks: List<Pick>, val anchors: List<Anchor>)

    /**
     * The result from the anchor tallies and the targets' readings (by "id@addr", in sample order): each anchor confirmed
     * by a passed donor, and each role whose plausible candidates all point at the same addresses. Null without any role:
     * anchors alone are no finding, and kept as one they ended the probing of that ROM for good (a found entry is never
     * due again), also when the targets went unread because the ignition went off.
     */
    fun decide(donors: List<Donor>, tallies: Map<String, Tally>, readings: Map<String, List<Double>>): Found? {
        val ok = donors.mapNotNull { d -> passed(d, tallies)?.let { d to it } }
        if (ok.isEmpty()) return null
        val picks = LinkedHashMap<String, Pick>()
        val anchors = LinkedHashSet<Anchor>()
        for ((d, confirmed) in ok) for (a in confirmed) {
            if (a in anchors) continue
            anchors += a
            val p = d.anchors.getValue(a)
            picks[p.id] = Pick(p.id, p.addr, p.len, p.bit)
        }
        var roles = 0
        for (role in Role.entries) {
            val candidates = ok.mapNotNull { (d, _) -> d.targets[role] }.distinctBy { g -> g.joinToString { "${it.id}@${it.addr}" } }
            val good = candidates.filter { g -> g.all { p -> plausible(role, p, readings[readKey(p)].orEmpty()) } }
            val g = good.singleOrNull() ?: continue
            g.forEach { p -> picks[p.id] = Pick(p.id, p.addr, p.len, p.bit) }
            roles++
        }
        if (roles == 0) return null
        return Found(ok.map { it.first.rom }, picks.values.toList(), anchors.toList())
    }

    fun readKey(p: RrParam) = "${p.id}@${p.addr}"

    /**
     * How a probe ended: [found] (null: nothing kept, [why] says why), [said] false when the engine gave no anchor a say,
     * [mute] when the ECU answered 00 at every such address: it gives none of them out, trying again is no use.
     */
    class Outcome(val found: Found?, val why: String, val said: Boolean, val tallies: Map<String, Tally>, val mute: Boolean = false,
        /** What the standard IAM byte read, when it came to that. */ val extra: String = "")

    /** Zeros at this many addresses are no chance: a donor's variables are never all 0 on a running engine. */
    private const val MUTE_ADDRESSES = 8

    /**
     * The two stages over [sample], which reads a list of requests (each at most [CHUNK] addresses) in one go and gives
     * their answers (null for one refused), or null when the connection is gone; [pause] between samples.
     */
    suspend fun probe(donors: List<Donor>, sample: suspend (List<IntArray>) -> List<ByteArray?>?, iam: RrParam? = null,
        own: List<Int> = emptyList(), pause: suspend () -> Unit): Outcome? {
        val out = neighbours(donors, sample, pause) ?: return null
        if (out.found != null || !out.said || iam == null) return out
        fun fits(raw: List<Int>) = plausible(Role.IAM, iam, raw.map { v -> iam.expr?.eval(v.toDouble()) { _, _ -> null } ?: Double.NaN })
        fun told(from: List<Int>, raw: List<List<Int>>) = from.withIndex().joinToString(" ") { (i, a) -> "%06X=".format(a) + raw[i].joinToString(" ") { "%02X".format(it) } }
        // [own], from an owner of this very ROM ([RomFacts.iam]), each in a request to itself: one refused costs no other
        val ownRaw = bytes(own.map { listOf(it) }, sample, pause) ?: return null
        own.filterIndexed { i, _ -> fits(ownRaw[i]) }.singleOrNull()?.let { a ->
            return Outcome(Found(listOf(OWN_DONOR), listOf(Pick(iam.id, a, 1, -1)), emptyList()), "", true, out.tallies, extra = told(own, ownRaw))
        }
        // the last resort: the standard byte, which the ECU's init answer didn't promise, and the IAM bytes of its neighbours
        val near = donors.flatMap { d -> d.targets[Role.IAM].orEmpty().filter { it.id == iam.id && it.len == 1 }.map { it.addr to d.rom } }.distinctBy { it.first }
        val from = (listOf(STD_IAM to STD_DONOR) + near).take(CHUNK - 2)
        val raw = bytes(listOf(from.map { it.first }), sample, pause) ?: return null
        val good = from.filterIndexed { i, _ -> fits(raw[i]) }
        // a neighbour's address counts only where all the others are silent: in a memory of another layout any byte may fit
        val hit = good.firstOrNull { it.first == STD_IAM } ?: if (out.mute) good.singleOrNull() else null
        val found = hit?.let { (addr, rom) -> Found(listOf(rom), listOf(Pick(iam.id, addr, 1, -1)), emptyList()) }
        val extra = (told(own, ownRaw) + " " + told(from.map { it.first }, raw)).trim()
        return Outcome(found, if (found == null) out.why else "", true, out.tallies, out.mute && found == null, extra)
    }

    /** What the bytes at the addresses of [groups] (a request each) read on a running engine, by address in order; null: the connection is gone. */
    private suspend fun bytes(groups: List<List<Int>>, sample: suspend (List<IntArray>) -> List<ByteArray?>?, pause: suspend () -> Unit): List<List<Int>>? {
        if (groups.isEmpty()) return emptyList()
        val reqs = groups.map { intArrayOf(EcuParams.RPM_H, EcuParams.RPM_L) + it }
        val raw = groups.map { g -> g.map { ArrayList<Int>() } }
        repeat(TARGET_SAMPLES) {
            val got = sample(reqs) ?: return null
            reqs.forEachIndexed { k, req ->
                got.getOrNull(k)?.takeIf { it.size == req.size && (EcuParams.decode(req, it, 0L).rpm ?: 0) >= 500 }
                    ?.let { b -> raw[k].forEachIndexed { i, l -> l += b[2 + i].toInt() and 0xFF } }
            }
            pause()
        }
        return raw.flatten()
    }

    /** IAM's own byte of the protocol (RomRaider's P90, x/16): old ECUs' init answers are too short to have its bit. */
    const val STD_IAM = 0xF9
    /** Stands for a donor where that byte gave the IAM. */
    const val STD_DONOR = "0000F9"
    /** Stands for a donor where an owner of the same ROM gave the address ([RomFacts.iam]). */
    const val OWN_DONOR = "owner"

    private suspend fun neighbours(donors: List<Donor>, sample: suspend (List<IntArray>) -> List<ByteArray?>?, pause: suspend () -> Unit): Outcome? {
        // 1. the anchors, each address once whatever the number of donors sharing it
        val anchors = LinkedHashMap<String, Pair<Anchor, RrParam>>()
        donors.forEach { d -> d.anchors.forEach { (a, p) -> anchors.getOrPut(key(a, p)) { a to p } } }
        val keys = anchors.keys.toList()
        val reqs = anchors.values.map { (a, p) -> anchorRequest(a, p) }
        val tallies = HashMap<String, Tally>()
        val silent = HashSet<Int>()
        var spoke = false
        repeat(ANCHOR_SAMPLES) {
            val got = sample(reqs) ?: return null
            keys.forEachIndexed { k, key ->
                val raw = got.getOrNull(k)?.takeIf { it.size == reqs[k].size } ?: return@forEachIndexed
                val (a, p) = anchors.getValue(key)
                val std = EcuParams.decode(reqs[k], raw, 0L)
                val ext = valueOf(p, memory(listOf(reqs[k]), listOf(raw)))
                for (j in a.std.size until raw.size) if (raw[j].toInt() == 0) silent += reqs[k][j] else spoke = true
                tallies[key] = (tallies[key] ?: Tally(0, 0)) + agrees(a, std, ext)
            }
            pause()
        }
        val passed = donors.filter { passed(it, tallies) != null }
        if (passed.isEmpty()) {
            val said = tallies.values.any { it.n >= 2 }
            if (said && !spoke && silent.size >= MUTE_ADDRESSES) return Outcome(null,
                "блок отвечает нулями на все известные приложению адреса IAM, FBKC и FLKC. Откаты приложение считает по общей поправке", true, tallies, mute = true)
            return Outcome(null, if (said) "ни одна из ${donors.size} похожих прошивок не совпала с этим ЭБУ" else "", said, tallies)
        }
        // 2. what the donors that passed give, a few times
        val targets = passed.flatMap { d -> d.targets.values.flatten() }.distinctBy { readKey(it) }
        val treqs = targetRequests(targets)
        val readings = HashMap<String, MutableList<Double>>()
        var answered = 0
        repeat(TARGET_SAMPLES) {
            val got = sample(treqs) ?: return null
            if (got.any { it != null }) answered++
            val m = memory(treqs, got)
            for (p in targets) if (p.addresses.all { it in m }) readings.getOrPut(readKey(p)) { ArrayList() } += valueOf(p, m)
            pause()
        }
        // the ECU stopped answering before the targets were read (the ignition off, another tester on the line): nothing
        // decided and no try counted, as with the engine stopped; the next connection probes again
        if (answered < TARGET_SAMPLES - 1) return Outcome(null, "", false, tallies)
        val found = decide(donors, tallies, readings)
        return Outcome(found, if (found == null) "похожие прошивки не дали правдоподобных значений" else "", true, tallies)
    }

    /** The bytes of answered requests by address. */
    fun memory(reqs: List<IntArray>, got: List<ByteArray?>): Map<Int, Byte> {
        val m = HashMap<Int, Byte>()
        reqs.forEachIndexed { k, r -> got.getOrNull(k)?.takeIf { it.size == r.size }?.let { raw -> r.forEachIndexed { j, a -> m[a] = raw[j] } } }
        return m
    }

    /** What [f] gives, in words, for Настройки: the roles found, then the anchors confirmed. */
    fun labels(f: Found): List<String> {
        val ids = f.picks.map { it.id }.toSet()
        val roles = Role.entries.filter { r -> r.groups.any { g -> g.all { it in ids } } }.map {
            when (it) {
                Role.IAM -> "IAM"; Role.FBKC -> "FBKC"; Role.FLKC -> "FLKC"
                Role.AFL1 -> "топливное обучение A–D"; Role.AFL2 -> "топливное обучение #2"
            }
        }
        return roles + f.anchors.map {
            when (it) {
                Anchor.MAP -> "давление во впуске"; Anchor.LOAD -> "нагрузка"; Anchor.IPW -> "время впрыска"
                Anchor.AFC -> "коррекция A/F"; Anchor.AFL -> "обучение A/F текущее"
            }
        }
    }

    /** The target addresses of the passed donors, in requests of at most [CHUNK] (a parameter never split). */
    fun targetRequests(params: List<RrParam>): List<IntArray> {
        val out = ArrayList<IntArray>()
        var cur = ArrayList<Int>()
        for (p in params.distinctBy { readKey(it) }) {
            val a = p.addresses.toList()
            if (cur.size + a.size > CHUNK && cur.isNotEmpty()) { out += cur.toIntArray(); cur = ArrayList() }
            cur.addAll(a)
        }
        if (cur.isNotEmpty()) out += cur.toIntArray()
        return out
    }

    // ---------------------------------------------------------------- the cache (Settings.romProbe)

    /** One ROM's entry: what was found (or why not), when, and whether the driver switched it off. */
    data class Entry(val found: Found?, val why: String, val timeMs: Long, val off: Boolean = false, val tries: Int = 1, val version: Int = VERSION,
        /** How the anchors came out ([tallied]), for the log; empty: from before beta38. */
        val seen: String = "",
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("v", version); put("t", timeMs); put("tries", tries)
            if (seen.isNotEmpty()) put("seen", seen)
            if (off) put("off", true)
            if (why.isNotEmpty()) put("why", why)
            found?.let { f ->
                put("donors", JSONArray(f.donors))
                put("anchors", JSONArray(f.anchors.map { it.name }))
                put("p", JSONArray(f.picks.map { JSONArray(listOf(it.id, it.addr, it.len, it.bit)) }))
            }
        }

        companion object {
            fun fromJson(o: JSONObject): Entry? = runCatching {
                val found = o.optJSONArray("p")?.let { a ->
                    Found(
                        o.optJSONArray("donors").strings(),
                        List(a.length()) { i -> a.getJSONArray(i).let { x -> Pick(x.getString(0), x.getInt(1), x.getInt(2), x.getInt(3)) } },
                        o.optJSONArray("anchors").strings().mapNotNull { n -> Anchor.entries.firstOrNull { it.name == n } },
                    )
                }
                Entry(found, o.optString("why"), o.getLong("t"), o.optBoolean("off"), o.optInt("tries", 1), o.optInt("v", 0), o.optString("seen"))
            }.getOrNull()

            private fun JSONArray?.strings() = if (this == null) emptyList() else List(length()) { getString(it) }
        }
    }

    fun parse(json: String): Map<String, Entry> = runCatching {
        val o = JSONObject(json)
        o.keys().asSequence().mapNotNull { k -> o.optJSONObject(k)?.let(Entry::fromJson)?.let { k.uppercase() to it } }.toMap()
    }.getOrDefault(emptyMap())

    fun format(m: Map<String, Entry>): String = JSONObject().also { o -> m.forEach { (k, v) -> o.put(k, v.toJson()) } }.toString()

    /** Probe again: never found and not yet tried [RETRIES] times a week apart, or found by an older method. */
    fun due(e: Entry?, nowMs: Long): Boolean = when {
        e == null || e.version != VERSION -> true
        e.found != null -> false
        e.tries >= RETRIES -> false
        else -> nowMs < e.timeMs || nowMs - e.timeMs >= RETRY_MS
    }

    /** Ended with nothing before its figures were kept: made once more, so that a log can say what didn't match. */
    fun unseen(e: Entry?): Boolean = e != null && e.found == null && e.seen.isEmpty()

    /** Ended with nothing before [own], the addresses owners gave, were known: made once more. */
    fun untried(e: Entry?, own: List<Int>): Boolean = e != null && e.found == null && own.any { "%06X=".format(it) !in e.seen }

    fun tallied(t: Map<String, Tally>): String = t.entries.joinToString(" ") { "${it.key}=${it.value.m}/${it.value.n}" }.ifEmpty { "-" }

    /** An earlier search's result in one line of the log: without it a log didn't say why a car has no IAM. */
    fun told(e: Entry): String {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(e.timeMs))
        val f = e.found ?: return "nothing on $day, try ${e.tries} of $RETRIES: ${e.why}; anchors ${e.seen.ifEmpty { "not kept" }}"
        return "donors ${f.donors.joinToString(" ")}, ${picked(f)}, found $day" + if (e.off) ", switched off" else ""
    }

    fun picked(f: Found): String = f.picks.joinToString(" ") { p -> "${p.id}@%06X".format(p.addr) }

    const val RETRIES = 3
    const val RETRY_MS = 7L * 24 * 3600_000L

    /** The parameters [e] gives, from [template] (any ROM's definition of the same id: name, formula). */
    fun params(e: Entry?, template: (String) -> RrParam?): List<RrParam> {
        val f = e?.found ?: return emptyList()
        if (e.off || e.version != VERSION) return emptyList()
        val donor = f.donors.firstOrNull().orEmpty()
        return f.picks.mapNotNull { pk ->
            template(pk.id)?.let { t ->
                t.copy(addr = pk.addr, len = pk.len, bit = pk.bit, more = emptyList(),
                    desc = if (donor == OWN_DONOR) "$NOTE: адрес ${hex(pk.addr)} сообщил владелец такого же блока, чтением на этом ЭБУ он проверен. Сверьте значение с другой программой. " + t.desc
                        else if (donor == STD_DONOR) "$NOTE: стандартный адрес $STD_DONOR, блок о нём не сообщает, но отвечает. Сверьте значение с другой программой. " + t.desc
                        else "$NOTE по ROM $donor: адрес проверен чтением на этом ЭБУ, в определениях его нет. " + t.desc)
            }
        }
    }
}

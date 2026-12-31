package kg.forester.sg.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.composables.icons.lucide.*
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kg.forester.sg.data.LinkState
import kg.forester.sg.data.Repo
import kg.forester.sg.service.CodeJournal
import kg.forester.sg.service.EcuLink
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.SsmClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** One SSM2 trouble code: a bit in the "current" (tmp) and "memorized" (mem) status bytes. */
data class DtcDef(val code: String, val desc: String, val tmpAddr: Int, val memAddr: Int, val bit: Int, val descRu: String = "")

data class DtcHit(val def: DtcDef, val current: Boolean, val memorized: Boolean)

object DtcRepo {
    private val cache = HashMap<String, List<DtcDef>>()

    /** Reads a big JSON the first time: off the main thread. */
    fun load(ctx: Context, asset: String): List<DtcDef> = synchronized(cache) { cache.getOrPut(asset) {
        val text = runCatching { ctx.assets.open(asset).bufferedReader().readText() }.getOrNull() ?: "[]"
        val arr = JSONArray(text)
        val out = ArrayList<DtcDef>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out += DtcDef(
                code = o.getString("code"),
                desc = o.optString("desc"),
                tmpAddr = o.getString("tmp").removePrefix("0x").toInt(16),
                memAddr = o.getString("mem").removePrefix("0x").toInt(16),
                bit = o.getInt("bit"),
                descRu = o.optString("ru").also { kg.forester.sg.data.I18n.learn(it, o.optString("desc")) },
            )
        }
        out
    } }

    @Volatile private var hints: Map<String, String>? = null

    /**
     * What to check first for [code] (assets/dtc_hints.json): Subaru specifics from the service manuals, TSBs and
     * forums, otherwise plain OBD-II logic. 2-digit codes mean different things on the engine and the
     * transmission unit, so the key is the unit too: "ECU" for P-codes, "ECU2" / "TCU" for the 2-digit ones.
     */
    fun hint(ctx: Context, code: String, tcu: Boolean, twoDigit: Boolean): String? {
        val m = hints ?: synchronized(this) {
            hints ?: runCatching {
                val a = org.json.JSONObject(ctx.assets.open("dtc_hints.json").bufferedReader().readText()).getJSONArray("hints")
                (0 until a.length()).associate { i -> a.getJSONObject(i).let { "${it.getString("unit")}/${it.getString("code")}" to it.getString("ru") } }
            }.getOrDefault(emptyMap()).also { hints = it }
        }
        val unit = if (!twoDigit) "ECU" else if (tcu) "TCU" else "ECU2"
        // a removed catalyst («Доработки машины») explains its own codes
        return if (unit == "ECU") Repo.settings.carMods.dtcHint(code, m["$unit/$code"]) else m["$unit/$code"]
    }

    /** A code of the transmission: SAE gives it P07xx–P09xx, and Subaru's own ones are P17xx and P18xx. */
    fun ofGearbox(code: String): Boolean = code.length > 2 && code[0] == 'P' && (code[1] == '0' && code[2] in '7'..'9' || code[1] == '1' && code[2] in '7'..'8')

    /** What the transmission's side shows of [hits], the codes of a unit that runs the engine too: its own, and the bits nobody knows. */
    fun gearboxSide(hits: List<DtcHit>): List<DtcHit> = hits.filter { ofGearbox(it.def.code) || it.def.code == "???" }

    /** Where a side of the screen reads and clears: the transmission has an address of its own unless the engine unit runs it ([shared]). */
    fun unitAt(gearboxSide: Boolean, shared: Boolean): Int = if (gearboxSide && !shared) SsmClient.TCU else SsmClient.ECU

    /** Every OBD-II-style code (engine and transmission share it); also the descriptions for plain OBD-II. */
    fun ecuDefs(ctx: Context) = load(ctx, "ssm_dtc.json")

    /**
     * The codes [init]'s unit keeps, picked like FreeSSM (SSMFlagbyteDefinitionsInterface::setupDiagnosticCodes),
     * the same way for the engine and the transmission: flag byte 37 bit 7 = Subaru 2-digit codes at 0x8E–0x97 /
     * 0xA4–0xAD; otherwise OBD-II codes, each block only when its flag bit says the unit has it. Reading a block
     * the unit does not have returns ordinary RAM: codes "in memory" with the check engine lamp off that never clear.
     */
    fun defs(ctx: Context, init: EcuInit): List<DtcDef> =
        if (init.supports(37, 7)) load(ctx, "ssm_dtc_2digit.json")
        else ecuDefs(ctx).filter { d -> obdBlockFlags(d.tmpAddr).any { (b, bit) -> init.supports(b, bit) } }

    /** Flag bits (in [EcuInit.supports] numbering) that enable the OBD-II code block holding [tmp]. */
    private fun obdBlockFlags(tmp: Int): List<Pair<Int, Int>> = when (tmp) {
        in 0x8E..0xAD -> listOf(37 to 4, 37 to 6)
        in 0xF0..0xF3 -> listOf(36 to 0)
        in 0x123..0x12A -> listOf(47 to 7)
        in 0x150..0x154 -> listOf(47 to 6)
        in 0x160..0x164 -> listOf(47 to 5)
        in 0x174..0x17A -> listOf(47 to 4)
        in 0x1C1..0x1C6, in 0x20A..0x20D -> listOf(58 to 6)
        in 0x263..0x267 -> listOf(58 to 5)
        // blocks only RomRaider lists (0x2A6–0x2A9, 0x2B6): newest CAN ECUs, assumed to come with the 0x263 block
        else -> listOf(58 to 5)
    }

    /**
     * Reads every status byte the table refers to (in chunks) and returns the set bits. A set bit no definition
     * explains is shown as "???" with its address, like FreeSSM does: better a question than a silent miss.
     */
    suspend fun read(defs: List<DtcDef>, dest: Int): List<DtcHit>? {
        if (defs.isEmpty()) return emptyList()
        val addrs = (defs.map { it.tmpAddr } + defs.map { it.memAddr }).distinct().sorted()
        val values = HashMap<Int, Int>()
        for (chunk in addrs.chunked(30)) {
            val raw = EcuLink.use { it.read(chunk.toIntArray(), dest) } ?: return null
            chunk.forEachIndexed { i, a -> values[a] = raw[i].toInt() and 0xFF }
        }
        // 0xFF = address not implemented by this unit (returns junk), ignore it
        fun bits(a: Int) = values[a]?.takeIf { it != 0xFF } ?: 0
        val known = defs.mapNotNull { def ->
            val cur = bits(def.tmpAddr) shr def.bit and 1 == 1
            val mem = bits(def.memAddr) shr def.bit and 1 == 1
            if (cur || mem) DtcHit(def, cur, mem) else null
        }
        val defined = defs.flatMap { listOf(it.tmpAddr to it.bit, it.memAddr to it.bit) }.toSet()
        val pairs = defs.map { it.tmpAddr to it.memAddr }.distinct()
        val unknown = pairs.filter { it.first != 0xA2 }.flatMap { (tmp, mem) -> // 0xA2/0xC2: bits FreeSSM ignores
            (0..7).mapNotNull { bit ->
                val cur = bits(tmp) shr bit and 1 == 1 && (tmp to bit) !in defined
                val stored = bits(mem) shr bit and 1 == 1 && (mem to bit) !in defined
                if (!cur && !stored) null
                else DtcHit(DtcDef("???", "Unknown code: 0x%02X/0x%02X bit %d".format(tmp, mem, bit), tmp, mem, bit,
                    "Код без описания в таблице: 0x%02X/0x%02X, бит %d".format(tmp, mem, bit)), cur, stored)
            }
        }
        return known + unknown
    }

    @Volatile private var generic: kg.forester.sg.ssm.GenericDtc? = null

    /** The standard codes' descriptions (assets/obd_dtc_ru.json), read once. */
    fun generic(ctx: Context): kg.forester.sg.ssm.GenericDtc = generic ?: synchronized(this) {
        generic ?: kg.forester.sg.ssm.GenericDtc(
            runCatching { ctx.assets.open("obd_dtc_ru.json").bufferedReader().use { it.readText() } }.getOrDefault("{}"),
        ).also { generic = it }
    }

    /** The make by the VIN the ECU gave (null when there is none or the tables don't know it). */
    fun make(ctx: Context): kg.forester.sg.data.Brand? = Repo.vin.value?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { kg.forester.sg.data.Brands.get(ctx).makeFromVin(it) }.getOrNull() }

    /**
     * A description for a standard OBD-II code: Subaru's table first for a Subaru, then the standard (SAE J2012) one;
     * a make's own code (P1xxx…) says whose it is instead of a guess. Subaru's table also fills a standard code the
     * standard table lacks: the standard codes mean the same on every make.
     */
    fun obdDef(ctx: Context, code: String, make: kg.forester.sg.data.Brand?): DtcDef {
        val ssm = ecuDefs(ctx).associate { it.code to (it.desc to it.descRu) }
        val subaru = make?.slug == kg.forester.sg.data.Brands.SUBARU
        val t = generic(ctx).describe(code, if (subaru) ssm else null, make?.name)
        if (!t.known && !kg.forester.sg.ssm.GenericDtc.isManufacturer(code)) ssm[code]?.let { (en, ru) -> return DtcDef(code, en, 0, 0, 0, ru) }
        kg.forester.sg.data.I18n.learn(t.ru, t.en)
        return DtcDef(code, t.en, 0, 0, 0, t.ru)
    }

    /**
     * Standard OBD-II codes (when the car is read without SSM): stored ones count as current and memorized,
     * pending ones as current only. Whether the pending ones were read at all is in [obdPendingMissed].
     */
    suspend fun readObd(ctx: Context): List<DtcHit>? {
        val (stored, pending) = withObd { it.readDtcs() } ?: return null
        obdPendingMissed = pending == null
        val make = make(ctx)
        return stored.map { DtcHit(obdDef(ctx, it, make), current = true, memorized = true) } +
            (pending.orEmpty() - stored.toSet()).map { DtcHit(obdDef(ctx, it, make), current = true, memorized = false) }
    }

    /** The last [readObd] got the stored codes and no answer about the pending ones. */
    @Volatile var obdPendingMissed = false
        private set

    /** What a read of [n] codes says when nothing is known of the pending ones: never a clean "no codes". */
    internal fun partStatus(n: Int): String = if (n == 0) STORED_NONE else "Найдено: $n. Ожидающие коды блок не отдал"

    internal const val STORED_NONE = "Записанных кодов нет. Ожидающие коды блок не отдал"

    /** What else OBD-II tells about the codes: readiness, the freeze frame of the first stored code, the unit's ids. */
    data class ObdDiag(
        val readiness: kg.forester.sg.ssm.ObdPids.Readiness?,
        val freeze: kg.forester.sg.ssm.Obd2.FreezeFrame?,
        val info: kg.forester.sg.ssm.Obd2.VehicleInfo?,
    )

    suspend fun readObdDiag(): ObdDiag? {
        val r = withObd { it.readiness() }
        val f = withObd { it.freezeFrame() }
        val i = withObd { it.vehicleInfo() }
        i?.let { kg.forester.sg.ssm.Obd2.ecuLine(it.ecuName, it.calIds.firstOrNull()) }?.let { Repo.obdEcu.value = it }
        return if (r == null && f == null && i == null) null else ObdDiag(r, f, i)
    }

    /** Mode 06: slow on the K-line (a request per test), so only on a tap. */
    suspend fun readObdTests(): List<kg.forester.sg.ssm.ObdPids.TestResult>? = withObd { it.testResults() }

    /** The last read by hand of a unit: «Ошибки» forgets its list when the unit is switched, the report («Отчёт») needs both. */
    data class LastRead(val ms: Long, val hits: List<DtcHit>, val car: String, val demo: Boolean, val diag: ObdDiag? = null, val partly: Boolean = false)

    @Volatile var lastEngine: LastRead? = null
        private set
    @Volatile var lastGearbox: LastRead? = null
        private set

    /** [partly]: an OBD-II unit gave its stored codes and no answer about the pending ones. */
    fun note(tcu: Boolean, hits: List<DtcHit>, demo: Boolean, diag: ObdDiag? = null, partly: Boolean = false) {
        val r = LastRead(System.currentTimeMillis(), hits, kg.forester.sg.service.CodeJournal.car(), demo, diag, partly)
        if (tcu) lastGearbox = r else lastEngine = r
    }

    /** Cleared since: what was read says nothing any more. */
    fun forget(tcu: Boolean) { if (tcu) lastGearbox = null else lastEngine = null }

    suspend fun clearObd(): Boolean = withObd { it.clearDtcs() } == true

    /** The codes of a pre-1999 unit, and the bits among them the app has no code for ([kg.forester.sg.ssm.Ssm1Codes]). */
    class OldRead(val hits: List<DtcHit>, val strange: List<String>)

    /** The line over the list of a pre-1999 unit's codes. With an unknown bit set «no codes» would not be true. */
    internal fun foundText(r: OldRead): String = when {
        r.hits.isNotEmpty() -> "Найдено: ${r.hits.size}"
        r.strange.isNotEmpty() -> "Есть признак ошибки, но её номер приложению неизвестен"
        else -> "Ошибок нет"
    }

    /** The code bytes of a pre-1999 unit alone, read over SSM1. Null when the link is gone or the unit doesn't keep its codes there. */
    suspend fun readSsm1(ctx: Context): OldRead? {
        val m = Repo.ssm1.value ?: return null
        val bytes = HashMap<Int, Int?>()
        for (a in kg.forester.sg.ssm.Ssm1Codes.addresses(m.rom)) bytes[a] = withSsm1 { it.readByte(a) } ?: return null
        return ssm1Codes(ctx, m.rom, bytes)
    }

    /** The codes in [bytes] of a unit's memory, null when it has none known. */
    fun ssm1Codes(ctx: Context, rom: kg.forester.sg.ssm.SsmP1Defs.Rom, bytes: Map<Int, Int?>): OldRead? {
        val found = kg.forester.sg.ssm.Ssm1Codes.of(kg.forester.sg.ssm.SsmP1Defs.base(ctx), rom, bytes) ?: return null
        val ru = load(ctx, "ssm_dtc_2digit.json").associate { it.code to it.descRu }
        return OldRead(found.map { DtcHit(DtcDef(it.code, it.en, it.cur, it.mem, it.bit, if (it.plain) ru[it.code].orEmpty() else ""), it.now, it.stored) },
            kg.forester.sg.ssm.Ssm1Codes.strange(rom, bytes))
    }

    /** A map of the memory of a unit whose code addresses are not known, or not sure, to the log ([kg.forester.sg.ssm.Ssm1Map]). */
    class Survey(
        val changes: List<kg.forester.sg.ssm.Ssm1Map.Change>?, val romId: String = "", val lines: List<String> = emptyList(), val ms: Long = 0L,
        val bytes: Map<Int, Int?> = emptyMap(),
    )

    /** The last map taken, for the report. */
    @Volatile var lastSurvey: Survey? = null
        private set

    suspend fun surveySsm1(progress: (Int) -> Unit): Survey? {
        val m = Repo.ssm1.value ?: return null
        val page = kg.forester.sg.ssm.Ssm1Map.page(m.rom.mbs.values)
        val map = kg.forester.sg.ssm.Ssm1Map.take(page, progress) { addrs -> withSsm1 { c -> addrs.map { c.readByte(it) } } } ?: return null
        kg.forester.sg.ssm.SsmTrace.log("SSM1 map of ${m.romId}, engine ${Repo.live.value.rpm ?: 0} rpm", keep = true)
        val lines = kg.forester.sg.ssm.Ssm1Map.lines(map)
        lines.forEach { kg.forester.sg.ssm.SsmTrace.log("SSM1 map $it", keep = true) }
        val changes = kg.forester.sg.ssm.Ssm1Map.compare(m.romId, map, m.rom.mbs.values.toSet())
        if (changes != null) kg.forester.sg.ssm.SsmTrace.log("SSM1 map changed: " + changes.joinToString("; ") { it.text() }.ifEmpty { "nothing" }, keep = true)
        return Survey(changes, m.romId, lines, System.currentTimeMillis(), map).also { lastSurvey = it }
    }

    private suspend fun <T> withSsm1(block: (kg.forester.sg.ssm.SsmP1Client) -> T): T? = EcuLink.mutex.withLock {
        val c = EcuLink.ssm1 ?: return@withLock null
        runCatching { block(c) }.getOrNull()
    }

    private suspend fun <T> withObd(block: (kg.forester.sg.ssm.Obd2) -> T): T? = EcuLink.mutex.withLock {
        val o = EcuLink.obd ?: return@withLock null
        runCatching { block(o) }.getOrNull()
    }

    /**
     * The codes set now, by the "current" bytes of [defs] only, for the check-engine icon and the journal: half of what a
     * read by hand asks. Without the bits the unit's [rom] is known to set for nothing ([kg.forester.sg.data.FalseCodes]).
     * Null with no answer.
     * [between] two requests: the needles read on (EcuService, while the stream hasn't started yet).
     */
    suspend fun readCurrent(defs: List<DtcDef>, dest: Int, rom: String?, between: suspend () -> Unit = {}): List<DtcDef>? {
        if (defs.isEmpty()) return emptyList()
        val values = HashMap<Int, Int>()
        for (chunk in currentAddrs(defs).chunked(30)) {
            if (values.isNotEmpty()) between()
            val raw = EcuLink.use { it.read(chunk.toIntArray(), dest) } ?: return null
            chunk.forEachIndexed { i, a -> values[a] = raw[i].toInt() and 0xFF }
        }
        return currentOf(defs, values, dest, rom)
    }

    /** The "current" bytes of [defs], each once. */
    fun currentAddrs(defs: List<DtcDef>): List<Int> = defs.map { it.tmpAddr }.distinct().sorted()

    /** The codes of [defs] set in [values] (its "current" bytes by address), see [readCurrent]. */
    fun currentOf(defs: List<DtcDef>, values: Map<Int, Int>, dest: Int, rom: String?): List<DtcDef> {
        val set = kg.forester.sg.service.currentCodeKeys(defs.map { it.tmpAddr to it.bit }, values)
        return defs.distinctBy { it.tmpAddr to it.bit }
            .filter { (it.tmpAddr to it.bit) in set && !kg.forester.sg.data.FalseCodes.known(rom, dest == SsmClient.TCU, it.tmpAddr, it.bit) }
    }

    /**
     * SSM2 "clear memory" (FreeSSM's level 1): write 0x40 to 0x000060; the unit echoes the byte it took. It clears the
     * codes and the adjustments, on the engine unit its learned values too; the transmission's learned shift values go
     * only with level 2 (see TcuReset). The codes are gone only after the ignition has been off for a few seconds
     * (FreeSSM asks for the same).
     */
    suspend fun clear(dest: Int): Boolean =
        EcuLink.use { it.write(kg.forester.sg.ssm.TcuReset.ADDR, kg.forester.sg.ssm.TcuReset.CLEAR_MEMORY, dest) } == kg.forester.sg.ssm.TcuReset.CLEAR_MEMORY
}

/**
 * The code table's columns, for its head and its rows alike: the code, what it means, set right now (OBD-II: stored), kept
 * in memory (OBD-II: pending). The last two hold «В памяти» and «Записан» on one line on a small screen.
 */
internal val DtcColumns = listOf(0.6f, 2.1f, 0.65f, 0.65f)

@Composable
fun DtcScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val link by Repo.link.collectAsState()
    val ecuInit by Repo.ecuInit.collectAsState()
    val tcuInit by Repo.tcuInit.collectAsState()
    val obdMode by Repo.obdMode.collectAsState()
    val ssm1 by Repo.ssm1.collectAsState()
    // opened from «АКПП» → «Сброс адаптаций»: the transmission's side straight away (uxfix #18)
    var unitTcu by remember { mutableStateOf(DtcRequest.take()) }
    // another make: no Subaru transmission unit to ask, no SSM ids to show
    val other by kg.forester.sg.data.CarKind.other.collectAsState()
    if ((obdMode || other || ssm1 != null) && unitTcu) unitTcu = false
    // no transmission unit of its own: its side reads the engine's and shows the gearbox's codes among them
    val oneUnit by Repo.tcuShared.collectAsState()
    val shared = unitTcu && oneUnit
    val init = if (unitTcu && !shared) tcuInit else ecuInit
    val dest = DtcRepo.unitAt(unitTcu, shared)
    fun tableOf() = init?.let { DtcRepo.defs(ctx, it) } ?: emptyList()
    val defs by androidx.compose.runtime.produceState(emptyList<DtcDef>(), init, unitTcu) { value = withContext(Dispatchers.IO) { tableOf() } }
    // the hints' JSON once, before a list of codes wants it line by line
    var hintsRead by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { DtcRepo.hint(ctx, "", false, false) }
        hintsRead = true
    }
    var hits by remember { mutableStateOf<List<DtcHit>?>(null) }
    var status by remember { mutableStateOf("Нажмите «Прочитать ошибки»") }
    var busy by remember { mutableStateOf(false) }
    // what differs from the memory map before, null: no map, or the first one
    var mapChanges by remember { mutableStateOf<List<String>?>(null) }
    // a map was just taken: the journal that has it is sent from here, the way to it in the settings was not found
    var mapTaken by remember { mutableStateOf(false) }
    // bits among an old unit's codes that the table has nothing for
    var strange by remember { mutableStateOf<List<String>>(emptyList()) }
    var confirmClear by remember { mutableStateOf(false) }
    // the demo as it was when «Сбросить ошибки» was pressed: a demo that ends under the dialog sends nothing to the car
    // that just came on line (wip/uxfix review)
    var clearInDemo by remember { mutableStateOf(false) }
    // the demo's made-up codes must not stay on the screen as the car's, nor the car's in the demo
    val demoNow by Repo.demoOn.collectAsState()
    var codesOfDemo by remember { mutableStateOf(demoNow) }
    if (codesOfDemo != demoNow) {
        codesOfDemo = demoNow
        hits = null
        status = "Нажмите «Прочитать ошибки»"
    }
    var diag by remember { mutableStateOf<DtcRepo.ObdDiag?>(null) }
    var tests by remember { mutableStateOf<List<kg.forester.sg.ssm.ObdPids.TestResult>?>(null) }
    var testsStatus by remember { mutableStateOf("") }
    var journal by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf(false) }
    if (journal) CodeJournalSheet { journal = false }
    if (report) DiagReportSheet { report = false }

    fun readNow() {
        // the demo (uxfix #24): its own made-up codes, nothing asked of a unit
        if (Repo.demoOn.value) {
            val r = DtcDemo.hits(unitTcu)
            hits = r
            DtcRepo.note(unitTcu, r, demo = true)
            status = DtcDemo.status(r)
            return
        }
        // a sports ECU keeps its codes to its own software: say how many it reports, nothing to read here
        if (kg.forester.sg.data.CanEcu.active) {
            val n = kg.forester.sg.data.CanEcu.values()["${kg.forester.sg.data.CanEcu.PREFIX}FAULTS"]?.toInt()
            // the code itself only when the tuner put Link's «Fault Code» into a stream and it is set up as an own value
            val code = kg.forester.sg.data.CanEcu.role("fault")?.toInt()?.takeIf { it > 0 }
            hits = emptyList()
            status = when {
                code != null -> "ЭБУ Link: код ошибки $code (что он значит, смотрите в PCLink или справке Link)" + (n?.takeIf { it > 1 }?.let { ". Всего ошибок: $it" } ?: "")
                n == null -> "ЭБУ Link: число ошибок в этом потоке не передаётся, коды читаются в PCLink"
                n == 0 -> "ЭБУ Link: ошибок нет"
                else -> "ЭБУ Link: ошибок $n. Сами коды Link в поток для дашбордов не кладёт: добавьте в свой поток параметр Fault Code " +
                    "и заведите его в «Своих значениях из CAN» с ролью «Код ошибки Link», или смотрите их в PCLink"
            }
            return
        }
        // a pre-1999 unit nobody has published the code addresses of: a map of its memory instead, to find them by. One
        // whose codes were found that way gives both, on a stopped engine: the numbers not seen on a car yet need the map
        val old = Repo.ssm1.value
        val running = (Repo.live.value.rpm ?: 0) > 0
        if (old != null && (old.rom.dc.isEmpty() || (old.rom.seen != null && !running))) {
            mapChanges = null; mapTaken = false; strange = emptyList()
            if (running) {
                status = "Адреса кодов ошибок этого старого ЭБУ (SSM1) пока неизвестны. Чтобы их найти, приложение снимает карту его памяти, " +
                    "но только на стоящем моторе: заглушите его, оставьте зажигание включённым и нажмите ещё раз"
                return
            }
            busy = true; status = "Снимаю карту памяти…"
            scope.launch {
                val r = withContext(Dispatchers.IO) { DtcRepo.surveySsm1 { p -> status = "Снимаю карту памяти: $p%" } }
                val read = r?.let { withContext(Dispatchers.IO) { DtcRepo.ssm1Codes(ctx, old.rom, it.bytes) } }
                hits = read?.hits; strange = read?.strange.orEmpty()
                if (read != null) withContext(Dispatchers.IO) { DtcRepo.note(false, read.hits, demo = false); CodeJournal.readByHand(false, read.hits) }
                mapChanges = r?.changes?.map { it.text() }; mapTaken = r != null
                status = if (r == null) "Не удалось прочитать (нет связи с ЭБУ)"
                else if (read != null) DtcRepo.foundText(read)
                else "Адреса кодов ошибок этого старого ЭБУ (SSM1) пока неизвестны, поэтому снята карта его памяти. Она в журнале: отправьте его " +
                    "кнопкой ниже, по карте коды найдутся. Сейчас их можно прочитать по миганию лампы Check Engine (кнопка «Без сканера»)"
                busy = false
            }
            return
        }
        // a pre-1999 unit over SSM1: its own code bytes (FreeSSM), the two-digit codes
        if (old != null) {
            busy = true; status = "Чтение…"; mapChanges = null; mapTaken = false
            scope.launch {
                val r = withContext(Dispatchers.IO) { DtcRepo.readSsm1(ctx) }
                hits = r?.hits; strange = r?.strange.orEmpty()
                if (r != null) withContext(Dispatchers.IO) { DtcRepo.note(false, r.hits, demo = false); CodeJournal.readByHand(false, r.hits) }
                status = when {
                    r == null -> "Не удалось прочитать (нет связи с ЭБУ)"
                    else -> DtcRepo.foundText(r)
                }
                busy = false
            }
            return
        }
        // two-digit codes don't say whose they are
        if (shared && !obdMode && init?.supports(37, 7) == true) {
            hits = null
            status = "Коды двигателя и коробки у этого блока общие, двузначные: читайте их на стороне двигателя"
            return
        }
        busy = true; status = "Чтение…"
        val side = unitTcu
        val tcu = dest == SsmClient.TCU
        scope.launch {
            // the table may not have come yet when the button is pressed
            val defs = withContext(Dispatchers.IO) { tableOf() }
            val r = withContext(Dispatchers.IO) { if (obdMode) DtcRepo.readObd(ctx) else DtcRepo.read(defs, dest) }
            // the other unit picked while this one was read: its codes are not to stand under that name
            val shown = if (shared && r != null) DtcRepo.gearboxSide(r) else r
            if (unitTcu == side) hits = shown
            // no second look right after: that was another ECU+TCU read in a row on the same wire (the next
            // regular one comes within 5 min); after clearing codes it still asks
            // readiness, freeze frame and the unit's ids come along on OBD-II
            if (obdMode && r != null) diag = withContext(Dispatchers.IO) { DtcRepo.readObdDiag() }
            if (r != null && (obdMode || defs.isNotEmpty())) withContext(Dispatchers.IO) {
                // no answer about the pending codes: what the journal has is not gone, it just was not read
                val partly = obdMode && DtcRepo.obdPendingMissed
                DtcRepo.note(tcu, r, demo = false, diag = if (obdMode) diag else null, partly = partly)
                if (!partly) CodeJournal.readByHand(tcu, r)
            }
            busy = false
            if (unitTcu == side) status = when {
                r == null -> if (tcu) "Блок АКПП не ответил на чтение ошибок" else "Не удалось прочитать (нет связи с ЭБУ)"
                !obdMode && init == null -> if (tcu) "Блок АКПП не ответил" else "Нет связи с ЭБУ"
                !obdMode && defs.isEmpty() -> "Блок не сообщает, где хранит коды ошибок"
                obdMode && DtcRepo.obdPendingMissed -> DtcRepo.partStatus(r.size)
                shared && shown!!.isEmpty() && r.isNotEmpty() -> GEARBOX_CLEAN
                r.isEmpty() -> "Ошибок нет"
                else -> "Найдено: ${shown!!.size}"
            }
        }
    }

    // the transmission's column has the adaptation reset under its codes: scrolls on a lower screen than the engine's
    // and the adjustments below, on a unit that lists them: once seen they keep their room, as a layout changed when the
    // ignition goes off would close the window of the reset
    var adjusts by remember { mutableStateOf(false) }
    if (unitTcu && !adjusts && init?.let { kg.forester.sg.ssm.TcuReset.adjustments(it).isNotEmpty() } == true) adjusts = true
    ScrollWhenLow(if (!unitTcu) 500.dp else if (adjusts) 834.dp else 704.dp) {
    Row(Modifier.fillMaxSize()) {
        Panel(Modifier.width(if (LocalCar.current.small) 390.dp else 320.dp).fillMaxHeight()) {
            var manual by remember { mutableStateOf(false) }
            PanelTitle(Lucide.TriangleAlert, "Коды ошибок") {
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(C.CardHi).clickable { manual = true }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) { T("Без сканера", 11.sp, C.Sub) }
            }
            if (manual) InfoTexts.byKey["dtc.manual"]?.let { InfoDialog("Коды без сканера", it) { manual = false } }
            Spacer(Modifier.height(10.dp))
            if (!obdMode && !other && ssm1 == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Двигатель", !unitTcu, { unitTcu = false; hits = null; status = "Нажмите «Прочитать ошибки»" }, modifier = Modifier.weight(1f))
                Chip(kg.forester.sg.data.I18n.pick("АКПП", "Gearbox"), unitTcu, {
                    if (!obdMode) { unitTcu = true; hits = null; status = "Нажмите «Прочитать ошибки»" }
                }, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            T("Связь: " + if (link == LinkState.CONNECTED) "есть" else "нет", 14.sp, if (link == LinkState.CONNECTED) C.Green else C.Orange)
            val old = ssm1
            if (old != null) {
                T("Старый ЭБУ (SSM1): ${old.rom.name}", 13.sp, C.Sub)
                T("ROM ID: ${old.romId}", 13.sp, C.Sub)
            } else if (!other || init != null) {
                T("SSM ID: ${init?.ssmId ?: "—"}", 13.sp, C.Sub)
                T("ROM ID: ${init?.romId ?: "—"}", 13.sp, C.Sub)
            }
            init?.let { i -> kg.forester.sg.ssm.EcuIds.car(ctx, i.romId)?.let { T(it, 13.sp, C.Sub) } }
            val vin by Repo.vin.collectAsState()
            if (!unitTcu && vin.isNotEmpty()) T("VIN: $vin", 13.sp, C.Sub)
            // an empty line of the same height until the tables have said
            val vinMake by androidx.compose.runtime.produceState<String?>(if (vin.isNotEmpty()) "" else null, vin) {
                value = withContext(Dispatchers.IO) { DtcRepo.make(ctx)?.name }
            }
            if (obdMode) vinMake?.let { T(if (it.isEmpty()) " " else "Марка по VIN: $it", 13.sp, C.Sub) }
            if (obdMode) T("Режим OBD-II: стандартные коды, АКПП недоступна", 13.sp, C.Sub)
            else if (init != null) T(
                (if (init!!.supports(37, 7)) "Коды Subaru (2-значные)" else "Коды OBD-II") + ", в таблице: ${if (shared) defs.count { DtcRepo.ofGearbox(it.code) } else defs.size}", 13.sp, C.Sub,
            )
            Spacer(Modifier.height(20.dp))
            ActionButton("Прочитать ошибки", !busy) { readNow() }
            Spacer(Modifier.height(10.dp))
            // a Link's codes are cleared in PCLink: the Subaru clear command means nothing to it
            // the old units' clear is a write into their memory: not done here until it is checked on a car
            ActionButton("Сбросить ошибки", !busy && !kg.forester.sg.data.CanEcu.active && ssm1 == null, danger = true) { clearInDemo = Repo.demoOn.value; confirmClear = true }
            if (ssm1 != null) {
                Spacer(Modifier.height(6.dp))
                T("У старых ЭБУ (SSM1) сброс отсюда пока не делается. Обычно коды стирают, отключив минусовую клемму АКБ " +
                    "на пару минут (сбросятся и адаптации)", 11.sp, C.Sub)
            }
            Spacer(Modifier.height(16.dp))
            T(status, 14.sp)
            mapChanges?.let { c ->
                Spacer(Modifier.height(6.dp))
                T(if (c.isEmpty()) "С прошлой карты ничего не изменилось" else "С прошлой карты изменилось: ${c.take(8).joinToString("; ")}", 12.sp, C.Sub)
            }
            ssm1?.rom?.seen?.takeIf { hits != null }?.let { seen ->
                Spacer(Modifier.height(6.dp))
                if (strange.isNotEmpty()) {
                    T("Среди кодов есть и признаки, которых нет в таблице: ${strange.joinToString("; ")}. Отправьте журнал, по нему их можно добавить", 12.sp, C.Orange)
                    Spacer(Modifier.height(6.dp))
                }
                T("Где этот блок хранит коды, нашли на живой машине. Проверено: ${seen.joinToString(", ")}. Остальные номера взяты с похожих блоков Subaru: " +
                    "сверьте их с миганием лампы Check Engine (кнопка «Без сканера») и напишите, если не сойдётся", 12.sp, C.Sub)
            }
            if (mapTaken) { Spacer(Modifier.height(8.dp)); LogSendButton() }
            if (unitTcu) {
                val tcu by Repo.tcu.collectAsState()
                val tcuStatus by Repo.tcuStatus.collectAsState()
                // a blinking lamp is read lit one time and dark the next: its line stays for a while after the last lit one
                val lit = tcu?.atfLamp == true || tcu?.diagLamp == true
                var lamp by remember { mutableStateOf(false) }
                androidx.compose.runtime.LaunchedEffect(lit) { if (!lit) kotlinx.coroutines.delay(60_000); lamp = lit }
                if (tcuInit == null && tcuStatus.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    T(tcuStatus, 12.sp, if (shared) C.Sub else C.Orange)
                }
                if (lit || lamp) {
                    Spacer(Modifier.height(8.dp))
                    T("Лампа AT OIL TEMP горит. Горит постоянно — перегрев ATF. Мигает после пуска (16 вспышек) — блок " +
                        "АКПП записал неисправность: прочитайте ошибки здесь.", 12.sp, C.Orange)
                }
                if (tcu?.fwdFuse == true) {
                    Spacer(Modifier.height(8.dp))
                    T("В держатель FWD вставлен предохранитель: блок АКПП отключил задний мост, на приборке горит лампа FWD. " +
                        "Это режим, а не неисправность, кода ошибки в памяти не будет.", 12.sp, C.Orange)
                }
                // FreeSSM's «Clear Memory 2», kept apart from the codes' own clear above
                TcuResetSection()
                // FreeSSM's «Adjustments»: the line pressure and the rest, on a unit that lists them
                TcuAdjustSection()
            }
            Spacer(Modifier.weight(1f))
            if (unitTcu && !shared) T("Сброс ошибок АКПП стирает коды и поправки (Adjustments), адаптации переключений, как и в FreeSSM, " +
                "сбрасываются отдельно. После сброса выключите зажигание на 5–10 с.", 11.sp, C.Sub)
            else T("Сброс стирает и адаптации ЭБУ (топливные коррекции, обучение детонации и холостого хода). После сброса выключите зажигание на 5–10 с.", 11.sp, C.Sub)
        }
        Spacer(Modifier.width(12.dp))
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                Chip("Журнал", false, { journal = true }, Lucide.History)
                Chip("Отчёт", false, { report = true }, Lucide.FileText)
            }
            Spacer(Modifier.height(8.dp))
            // no codes (not read yet, or none found): a plain message in the middle instead of a table header over
            // an empty panel
            val none = hits.isNullOrEmpty()
            if (none && !obdMode) {
                DtcEmpty(read = hits != null, busy = busy, status = status, modifier = Modifier.fillMaxSize())
                return@Panel
            }
            // OBD-II says "stored" (mode 03) and "pending" (mode 07), not whether the fault is there right now
            if (!none) HeaderRow(if (obdMode) listOf("Код", "Описание", "Найден", "Записан") else listOf("Код", "Описание", "Текущая", "В памяти"),
                DtcColumns)
            LazyColumn {
                if (none) item { DtcEmpty(read = hits != null, busy = busy, status = status, modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp)) }
                items(hits ?: emptyList()) { h ->
                    // set on this ROM for nothing: shown, for the unit does say it, but not as a fault
                    val idle = h.current && kg.forester.sg.data.FalseCodes.known(init?.romId ?: CodeJournal.car(), dest == SsmClient.TCU, h.def.tmpAddr, h.def.bit)
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        T(h.def.code, 15.sp, if (idle) C.Sub else C.Orange, FontWeight.Bold, Modifier.weight(DtcColumns[0]))
                        Column(Modifier.weight(DtcColumns[1]).padding(end = 8.dp)) {
                            T(h.def.descRu.ifBlank { h.def.desc }, 14.sp)
                            if (h.def.descRu.isNotBlank() && !kg.forester.sg.data.I18n.english) T(h.def.desc, 11.sp, C.Sub)
                            if (idle) T("На этой прошивке ЭБУ этот признак ставится и у исправных машин", 13.sp, C.Green)
                            val twoDigit = !h.def.code.startsWith("P") && !h.def.code.startsWith("U") && !h.def.code.startsWith("C") && !h.def.code.startsWith("B")
                            if (hintsRead && !idle) DtcRepo.hint(ctx, h.def.code, unitTcu, twoDigit)?.let { T("Что проверить: $it", 12.sp, C.Text) }
                            // the transmission unit's codes are Subaru's own: no standard details for them
                            if (dest == SsmClient.ECU && !twoDigit) ObdexDetails(h.def.code)
                            if (obdMode && !h.memorized) T("Ожидает подтверждения: ЭБУ заметил сбой, но ещё не записал его как ошибку", 12.sp, C.Sub)
                        }
                        T(if (h.current) "да" else "—", 14.sp, if (h.current && !idle) C.Red else C.Sub, modifier = Modifier.weight(DtcColumns[2]))
                        T(if (h.memorized) "да" else "—", 14.sp, modifier = Modifier.weight(DtcColumns[3]))
                    }
                }
                if (obdMode) {
                    diag?.let { d -> item { ObdDiagView(d) } }
                    item {
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            T("Результаты бортовых тестов (режим 06)", 15.sp, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Chip("Прочитать", false, {
                                testsStatus = "Чтение…"
                                scope.launch {
                                    val t = withContext(Dispatchers.IO) { DtcRepo.readObdTests() }
                                    tests = t
                                    testsStatus = if (t == null) "Блок не отдаёт результаты тестов" else ""
                                }
                            })
                        }
                        if (testsStatus.isNotEmpty()) T(testsStatus, 12.sp, C.Sub)
                    }
                    items(tests ?: emptyList()) { t ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            T(t.name, 12.sp, modifier = Modifier.weight(2.2f), maxLines = 2)
                            T(t.value, 12.sp, C.Text, FontWeight.SemiBold, Modifier.weight(0.9f), maxLines = 1)
                            T("${t.min} … ${t.max}", 11.sp, C.Sub, modifier = Modifier.weight(1.3f), maxLines = 1)
                            T(when (t.pass) { true -> "норма"; false -> "не прошёл"; null -> "—" }, 12.sp,
                                if (t.pass == false) C.Red else C.Green, modifier = Modifier.weight(0.7f))
                        }
                    }
                }
            }
        }
    }
    }

    if (confirmClear) {
        CarAlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Сбросить ошибки?") },
            text = {
                Text(
                    // FreeSSM's level 1 on the transmission: codes and adjustments, the learned values stay (ClearMemoryDlg)
                    if (shared) "Коробкой управляет блок двигателя: вместе с её кодами он сотрёт и свои, и адаптации (топливные коррекции, " +
                        "обучение холостого хода). Первые километры двигатель может работать чуть иначе, пока ЭБУ заново обучится."
                    else if (unitTcu) "Блок АКПП сотрёт коды ошибок и вернёт к заводским поправки (Adjustments в FreeSSM), если их меняли. " +
                        "Адаптации переключений, по FreeSSM и инструкции Subaru, стирает только «Clear Memory 2»: кнопка «Сбросить адаптации АКПП»."
                    else "ЭБУ сотрёт коды ошибок и сбросит адаптации (топливные коррекции, обучение холостого хода). Первые километры двигатель может работать чуть иначе, пока ЭБУ заново обучится."
                )
            },
            confirmButton = {
                TextButton({
                    confirmClear = false
                    // the demo forgets its own codes: nothing is sent to a car (uxfix #24)
                    when (DtcDemo.clearAction(clearInDemo, Repo.demoOn.value)) {
                        DtcDemo.Clear.DEMO -> { DtcDemo.clear(unitTcu); DtcRepo.forget(unitTcu); hits = null; status = DtcDemo.CLEARED; return@TextButton }
                        DtcDemo.Clear.NONE -> { hits = null; status = DtcDemo.ENDED; return@TextButton }
                        DtcDemo.Clear.CAR -> Unit
                    }
                    busy = true; status = "Сброс…"
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { if (obdMode) DtcRepo.clearObd() else DtcRepo.clear(dest) }
                        if (ok && !obdMode && dest == SsmClient.ECU) kg.forester.sg.service.RulesHost.ecuCleared(ctx)
                        if (ok) withContext(Dispatchers.IO) { DtcRepo.forget(dest == SsmClient.TCU); CodeJournal.cleared(dest == SsmClient.TCU) }
                        hits = null
                        kg.forester.sg.service.CodeWatch.ask()
                        status = if (ok) "Блок принял команду. Теперь выключите зажигание минимум на 5–10 секунд, включите снова, " +
                            "дождитесь связи и прочитайте ошибки: до этого коды могут ещё показываться." else "Блок не подтвердил сброс"
                        busy = false
                    }
                }) { Text("Сбросить", color = C.Red) }
            },
            dismissButton = { TextButton({ confirmClear = false }) { Text("Отмена", color = C.Text) } },
        )
    }
}

/** The unit that runs both keeps codes, and none of them is the gearbox's. */
private const val GEARBOX_CLEAN = "У коробки ошибок нет"

/** The code table's place while it has no codes: not read yet ([read] false), reading, or read and clean. */
@Composable
private fun DtcEmpty(read: Boolean, busy: Boolean, status: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        // green only for a unit that answered and has no codes; no link or a Link ECU says why in the line below
        val clean = read && !busy && status.endsWith("ошибок нет", ignoreCase = true)
        Icon(
            if (clean) Lucide.CircleCheck else Lucide.ScanSearch, null,
            tint = if (clean) C.Green else C.Sub, modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(14.dp))
        T(
            when {
                busy -> "Чтение…"
                clean -> "Ошибок нет"
                read && status == DtcRepo.STORED_NONE -> "Прочитано не всё"
                read -> "Коды не получены"
                else -> "Коды ещё не прочитаны"
            },
            20.sp, weight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        T(
            when {
                busy -> "Спрашиваем блок, это несколько секунд"
                status == GEARBOX_CLEAN -> "Блок двигателя хранит и коды коробки, сейчас их нет. Двигательные коды есть: они на стороне двигателя"
                clean -> "Блок не хранит ни одного кода ошибки"
                read || !status.startsWith("Нажмите") -> status
                else -> "Нажмите «Прочитать ошибки» слева: найденные коды появятся здесь, с описанием и подсказкой, что проверить"
            },
            15.sp, C.Sub, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.widthIn(max = 460.dp),
        )
    }
}

/** OBD-II readiness (MIL, monitors), the freeze frame of the first stored code and what the engine unit says about itself. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ObdDiagView(d: DtcRepo.ObdDiag) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        d.readiness?.let { r ->
            T("Готовность систем самодиагностики", 15.sp, weight = FontWeight.SemiBold)
            T((if (r.mil) "«Чек» горит" else "«Чек» не горит") + ", кодов в памяти: ${r.dtcCount}" +
                if (r.notReady == 0) ", все тесты пройдены" else ", не готово: ${r.notReady}", 13.sp, if (r.mil) C.Orange else C.Sub)
            if (r.notReady > 0) T("Не готово бывает после сброса ошибок или отключения аккумулятора: тесты проходят сами за несколько " +
                "поездок разного характера (холодный пуск, трасса, холостой ход). Техосмотр с неготовыми системами могут не принять", 11.sp, C.Sub)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                r.monitors.forEach { m ->
                    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(C.CardHi).padding(horizontal = 8.dp, vertical = 4.dp)) {
                        T((if (m.ready) "✓ " else "… ") + m.name, 12.sp, if (m.ready) C.Green else C.Orange)
                    }
                }
            }
        }
        d.freeze?.let { f ->
            Spacer(Modifier.height(12.dp))
            T("Стоп-кадр" + (f.dtc?.let { " (код $it)" } ?: ""), 15.sp, weight = FontWeight.SemiBold)
            if (f.dtc == null) T("ЭБУ не сохранил стоп-кадр", 12.sp, C.Sub)
            else T("Что показывали датчики в момент, когда записался код", 11.sp, C.Sub)
            f.values.forEach { (n, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    T(n, 12.sp, C.Sub, modifier = Modifier.weight(2f), maxLines = 1)
                    T(v, 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                }
            }
        }
        d.info?.let { i ->
            if (i.calIds.isEmpty() && i.cvns.isEmpty() && i.ecuName == null) return@let
            Spacer(Modifier.height(12.dp))
            T("Блок управления двигателем", 15.sp, weight = FontWeight.SemiBold)
            i.ecuName?.let { T("Название: $it", 12.sp, C.Sub) }
            if (i.calIds.isNotEmpty()) T("Калибровка (CALID): ${i.calIds.joinToString(", ")}", 12.sp, C.Sub)
            if (i.cvns.isNotEmpty()) T("Контрольная сумма (CVN): ${i.cvns.joinToString(", ")}", 12.sp, C.Sub)
        }
    }
}

/**
 * The line under «Селектор» on «АКПП» that leads to the adaptations' reset on «Ошибки» → «АКПП» (uxfix #18), named as
 * the section there, «Адаптации АКПП» («Сброс адаптаций» lost its last letters in a third of the screen).
 */
internal const val TCU_RESET_LINK = "Адаптации"

/** «Ошибки» opened on the transmission's side, asked for from another screen (uxfix #18). */
internal object DtcRequest {
    @Volatile private var tcu = false

    /** The transmission's side asked for: once, the next «Ошибки» takes it. */
    fun take(): Boolean = tcu.also { tcu = false }

    fun openTcu() {
        tcu = true
        Repo.openScreen.value = System.nanoTime() to "Dtc"
    }

    /** Only where «Ошибки» has the «АКПП» side: a Subaru over SSM2 with an automatic, not OBD-II, another make or SSM1. */
    fun offered(obd: Boolean, other: Boolean, ssm1: Boolean, gearbox: String): Boolean = !obd && !other && !ssm1 && gearbox != "mt"
}

/**
 * «Ошибки» in the demo (uxfix #24): two made-up engine codes, one current (pending) and one in memory (stored), from
 * the Subaru table, so the list, its hints and «Сбросить ошибки» can be tried with no car. The transmission has none.
 * «Сбросить ошибки» forgets them until the demo is started again; nothing is ever sent to a unit.
 */
internal object DtcDemo {
    const val CLEARED = "Демо: коды стёрты, в машину ничего не отправлялось. Прочитайте ошибки снова"
    const val ENDED = "Демо закончилось, пока был открыт вопрос: в машину ничего не отправлено. Прочитайте ошибки снова"

    enum class Clear { DEMO, NONE, CAR }

    /**
     * What «Сбросить» does, by the demo when «Сбросить ошибки» was pressed ([atPress]) and now: the car is cleared only
     * when neither was the demo (wip/uxfix review).
     */
    fun clearAction(atPress: Boolean, now: Boolean): Clear = when {
        now -> Clear.DEMO
        atPress -> Clear.NONE
        else -> Clear.CAR
    }

    private val ENGINE = listOf(
        DtcHit(DtcDef("P0171", "SYSTEM TOO LEAN", 0xA0, 0xC0, 6, "Слишком бедная смесь"), current = true, memorized = false),
        DtcHit(DtcDef("P0420", "CAT EFFICIENCY BELOW THRESHOLD", 0xA0, 0xC0, 0, "Эффективность катализатора ниже порога"), current = false, memorized = true),
    )

    @Volatile private var cleared = false

    fun hits(tcu: Boolean): List<DtcHit> = if (tcu || cleared) emptyList() else ENGINE

    fun status(hits: List<DtcHit>): String = if (hits.isEmpty()) "Демо: ошибок нет" else "Демо: найдено ${hits.size}, коды выдуманы"

    fun clear(tcu: Boolean) { if (!tcu) cleared = true }

    /** The demo started again: its codes are back. */
    fun reset() { cleared = false }
}

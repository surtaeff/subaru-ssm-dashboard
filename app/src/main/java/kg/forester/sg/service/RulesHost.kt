package kg.forester.sg.service

import android.content.Context
import kg.forester.sg.data.Repo
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/** The [Analyzer] in the app: its memory in the preferences, its findings through [Alerts], the last idle sample. */
object RulesHost {
    /** The last half minute of warm idle (for «Проверка»), restored at start. */
    val idle = MutableStateFlow<IdleSample?>(null)
    /** Earlier idle samples, oldest first, one per half hour at most: the trend (a MAF getting dirty, a leak growing). */
    val idleHistory = MutableStateFlow<List<IdleSample>>(emptyList())
    /** The knock map, the spool trend, the last pull, the gears: «Мониторинг → Откаты и наддув». */
    val diag = MutableStateFlow(DiagState())
    /** The ECU's A/F reading is a constant 14.7 (no sensor): the AFR card says «нет ШДК» instead. */
    val noWideband = MutableStateFlow(false)

    /** What the idle measurement waits for, while «Проверка» is open ([watchIdle]); null = no sample from the engine yet. */
    val idleCheck = MutableStateFlow<IdleCheck?>(null)

    /** «Проверка» opened or closed. */
    fun watchIdle(on: Boolean) {
        idleWatched = on
        analyzer?.checkOpen = on
        if (!on) idleCheck.value = null
    }

    @Volatile private var idleWatched = false

    private var litresFor: Pair<String?, Float?>? = null
    private var profileFor: Pair<String, kg.forester.sg.ssm.EngineProfile>? = null

    /** The displacement [displacement] found for the connected ROM, for places without a Context (gauges, the log); null before it ran. */
    fun displacementNow(): Float? = litresFor?.takeIf { it.first == romNow() }?.second

    /** What the cached answers stand for: the ROM connected and the size the driver gave for one that tells none. */
    private fun romNow(): String =
        "${Repo.ecuInit.value?.romId ?: Repo.ssm1.value?.romId} ${runCatching { Repo.settings.engineLitres }.getOrDefault(0f)}"

    /** Engine displacement by what the ECU says (EJ20 2.0, EJ25 2.5…), null when the size isn't known; cached per ROM. */
    fun displacement(ctx: Context): Float? {
        val rom = romNow()
        litresFor?.let { (r, l) -> if (r == rom) return l }
        val family = runCatching { kg.forester.sg.ssm.EngineId.detect(ctx).family }.getOrDefault("EJ")
        val l = litresOf(family)
        litresFor = rom to l
        return l
    }

    /** Litres of an engine family (EJ20 2.0, EJ25 2.5…), null for one of no single size ("EJ", "FB"). */
    fun litresOf(family: String): Float? =
        when (family) { "EJ20", "FA20" -> 2.0f; "EJ22" -> 2.2f; "EJ25" -> 2.5f; "EZ30" -> 3.0f; "EG33" -> 3.3f; "EZ36" -> 3.6f; else -> null }

    /**
     * What is normal for this engine, by what the ECU says; cached per ROM and for whatever else detect goes by (boost
     * seen, a sports ECU, the demo). Another make never gets a Subaru's numbers, not even the last connected one's.
     */
    fun profile(ctx: Context): kg.forester.sg.ssm.EngineProfile {
        val other = kg.forester.sg.data.CarKind.other.value
        val state = "${romNow()} ${Repo.guard.value.turboCar} $other ${kg.forester.sg.data.CanEcu.active} ${Repo.settings.demo} ${kg.forester.sg.data.IdleOwn.chosen.value.hashCode()}"
        profileFor?.let { (s, p) -> if (s == state) return p }
        val engine = if (other) null else runCatching { kg.forester.sg.ssm.EngineId.detect(ctx) }.getOrNull()
        val p = engine?.let { e -> runCatching { kg.forester.sg.ssm.EngineProfiles.of(e) }.getOrNull() } ?: kg.forester.sg.ssm.EngineProfiles.GENERIC
        avcsIdle = IdleRef.avcs(engine)
        profileFor = state to p
        Repo.engineProfile.value = p
        return p
    }

    /** Where this engine's intake cams may stand at a warm idle (see [IdleRef.avcs]), found with [profile]. */
    @Volatile var avcsIdle: ClosedFloatingPointRange<Float> = IdleRef.avcs(null)
        private set

    /** IAM at the start of the last drive before [timeMs], from the guard's IAM log. */
    private fun iamLogBefore(timeMs: Long): Float? = runCatching {
        val a = org.json.JSONArray(Repo.settings.iamLog)
        (0 until a.length()).map { a.getJSONObject(it) }.lastOrNull { it.getLong("t") < timeMs }?.getDouble("v")?.toFloat()
    }.getOrNull()

    private fun toJson(s: IdleSample): JSONObject {
        val v = JSONObject(); s.values.forEach { (k, x) -> v.put(k, x.toDouble()) }
        return JSONObject().put("t", s.timeMs).put("v", v)
    }

    private fun fromJson(o: JSONObject): IdleSample {
        val v = o.getJSONObject("v")
        return IdleSample(o.getLong("t"), v.keys().asSequence().associateWith { v.getDouble(it).toFloat() })
    }

    /** A new sample: the latest one replaces a sample of the same half hour, the list keeps the last 40. */
    internal fun addToHistory(list: List<IdleSample>, s: IdleSample, sameStopMs: Long = 30 * 60_000L): List<IdleSample> {
        val last = list.lastOrNull()
        val kept = if (last != null && s.timeMs - last.timeMs < sameStopMs) list.dropLast(1) else list
        return (kept + s).takeLast(40)
    }

    /** What the review of a written log is told about the car: the one connected last, as the live rules have it. */
    fun logCar(ctx: Context): LogReview.Car {
        val other = kg.forester.sg.data.CarKind.other.value
        val thermostat = Repo.settings.carMods.thermostat
        val store = Store(ctx)
        return LogReview.Car(if (other) CoolLimits.other(store.coolantUsual, store.coolantDrives) else CoolLimits.EJ, other,
            kg.forester.sg.ssm.Fuel.current().kind == kg.forester.sg.ssm.FuelSpec.Kind.DIESEL,
            Warmup.rulesWarmC(thermostat).toFloat(), Warmup.stuckOpenC(thermostat))
    }

    private class Store(ctx: Context) : RuleStore {
        private val p = ctx.applicationContext.getSharedPreferences("analyzer", Context.MODE_PRIVATE)
        override var lastRunMs: Long
            get() = p.getLong("lastRun", 0L)
            set(v) = p.edit().putLong("lastRun", v).apply()
        override var lastIam: Float
            get() = p.getFloat("lastIam", Float.NaN)
            set(v) = p.edit().putFloat("lastIam", v).apply()
        override var iamResetMs: Long
            // "iamReset" of the builds up to 1.0-beta25 was set on a guess and is not read any more
            get() = p.getLong("iamResetSure", 0L)
            set(v) = p.edit().putLong("iamResetSure", v).apply()
        override var ecuClearedMs: Long
            get() = p.getLong("ecuCleared", 0L)
            set(v) = p.edit().putLong("ecuCleared", v).apply()
        override var boostBase: Float
            get() = p.getFloat("boostBase", 0f)
            set(v) = p.edit().putFloat("boostBase", v).apply()
        override var boostNorm: String
            get() = p.getString("boostNorm", "")!!
            set(v) = p.edit().putString("boostNorm", v).apply()
        override var lastAfLearn: Float
            get() = p.getFloat("lastAfLearn", Float.NaN)
            set(v) = p.edit().putFloat("lastAfLearn", v).apply()
        override var ambientC: Float
            get() = p.getFloat("ambientC", 0f)
            set(v) = p.edit().putFloat("ambientC", v).apply()
        override var ambientMs: Long
            get() = p.getLong("ambientMs", 0L)
            set(v) = p.edit().putLong("ambientMs", v).apply()
        override var gears: String
            get() = p.getString("gears", "")!!
            set(v) = p.edit().putString("gears", v).apply()
        override var spool: String
            get() = p.getString("spool", "")!!
            set(v) = p.edit().putString("spool", v).apply()
        // the all-time knock map: a few KB, saved at most every half minute (see Analyzer.commit)
        override var knockMap: String
            get() = p.getString("knockMap", "")!!
            set(v) = p.edit().putString("knockMap", v).apply()
        /** Once after the update: the grid got rows above 2.4 g/rev and noise at a deep vacuum went out of it ([kg.forester.sg.data.KnockMap.spread]). */
        fun spreadKnock(lines: () -> List<String>) {
            val s = knockMap
            if (!kg.forester.sg.data.KnockMap.toSpread(s)) return
            val pulls = runCatching { kg.forester.sg.data.KnockFile.pulls(lines(), faint = true) }.getOrDefault(emptyList())
            knockMap = kg.forester.sg.data.KnockMap.fromJson(s).spread(pulls).toJson()
        }
        override var spikeDrives: Int
            get() = p.getInt("spikeDrives", 0)
            set(v) = p.edit().putInt("spikeDrives", v).apply()
        override var spikeLastMs: Long
            get() = p.getLong("spikeLastMs", 0L)
            set(v) = p.edit().putLong("spikeLastMs", v).apply()
        /** Another VIN starts over: a car on OBD-II is not told apart by [forgetCar]. */
        private fun ownCoolant() {
            val vin = Repo.settings.lastVin
            val was = p.getString("coolantCar", "")!!
            if (vin.isEmpty() || vin == was) return
            p.edit().apply { if (was.isNotEmpty()) { remove("coolantUsual"); remove("coolantDrives") } }.putString("coolantCar", vin).apply()
        }
        override var coolantUsual: Float
            get() { ownCoolant(); return p.getFloat("coolantUsual", 0f) }
            set(v) = p.edit().putFloat("coolantUsual", v).apply()
        override var coolantDrives: Int
            get() { ownCoolant(); return p.getInt("coolantDrives", 0) }
            set(v) = p.edit().putInt("coolantDrives", v).apply()
        // petrol: the rules about a refill are about the petrol tank (a gas one is not «заправка» to them)
        override fun lastRefillMs(): Long? = runCatching { Repo.db.refills(gas = false).maxOfOrNull { it.timeMs } }.getOrNull()
        override fun iamBefore(timeMs: Long) = iamLogBefore(timeMs)
    }

    /** The idle history lives in a file of its own: the rules' small values are saved every minute, this ~16 KB is not. */
    private fun histPrefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("idle_history", Context.MODE_PRIVATE)

    /** This car's own idle samples from storage, dropping whatever the demo showed. */
    fun restore(ctx: Context) {
        val h = histPrefs(ctx)
        idle.value = runCatching { fromJson(JSONObject(h.getString("idle", null) ?: return@runCatching null)) }.getOrNull()
        idleHistory.value = runCatching {
            val a = org.json.JSONArray(h.getString("idleHist", "[]"))
            List(a.length()) { fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    /** Another car on the cable: its own IAM, usual boost and idle history, nothing from the last one. */
    fun forgetCar(ctx: Context) {
        ctx.applicationContext.getSharedPreferences("analyzer", Context.MODE_PRIVATE).edit()
            .remove("lastIam").remove("iamReset").remove("iamResetSure").remove("ecuCleared").remove("boostBase").remove("lastRun").remove("lastAfLearn")
            .remove("gears").remove("spool").putString("knockMap", kg.forester.sg.data.KnockMap(System.currentTimeMillis()).toJson()).remove("spikeDrives").remove("spikeLastMs")
            .remove("coolantUsual").remove("coolantDrives").remove("coolantCar").apply()
        histPrefs(ctx).edit().clear().apply()
        idle.value = null
        idleHistory.value = emptyList()
        diag.value = DiagState()
        litresFor = null
        profileFor = null
    }

    /** «Сбросить ошибки» on the engine unit went through: it forgets what it learned, the IAM starts over (see [Analyzer]). */
    fun ecuCleared(ctx: Context) {
        ctx.applicationContext.getSharedPreferences("analyzer", Context.MODE_PRIVATE).edit().putLong("ecuCleared", System.currentTimeMillis()).apply()
    }

    /** When the all-time knock map was last started over (a repair, another ROM, another car), 0 when never. */
    fun knockSince(ctx: Context): Long = kg.forester.sg.data.KnockMap.fromJson(
        ctx.applicationContext.getSharedPreferences("analyzer", Context.MODE_PRIVATE).getString("knockMap", "")!!).sinceMs

    /** «Сбросить» under the all-time knock map: this car's map starts over (after a fix, another fuel). */
    fun clearKnockMap(ctx: Context) {
        // kept with its date: logs/knock.csv still has the older pulls (see knockSince)
        val fresh = kg.forester.sg.data.KnockMap(System.currentTimeMillis())
        ctx.applicationContext.getSharedPreferences("analyzer", Context.MODE_PRIVATE).edit().putString("knockMap", fresh.toJson()).apply()
        analyzer?.clearKnockMap()
        diag.value = diag.value.copy(allKnock = fresh)
    }

    /**
     * «Доработки машины» changed what the boost depends on (a tune, a turbo, the exhaust): the usual peak boost, the
     * spool points and the learned norm start over, so underboost and a late spool aren't judged by the old car.
     */
    fun forgetBoostNorms(ctx: Context) {
        ctx.applicationContext.getSharedPreferences("analyzer", Context.MODE_PRIVATE).edit()
            .remove("boostBase").remove("spool").remove("boostNorm").apply()
        analyzer?.forgetBoostNorms()
        diag.value = diag.value.copy(spool = SpoolTrend())
    }

    private var analyzer: Analyzer? = null

    fun create(ctx: Context): Analyzer {
        restore(ctx)
        // in demo mode the findings are shown, not spoken; an info is not spoken either
        val sink = RuleSink { id, text, level, cooldown -> Alerts.raise(id, text, level, cooldown, speak = level != Alerts.Level.INFO) }
        // the demo's made-up drives must not become this car's memory (IAM, usual boost, parking time)
        val real = Store(ctx)
        real.spreadKnock { KnockWatch.lines(ctx) }
        val demo = MemoryRuleStore()
        val store = object : RuleStore {
            private val s get() = if (Repo.settings.demo) demo else real
            override var lastRunMs: Long get() = s.lastRunMs; set(v) { s.lastRunMs = v }
            override var lastIam: Float get() = s.lastIam; set(v) { s.lastIam = v }
            override var iamResetMs: Long get() = s.iamResetMs; set(v) { s.iamResetMs = v }
            override var ecuClearedMs: Long get() = s.ecuClearedMs; set(v) { s.ecuClearedMs = v }
            override var boostBase: Float get() = s.boostBase; set(v) { s.boostBase = v }
            override var boostNorm: String get() = s.boostNorm; set(v) { s.boostNorm = v }
            override var lastAfLearn: Float get() = s.lastAfLearn; set(v) { s.lastAfLearn = v }
            override var ambientC: Float get() = s.ambientC; set(v) { s.ambientC = v }
            override var ambientMs: Long get() = s.ambientMs; set(v) { s.ambientMs = v }
            override var gears: String get() = s.gears; set(v) { s.gears = v }
            override var spool: String get() = s.spool; set(v) { s.spool = v }
            override var knockMap: String get() = s.knockMap; set(v) { s.knockMap = v }
            override var spikeDrives: Int get() = s.spikeDrives; set(v) { s.spikeDrives = v }
            override var spikeLastMs: Long get() = s.spikeLastMs; set(v) { s.spikeLastMs = v }
            override var coolantUsual: Float get() = s.coolantUsual; set(v) { s.coolantUsual = v }
            override var coolantDrives: Int get() = s.coolantDrives; set(v) { s.coolantDrives = v }
            override fun lastRefillMs() = s.lastRefillMs()
            override fun iamBefore(timeMs: Long) = s.iamBefore(timeMs)
        }
        val onDiag: (DiagState) -> Unit = { diag.value = it; noWideband.value = it.noWideband }
        val a = Analyzer(store, sink, { Repo.settings.feature(it) }, onDiag) { sample ->
            idle.value = sample
            // the demo's samples show on the screen (one per stop), they never go into this car's saved history
            if (Repo.settings.demo) idleHistory.value = addToHistory(idleHistory.value, sample, 60_000L)
            else {
                idleHistory.value = addToHistory(idleHistory.value, sample)
                val arr = org.json.JSONArray(); idleHistory.value.forEach { arr.put(toJson(it)) }
                histPrefs(ctx).edit().putString("idle", toJson(sample).toString()).putString("idleHist", arr.toString()).apply()
            }
        }
        a.checkOpen = idleWatched
        a.onCheck = { idleCheck.value = it.takeIf { idleWatched } }
        analyzer = a
        return a
    }
}

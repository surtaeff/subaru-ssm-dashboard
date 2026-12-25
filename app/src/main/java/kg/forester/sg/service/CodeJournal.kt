package kg.forester.sg.service

import kg.forester.sg.data.CodeLog
import kg.forester.sg.data.FalseCodes
import kg.forester.sg.data.Repo
import kg.forester.sg.ssm.SsmTrace
import kg.forester.sg.ui.DtcDef
import kg.forester.sg.ui.DtcHit
import kotlinx.coroutines.flow.MutableStateFlow

/** Keeps [CodeLog]'s journal in the settings and warns of a code that was not there at the look before. */
object CodeJournal {
    private val kept = MutableStateFlow<CodeLog.State?>(null)
    /** Null until something has asked for it: [load]. */
    val state: kotlinx.coroutines.flow.StateFlow<CodeLog.State?> = kept

    /** Reads the settings the first time. */
    @Synchronized
    fun load(): CodeLog.State = kept.value ?: CodeLog.parse(Repo.settings.codesLog).also { kept.value = it }

    private fun save(s: CodeLog.State) {
        if (s == kept.value) return
        kept.value = s
        Repo.settings.codesLog = CodeLog.format(s)
    }

    /** Whose codes these are: the engine unit's ROM id, on an OBD-II car a hash of its VIN. With no link the last car's. */
    fun car(): String {
        val on = Repo.ecuInit.value?.romId ?: Repo.ssm1.value?.romId
            ?: if (Repo.obdMode.value) CodeLog.OBD + Repo.vin.value.ifEmpty { "?" }.hashCode().toUInt().toString(16) else null
        if (on != null) { lastCar = on; return on }
        return lastCar.ifEmpty { kept.value?.let(CodeLog::lastCar).orEmpty() }.ifEmpty { Repo.settings.lastRomId }
    }
    @Volatile private var lastCar = ""

    /** The wall clock can be right: not before this app was made, nor before the journal's [last] look. */
    internal fun clockRight(now: Long, last: Long): Boolean = now >= RELEASED_MS && now >= last - 600_000L
    /** 2026-12-20, before the release that brought this. */
    internal const val RELEASED_MS = 1_797_724_800_000L
    private var odd = 0

    /**
     * The time to write down, null while the clock can't be right: a head unit without a clock battery starts at 01.01 of
     * some year and is put right a minute later, and the next look is five minutes away. One still like that at the
     * third look has no better clock (or was set back for good): then its time it is.
     */
    private fun clock(s: CodeLog.State): Long? {
        val now = System.currentTimeMillis()
        odd = if (clockRight(now, s.looks.values.maxOrNull() ?: 0L)) 0 else odd + 1
        return now.takeIf { odd == 0 || odd >= 3 }
    }

    /**
     * What the regular look found, null for a unit that gave no answer or was not asked. Only a look made after the
     * unit's own start-up checks comes here (CodeWatch.found), and without the bits known to be false (DtcRepo.readCurrent).
     */
    @Synchronized
    fun look(engine: List<DtcDef>?, gearbox: List<DtcDef>?) {
        runCatching {
            var s = load()
            val now = clock(s) ?: return
            val fresh = ArrayList<CodeLog.Entry>()
            for ((unit, codes) in listOf(CodeLog.ENGINE to engine, CodeLog.GEARBOX to gearbox)) {
                if (codes == null) continue
                val r = CodeLog.step(s, unit, car(), codes.map { CodeLog.Code(it.code, it.descRu, it.desc) }, now, odometer())
                s = r.state
                fresh += r.fresh
            }
            save(s)
            if (fresh.isNotEmpty()) {
                SsmTrace.log("codes: new ${fresh.joinToString { "${it.unit} ${it.code}" }}", keep = true)
                // each new code comes here once, so no time of silence between two warnings
                Alerts.raise("newCode", CodeLog.warning(fresh), Alerts.Level.WARN, cooldownMs = 0L)
            }
        }.onFailure { SsmTrace.log("codes: journal: $it") }
    }

    /** «Прочитать ошибки»: the driver sees them on the screen, so no warning. */
    @Synchronized
    fun readByHand(gearbox: Boolean, hits: List<DtcHit>) {
        runCatching {
            val s = load()
            val now = clock(s) ?: return
            val rom = (if (gearbox) Repo.tcuInit.value else Repo.ecuInit.value)?.romId
            val codes = hits.filter { it.current && it.def.code != "???" && !FalseCodes.known(rom, gearbox, it.def.tmpAddr, it.def.bit) }
                .map { CodeLog.Code(it.def.code, it.def.descRu, it.def.desc) }
            save(CodeLog.step(s, if (gearbox) CodeLog.GEARBOX else CodeLog.ENGINE, car(), codes, now, odometer()).state)
        }.onFailure { SsmTrace.log("codes: journal: $it") }
    }

    /** The unit took «Сбросить ошибки». */
    @Synchronized
    fun cleared(gearbox: Boolean) {
        runCatching {
            save(CodeLog.cleared(load(), if (gearbox) CodeLog.GEARBOX else CodeLog.ENGINE, car(), System.currentTimeMillis()))
        }.onFailure { SsmTrace.log("codes: journal: $it") }
    }

    /** An OBD-II car: the regular look tells how many codes the unit keeps, not which. */
    @Synchronized
    fun counted(n: Int) {
        runCatching {
            val (s, more) = CodeLog.counted(load(), car(), n)
            save(s)
            if (more) Alerts.raise("newCode", "ЭБУ записал новый код ошибки, всего: $n. Прочитайте на экране «Ошибки»", Alerts.Level.WARN, cooldownMs = 0L)
        }.onFailure { SsmTrace.log("codes: journal: $it") }
    }

    private fun odometer(): Int? = runCatching { Maintenance.odometer()?.toInt() }.getOrNull()
}

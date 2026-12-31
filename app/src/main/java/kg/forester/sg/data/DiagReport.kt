package kg.forester.sg.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * «Отчёт» on «Ошибки» as plain text, for a mechanic or a forum. Only what has been read already goes in, each part with
 * its time, and what was not read says so: an empty list of codes and a unit nobody asked are two different things.
 * Never coordinates, device ids or addresses; the VIN is cut unless the driver asks for it.
 */
object DiagReport {
    /** A code of a unit; [idle]: this ROM sets it for nothing ([FalseCodes]). */
    data class Code(val code: String, val text: String, val now: Boolean, val stored: Boolean, val idle: Boolean = false)

    /**
     * A unit that was read: when, and what it had. [obd]: over OBD-II, which tells a stored code from a pending one, not
     * whether the fault is there now; [partly]: it gave the stored ones and no answer about the pending.
     */
    data class Read(val ms: Long, val codes: List<Code>, val obd: Boolean = false, val partly: Boolean = false)

    /**
     * In place of the codes of a unit whose code addresses nobody knows (7440xx, A301xx): the map of its memory
     * ([kg.forester.sg.ssm.Ssm1Map]) as [lines], and what [changed] since the one before. Null [ms]: none was taken.
     * [seen]: the codes the place of all of them was found by: such a unit has its codes in the report, and the map after them.
     */
    data class Memory(val ms: Long? = null, val lines: List<String> = emptyList(), val changed: List<String>? = null, val seen: Set<String>? = null,
        /** Bits among its codes the table has no number for ([kg.forester.sg.ssm.Ssm1Codes.strange]). */
        val strange: List<String> = emptyList())

    data class Input(
        val version: String, val nowMs: Long, val demo: Boolean = false,
        val car: String = "", val rom: String = "", val vin: String = "", val showVin: Boolean = false, val mileage: String = "",
        /** Null: not read (since the last clear, or on this car). */
        val engine: Read? = null, val gearbox: Read? = null,
        /** The car has a transmission unit that can be asked. */
        val hasGearbox: Boolean = true,
        /** OBD-II: the self-tests and the freeze frame, a line each, as they were read with the engine's codes. */
        val obd: List<String> = emptyList(),
        /** Name and value; empty with no link: old values don't go in. */
        val live: List<Pair<String, String>> = emptyList(),
        /** The journal's lines, newest first. */
        val journal: List<String> = emptyList(),
        /** The engine's unit is one of those with no known codes, or with codes not sure yet. */
        val memory: Memory? = null,
    )

    fun text(i: Input): String = buildList<String> {
        if (i.demo) add("ДЕМО, данные выдуманы")
        add("Отчёт CarPulse ${i.version}, ${at(i.nowMs)}")
        if (i.car.isNotBlank()) add("Машина: ${i.car}")
        if (i.rom.isNotBlank()) add("ROM ID: ${i.rom}")
        if (i.vin.isNotBlank()) add("VIN: ${if (i.showVin) i.vin else hidden(i.vin)}")
        if (i.mileage.isNotBlank()) add("Пробег: ${i.mileage}")
        add("")
        if (i.memory == null || i.memory.seen != null) unit("Двигатель", i.engine)
        if (i.memory != null) memory(i.memory)
        addAll(i.obd)
        if (i.hasGearbox) unit("АКПП", i.gearbox)
        add("")
        if (i.live.isEmpty()) add("Показаний нет: ЭБУ не на связи") else {
            add("Показания на момент отчёта:")
            for ((name, value) in i.live) add("$name: $value")
        }
        if (i.journal.isNotEmpty()) {
            add("")
            add("Из журнала кодов:")
            addAll(i.journal.take(JOURNAL))
        }
        add("")
        add("Показания взяты из блоков управления. «Кодов нет» не значит, что машина исправна.")
    }.joinToString("\n") { tr(it) }

    private fun MutableList<String>.unit(name: String, r: Read?) {
        if (r == null) { add("$name: коды не читались"); return }
        when {
            r.codes.isNotEmpty() -> add("$name, прочитано ${at(r.ms)}, кодов: ${r.codes.size}")
            r.partly -> add("$name, прочитано ${at(r.ms)}: записанных кодов нет")
            else -> add("$name, прочитано ${at(r.ms)}: кодов нет")
        }
        if (r.partly) add("Ожидающие коды блок не отдал")
        for (c in r.codes) {
            val state = if (r.obd) tr(if (c.stored) "записан" else "ожидает подтверждения")
                else listOfNotNull("есть сейчас".takeIf { c.now }, "в памяти".takeIf { c.stored }).joinToString(", ") { tr(it) }
            add("${c.code} ($state)" + if (c.text.isBlank()) "" else ": ${tr(c.text)}")
            if (c.idle) add("На этой прошивке ЭБУ этот признак ставится и у исправных машин")
        }
    }

    private fun MutableList<String>.memory(m: Memory) {
        if (m.seen == null) add("Двигатель: адреса кодов ошибок у этого блока пока неизвестны")
        else add("Коды этого блока проверены на машине не все (${m.seen.joinToString(", ")}), остальные номера взяты с похожих блоков")
        if (m.strange.isNotEmpty()) add("Среди кодов есть признаки, которых нет в таблице: ${m.strange.joinToString("; ")}")
        if (m.ms == null) { add("Карта памяти блока не снята"); return }
        add("Карта памяти блока, снята ${at(m.ms)}:")
        addAll(m.lines)
        if (m.changed != null) add(if (m.changed.isEmpty()) "С прошлой карты ничего не изменилось" else "С прошлой карты изменилось: ${m.changed.joinToString("; ")}")
    }

    /** The make, model and body stay readable, the car's own number does not. */
    internal fun hidden(vin: String): String = vin.take(6) + "•".repeat((vin.length - 6).coerceAtLeast(0))

    private fun at(ms: Long): String = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(Date(ms))

    private const val JOURNAL = 10
}

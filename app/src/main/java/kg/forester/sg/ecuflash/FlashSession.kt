package kg.forester.sg.ecuflash

import kg.forester.sg.rom.RomDefs

/** What is about to be written. [blocks]: what will be erased. */
class FlashPlan(val ecu: String, val family: EcuFamily, val name: String, val rom: ByteArray, val copy: ByteArray, val blocks: List<FlashBlock>) {
    val romSha: String = EcuFamily.sha(rom)
    val copySha: String = EcuFamily.sha(copy)
}

/** What the driver's definitions say of an ECU. [ids]: the versions known for it, each with the address its name stands at. */
class EcuKnown(val family: EcuFamily, val ids: List<Pair<String, Int>>)

/**
 * One go with an ECU, from the ignition on to the ignition off: who is there, the copy, the trial, the write. The order is kept
 * here, not on the screen: a write without its trial or without a copy of what is in the ECU does not begin.
 */
class FlashSession(
    private val ways: List<FlashWay>, private val shelf: FlashShelf,
    /** The version an ECU's ID stands for; null: no definition has it. */
    private val known: (String) -> EcuKnown?,
    private val program: (EcuFamily) -> ByteArray,
    /** The phone's percent (null: no battery) and whether it is charging. */
    private val phone: () -> Pair<Int?, Boolean>,
    private val tell: (FlashPhase, Float) -> Unit = { _, _ -> },
    private val stop: () -> Boolean = { false },
    private val time: () -> Long = System::currentTimeMillis,
) {
    var says: EcuSays? = null
        private set
    var ecu: EcuKnown? = null
        private set
    private var way: FlashWay? = null
    private var flasher: EcuFlasher? = null
    private var tried: String? = null
    /** Something may be erased and not written yet. */
    val touched: Boolean get() = flasher?.touched == true

    /** Our program was sent to the ECU, or found there: its own ROM runs again only after the ignition was off. */
    var entered = false
        private set

    private fun open(w: FlashWay): FlashLink { way?.close(); way = w; return w.open() }
    fun close() { way?.close(); way = null; flasher = null; tried = null }

    /**
     * Finds the ECU by any of the cable's ways, checks that it is one of those known, and puts the program into its RAM. With
     * [rom], the file to be written, the phone, the car and the file are looked at first: once the program is in, a refusal
     * costs the driver an ignition off and the whole way again.
     */
    fun connect(rom: ByteArray? = null) {
        tell(FlashPhase.CONNECT, 0f)
        var link: FlashLink? = null
        var who: EcuSays? = null
        for (w in ways) {
            if (stop()) throw FlashStopped()
            val l = open(w)
            if (l.kernel() != null) throw FlashTrouble("в блоке осталась программа с прошлого раза. Выключите зажигание на 10 секунд, включите и начните сначала")
            who = try { l.identify() } catch (_: EcuSilent) { continue }
            link = l
            break
        }
        if (who == null) throw FlashTrouble("блок не ответил. Включите зажигание (двигатель не заводить) и проверьте кабель")
        says = who
        val k = known(who.id) ?: throw FlashTrouble("для блока ${who.id} нет описания ECUFlash: приложение не знает, как с ним работать, и не трогает его")
        if (k.family.can != way!!.can) {
            val other = ways.firstOrNull { it.can == k.family.can } ?: throw FlashTrouble("этот блок читают и пишут по CAN: нужен OpenPort 2.0")
            link = open(other)
            if (link.identify().id != who.id) throw FlashTrouble("по второму пути отвечает другой блок")
        }
        ecu = k
        if (rom != null) ready(rom)
        start(k.family, link!!)
    }

    /** A [FlashTrouble] when something stands against writing [rom] that is known without reading the ECU. */
    private fun ready(rom: ByteArray) {
        val (percent, charging) = phone()
        FlashLog.say("ready? ${state(percent, charging)}, ${says!!.rpm ?: "no"} rpm")
        (FlashRules.now(says!!.rpm, volts(), percent, charging) ?: FlashRules.alone(ecu!!.family, rom))?.let { throw FlashTrouble(it) }
    }

    private fun start(f: EcuFamily, link: FlashLink, alive: Boolean = true) {
        val b = program(f)
        if (!f.genuine(b)) throw FlashTrouble("файл программы для блока повреждён: переустановите приложение")
        tell(FlashPhase.LOAD, 0f)
        entered = true
        if (alive) link.start(f, b) { tell(FlashPhase.LOAD, it) } else link.revive(f, b) { tell(FlashPhase.LOAD, it) }
        flasher = EcuFlasher(f, Kernel(link), tell, stop).also { it.prepare() }
    }

    private fun flasher() = flasher ?: throw FlashTrouble("нет связи с блоком")

    /** Reads the ROM and keeps a copy. The one already there is not read again: the sums say it is the same. */
    fun copy(): ByteArray {
        val f = flasher(); val id = says!!.id
        shelf.same(id, f.family, f.sums())?.let { return it }
        return f.read().also { shelf.keep(id, it, time()) }
    }

    /** [rom] checked against all the rules; a [FlashTrouble] with the reason when one stands against it. */
    fun plan(name: String, rom: ByteArray): FlashPlan {
        val s = says!!; val k = ecu ?: throw FlashTrouble("нет связи с блоком")
        ready(rom)
        val c = copy()
        val (id, idAt) = version(k, c) ?: throw FlashTrouble("версия прошивки в блоке не та, что в описании")
        FlashRules.file(k.family, c, rom, id, idAt)?.let { throw FlashTrouble(it) }
        return FlashPlan(s.id, k.family, name, rom.copyOf(), c, FlashRules.blocks(k.family, c, rom))
    }

    /** The name of the version [rom] is, by the definitions of this ECU. */
    fun version(rom: ByteArray): String? = ecu?.let { version(it, rom)?.first }

    private fun version(k: EcuKnown, rom: ByteArray) = k.ids.firstOrNull { (id, at) -> RomDefs.fits(rom, id, at) }

    private fun state(percent: Int?, charging: Boolean) =
        "${volts()?.let { "%.1f V".format(java.util.Locale.US, it) } ?: "voltage unknown"}, phone ${percent?.let { "$it %" } ?: "without a battery"}${if (charging) ", charging" else ""}"

    private fun volts(): Double? = way?.volts() ?: says?.volts

    fun tryOut(p: FlashPlan) {
        tried = null
        try { flasher().tryOut(p.rom, p.blocks) } catch (e: TrialWrote) {
            // as after a write cut off: the way back is the copy
            shelf.put(p.rom); shelf.begin(FlashNote(p.ecu, p.family, p.name, p.romSha, p.copySha, time()))
            throw e
        }
        tried = p.romSha
    }

    /** The real write. The note is on the disk before the first erase and goes only when the ECU's sums are the file's. */
    fun write(p: FlashPlan) {
        val f = flasher()
        if (tried != p.romSha || EcuFamily.sha(p.rom) != p.romSha) throw FlashTrouble("сначала пробная запись этого же файла")
        val (percent, charging) = phone()
        FlashLog.say("before the write: ${state(percent, charging)}")
        FlashRules.power(volts(), percent, charging)?.let { throw FlashTrouble(it) }
        // the copy is the way back: it must be there and be what the ECU holds
        if (shelf.load(p.copySha) == null || f.sums() != EcuFlasher.sums(p.family, p.copy)) throw FlashTrouble("копия не совпадает с тем, что в блоке: прочитайте его ещё раз")
        shelf.put(p.rom)
        f.write(p.rom, p.blocks) { shelf.begin(FlashNote(p.ecu, p.family, p.name, p.romSha, p.copySha, time())) }
        finished(p.ecu, p.rom)
    }

    private fun finished(ecu: String, rom: ByteArray) { shelf.keep(ecu, rom, time()); shelf.done() }

    /** Goes on with the write in the note: to its file, or [back] to the copy. The program may still be running in the ECU. */
    fun resume(back: Boolean) {
        val n = shelf.note() ?: throw FlashTrouble("незаконченной записи нет")
        val copy = shelf.load(n.copy) ?: throw FlashTrouble("копия прошивки повреждена")
        val rom = if (back) copy else shelf.load(n.rom) ?: throw FlashTrouble("файл прошивки повреждён: верните копию")
        tell(FlashPhase.CONNECT, 0f)
        // always from the cable on: it may have been pulled out, or this is another run of the app
        flasher = null
        val w = ways.firstOrNull { it.can == n.family.can } ?: throw FlashTrouble("этот блок пишут по CAN: нужен OpenPort 2.0")
        val link = open(w)
        // the cable may have gone in the middle of a command: the program then waits for its rest and answers nothing
        if (link.kernel() == n.family.kernelName || link.unjam() && link.kernel() == n.family.kernelName) flasher = EcuFlasher(n.family, Kernel(link), tell).also { it.prepare() }
        else {
            // without a whole ROM the ECU cannot say its ID, but its bootloader may still let the program in. Whose ECU it is then
            // shows by that bootloader's own sums, before anything is erased
            val who = try { link.identify() } catch (_: EcuSilent) { null }
            if (who != null && who.id != n.ecu) throw FlashTrouble("это другой блок: начатая запись была в ${n.ecu}, отвечает ${who.id}")
            try { start(n.family, link, alive = who != null) } catch (e: EcuSilent) { if (who == null) throw EcuAsleep(n.family.can); throw e }
        }
        val f = flasher()
        val now = f.sums()
        // the bootloader is never written, so it tells this ECU from another whose program is running
        val boot = f.family.blocks.indices.filter { f.family.blocks[it].start < EcuFamily.BOOT }
        val want = EcuFlasher.sums(f.family, rom)
        if (boot.any { now[it] != want[it] }) throw FlashTrouble("это другой блок: у него другой загрузчик")
        val todo = f.family.withLast(f.family.blocks.filterIndexed { i, _ -> now[i] != want[i] })
        if (todo.isNotEmpty()) f.write(rom, todo) {}
        finished(n.ecu, rom)
    }
}

/** An erased ECU after the ignition was switched off: its bootloader is whole, but nobody answers, or it hears nothing without the connectors. */
class EcuAsleep(can: Boolean) : FlashTrouble(
    if (can) "блок не отвечает. Выключите зажигание на 10 секунд, включите и попробуйте ещё раз. Если не поможет, прошивку придётся вернуть на столе программатором: загрузчик блока и копия прошивки целы"
    else "блок не отвечает. Соедините зелёные разъёмы тестового режима, выключите зажигание на 10 секунд, включите и попробуйте ещё раз. Если не поможет, прошивку придётся вернуть на столе программатором: загрузчик блока и копия прошивки целы")

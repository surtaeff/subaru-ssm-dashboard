package kg.forester.sg.ecuflash

/**
 * The commands of the program in the ECU's RAM. A question is asked up to three times; what changes something is asked once,
 * and after a silence it is left to the caller, who can tell by the sums what has become of it.
 */
class Kernel(private val link: FlashLink) {
    private fun word(v: Int) = ByteArray(4) { (v ushr (24 - 8 * it)).toByte() }
    private fun half(v: Int) = byteArrayOf((v ushr 8).toByte(), v.toByte())
    private fun int(b: ByteArray): Int = if (b.size < 4) throw EcuSilent(FlashStep.KERNEL) else b.take(4).fold(0) { a, x -> (a shl 8) or (x.toInt() and 0xFF) }

    private fun once(cmd: Int, data: ByteArray, timeoutMs: Long): ByteArray = try { link.ask(cmd, data, timeoutMs) } catch (e: EcuSilent) {
        FlashLog.say("command %02X %s: silence".format(cmd, FlashLog.hex(data, 4)))
        if (!link.unjam()) throw EcuLost()
        throw e
    } catch (e: KernelRefused) { FlashLog.say("command %02X %s: refused %s".format(cmd, FlashLog.hex(data, 4), FlashLog.hex(e.code))); throw e }

    private fun <T> asked(cmd: Int, data: ByteArray, timeoutMs: Long, take: (ByteArray) -> T): T {
        for (i in 0..1) try { return take(once(cmd, data, timeoutMs)) } catch (_: EcuSilent) {}
        return take(once(cmd, data, timeoutMs))
    }

    /** The program must work in the pieces this code sends, or nothing is begun. */
    fun check() {
        val chunk = asked(KernelCodec.MESSAGE, ByteArray(0), 1000, ::int)
        val page = asked(KernelCodec.BLOCK, ByteArray(0), 1000, ::int)
        if (chunk != KernelCodec.CHUNK || page != KernelCodec.PAGE) throw FlashTrouble("программа в блоке работает иначе, чем ожидалось ($chunk, $page)")
    }

    fun crc(at: Int, len: Int): Int = asked(KernelCodec.CRC, word(at) + word(len), 8000, ::int)

    fun read(at: Int, len: Int): ByteArray = asked(KernelCodec.READ, word(at) + half(len), 2000) { if (it.size == len) it else throw EcuSilent(FlashStep.KERNEL) }

    /** Real writing on or off: with it off an erase does nothing and only says it did. */
    fun writing(on: Boolean) { asked(if (on) KernelCodec.ENABLE else KernelCodec.DISABLE, ByteArray(0), 5000) {} }

    /** The buffer begins anew with this too. */
    fun erase(b: FlashBlock) { once(KernelCodec.ERASE, word(b.start), 20_000) }

    /**
     * The buffer from its beginning again: an erase without an address. The program sets its place in the buffer back before it
     * looks at the command's length and refuses it, so nothing can be erased, and it is one frame, so nothing can be cut off.
     */
    fun rewind() { try { asked(KernelCodec.ERASE, ByteArray(0), 1500) {} } catch (_: KernelRefused) {} }

    /** Fills the program's buffer with the page of [rom] at [at] and has it checked there; false: something else came. */
    fun fill(rom: ByteArray, at: Int): Boolean {
        for (i in 0 until KernelCodec.PAGE step KernelCodec.CHUNK) once(KernelCodec.BUFFER, word(at + i) + rom.copyOfRange(at + i, at + i + KernelCodec.CHUNK), 1500)
        return try { asked(KernelCodec.VALIDATE, page(rom, at), 3000) { true } } catch (_: KernelRefused) { false }
    }

    /** Programs the buffer at [at]. The program compares by itself and says no when the flash holds something else afterwards. */
    fun commit(rom: ByteArray, at: Int) {
        for (n in 1..EcuFlasher.TRIES) try { once(KernelCodec.COMMIT, page(rom, at), 5000); return } catch (e: EcuSilent) {
            // done or not: only the flash can tell. Still empty, the order never came, and the page lies ready in the buffer
            val now = crc(at, KernelCodec.PAGE)
            if (now == KernelCodec.crc32(rom, at, KernelCodec.PAGE)) return
            if (now != EMPTY || n == EcuFlasher.TRIES) throw e
        }
    }

    private companion object { val EMPTY = KernelCodec.crc32(ByteArray(KernelCodec.PAGE) { -1 }, 0, KernelCodec.PAGE) }

    private fun page(rom: ByteArray, at: Int) = word(at) + half(KernelCodec.PAGE) + word(KernelCodec.crc32(rom, at, KernelCodec.PAGE))
}

/** The program wrote although writing was off. */
class TrialWrote : FlashTrouble("пробная запись изменила память блока, а не должна была: настоящую не начинаю")

enum class FlashPhase { CONNECT, LOAD, COMPARE, READ, TRY, WRITE, VERIFY }

/** Reading, the trial and the writing with the program already running in the ECU. [stop] is asked as long as stopping harms nothing. */
class EcuFlasher(val family: EcuFamily, private val kernel: Kernel, private val tell: (FlashPhase, Float) -> Unit = { _, _ -> }, private val stop: () -> Boolean = { false }) {
    /** An erase was asked for, or a trial made one: from here on the ECU may hold less than a whole ROM. */
    @Volatile var touched = false
        private set

    /** Nothing here switches the writing on or off: either command puts the chip's programming voltage on, and a mere reading needs none. */
    fun prepare() = kernel.check()

    /** The sums of all blocks as they are in the ECU now. */
    fun sums(phase: FlashPhase = FlashPhase.COMPARE): List<Int> = family.blocks.mapIndexed { i, b ->
        tell(phase, i.toFloat() / family.blocks.size)
        kernel.crc(b.start, b.size)
    }.also { tell(phase, 1f) }

    private fun stopped() { if (stop()) throw FlashStopped() }

    /** The whole ROM. Each block's sum is asked for as well: what came over the line is what lies there. */
    fun read(): ByteArray {
        val rom = ByteArray(family.romSize)
        for (b in family.blocks) {
            var right = false
            for (n in 1..TRIES) {
                for (at in b.start until b.end step KernelCodec.SHEET) {
                    stopped()
                    kernel.read(at, KernelCodec.SHEET).copyInto(rom, at)
                    tell(FlashPhase.READ, (at + KernelCodec.SHEET).toFloat() / rom.size)
                }
                right = kernel.crc(b.start, b.size) == sum(rom, b)
                if (right) break
            }
            if (!right) throw FlashTrouble("часть $b читается каждый раз по-разному: проверьте кабель")
        }
        return rom
    }

    private fun allowed(rom: ByteArray, blocks: List<FlashBlock>) {
        require(rom.size == family.romSize)
        require(blocks.isNotEmpty() && blocks.all { b -> b.start >= EcuFamily.BOOT && family.blocks.any { it === b } })
    }

    private fun fill(rom: ByteArray, at: Int) {
        for (n in 1..TRIES) try { if (kernel.fill(rom, at)) return else kernel.rewind() } catch (e: EcuLost) { throw e } catch (_: FlashTrouble) { kernel.rewind() }
        throw FlashTrouble("данные доходят до блока с ошибками: проверьте кабель")
    }

    /** Everything a write does, without an erase and without programming: whether each page gets into the ECU's RAM whole. */
    fun tryOut(rom: ByteArray, blocks: List<FlashBlock>) {
        allowed(rom, blocks)
        kernel.writing(false)
        val before = sums()
        val all = blocks.sumOf { it.size }
        var done = 0
        for (b in blocks) {
            for (n in 1..TRIES) try {
                kernel.erase(b)
                for (at in b.start until b.end step KernelCodec.PAGE) { stopped(); fill(rom, at); tell(FlashPhase.TRY, (done + at + KernelCodec.PAGE - b.start).toFloat() / all) }
                break
            } catch (e: EcuLost) { throw e } catch (e: FlashStopped) { throw e } catch (e: FlashTrouble) { if (n == TRIES) throw e }
            done += b.size
        }
        if (sums() != before) { touched = true; throw TrialWrote() }
    }

    /** [begin] is called right before the first erase. Returns only when every block's sum in the ECU is the file's. */
    fun write(rom: ByteArray, blocks: List<FlashBlock>, begin: () -> Unit) {
        allowed(rom, blocks)
        stopped()
        var lost = false
        try {
            kernel.writing(true)
            stopped()
            begin()
            touched = true
            FlashLog.say("writing blocks ${blocks.joinToString(", ")}")
            var todo = blocks
            var bad = blocks
            val last = family.blocks.last()
            for (round in 1..ROUNDS) {
                val all = todo.sumOf { it.size }
                // Without power now, the ECU must not run half a ROM: with its last word gone it stays in its bootloader,
                // where the program gets in again. That block is written after all the others
                if (todo.size > 1 && todo.any { it === last }) { erase(last); todo = todo.filter { it !== last } + last }
                var done = 0
                for (b in todo) { block(rom, b) { tell(FlashPhase.WRITE, (done + it).toFloat() / all) }; done += b.size }
                val now = sums(FlashPhase.VERIFY)
                bad = family.blocks.filterIndexed { i, b -> now[i] != sum(rom, b) }
                if (bad.isEmpty()) return
                todo = if (blocks.any { it === last }) family.withLast(bad) else bad
                if (bad.any { it.start < EcuFamily.BOOT }) throw FlashTrouble("загрузчик блока не такой, как в файле, хотя приложение его не писало")
            }
            // not to be run like this if the power goes now
            if (todo.any { it === last }) runCatching { erase(last) }
            throw FlashTrouble("после записи не сходятся части ${bad.joinToString(", ")}")
        } catch (e: EcuLost) { lost = true; throw e } finally { if (!lost) runCatching { kernel.writing(false) } }
    }

    private fun erase(b: FlashBlock) {
        for (n in 1..TRIES) try { kernel.erase(b); return } catch (e: EcuLost) { throw e } catch (e: FlashTrouble) { FlashLog.say("erase of $b, try $n: $e"); if (n == TRIES) throw e }
    }

    private fun block(rom: ByteArray, b: FlashBlock, tell: (Int) -> Unit) {
        for (n in 1..TRIES) try {
            kernel.erase(b)
            for (at in b.start until b.end step KernelCodec.PAGE) {
                fill(rom, at)
                // the program does not look where it is told to write: only into what has just been erased
                check(at >= b.start && at + KernelCodec.PAGE <= b.end)
                kernel.commit(rom, at)
                tell(at + KernelCodec.PAGE - b.start)
            }
            val now = kernel.crc(b.start, b.size)
            FlashLog.say("block $b, try $n: sum %08X, the file's %08X".format(now, sum(rom, b)))
            if (now == sum(rom, b)) return
        } catch (e: EcuLost) { throw e } catch (e: FlashTrouble) { FlashLog.say("block $b, try $n: $e") }
        // the same for a last block that is not as it should be
        if (b === family.blocks.last()) runCatching { erase(b) }
        throw FlashTrouble("часть $b не записалась с $TRIES попыток")
    }

    companion object {
        const val TRIES = 3
        private const val ROUNDS = 2
        fun sum(rom: ByteArray, b: FlashBlock): Int = KernelCodec.crc32(rom, b.start, b.size)
        fun sums(f: EcuFamily, rom: ByteArray): List<Int> = f.blocks.map { sum(rom, it) }
    }
}

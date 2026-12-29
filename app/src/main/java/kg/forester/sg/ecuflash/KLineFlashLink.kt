package kg.forester.sg.ecuflash

/**
 * The way in over the K-line, as FastECU goes it: the SSM frames of the ECU's own ROM at 4800 baud, the program's loading at
 * 15625, the talk with it at 62500. The cable may hear itself (a KKL does): our own bytes coming back are passed over.
 */
class KLineFlashLink(private val wire: KWire, private val clock: FlashClock = FlashClock.Real) : FlashLink {
    /** The last command to the program; -1 when an earlier app may have left half of one there. */
    private var command = -1

    private fun speed(baud: Int) { wire.baud(baud); clock.sleep(100); wire.drain() }

    /**
     * Sends [frame]; what [look] makes of the bytes that come back, or null if nothing by [timeoutMs]. [look] is called
     * once there are as many as it asked for: its answer is the thing itself or how many it needs.
     */
    private fun <T : Any> talk(frame: ByteArray, timeoutMs: Long, look: (ByteArray) -> Pair<T?, Int>): T? {
        wire.drain()
        wire.write(frame)
        var got = ByteArray(256)
        var n = 0
        var need = 1
        val last = clock.now() + timeoutMs + LONGEST_MS
        var until = clock.now() + timeoutMs
        while (true) {
            val left = minOf(until, last) - clock.now()
            val b = if (left > 0) wire.read(left) else -1
            if (b < 0) return null
            if (n == got.size) got = got.copyOf(n * 2)
            got[n++] = b.toByte()
            // a long answer may go on past the time its beginning had
            until = maxOf(until, clock.now() + GAP_MS)
            if (n < need) continue
            val (found, more) = look(got.copyOf(n))
            if (found != null) return found
            need = more
        }
    }

    /** One request to the ECU's own ROM; the answer from its first byte on. */
    private fun stock(step: FlashStep, body: ByteArray, answer: Int = (body[0].toInt() and 0xFF) or 0x40, timeoutMs: Long = 2000): ByteArray {
        val f = byteArrayOf(0x80.toByte(), 0x10, 0xF0.toByte(), body.size.toByte()) + body
        var from = 0
        return talk(f + KernelCodec.sum(f, 0, f.size), timeoutMs) { b ->
            var hit: ByteArray? = null
            var need = b.size + 1
            while (hit == null && from + 5 <= b.size) {
                if (b[from] != 0x80.toByte() || b[from + 1] != 0xF0.toByte() || b[from + 2] != 0x10.toByte()) { from++; continue }
                val end = from + 4 + (b[from + 3].toInt() and 0xFF)
                if (end >= b.size) { need = end + 1; break }
                if (end == from + 4 || KernelCodec.sum(b, from, end) != b[end]) { from++; continue }
                val m = b.copyOfRange(from + 4, end)
                from = end + 1
                // 78: busy, the answer is still to come
                if (m[0] == 0x7F.toByte() && m.size >= 3) { if (m[2] != 0x78.toByte()) { FlashLog.say("K-line ${FlashLog.hex(body)} refused ${FlashLog.hex(m)}"); throw EcuRefused(step, m[2].toInt() and 0xFF) } }
                else if (m[0].toInt() and 0xFF == answer) hit = m
            }
            hit to need
        }.also { if (step != FlashStep.LOAD) FlashLog.say("K-line ${FlashLog.hex(body)} -> ${it?.let(FlashLog::hex) ?: "silence"}") } ?: throw EcuSilent(step)
    }

    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    override fun kernel(): String? {
        speed(62500)
        for (i in 0..1) try { return name() } catch (_: FlashTrouble) {}
        return null
    }

    private fun name(): String = String(ask(KernelCodec.ID, timeoutMs = 1000), Charsets.ISO_8859_1).trimEnd('\u0000')

    override fun identify(): EcuSays {
        speed(4800)
        var a: ByteArray? = null
        for (i in 0..2) try { a = stock(FlashStep.IDENTIFY, b(0xBF), 0xFF); break } catch (e: EcuSilent) { if (i == 2) throw e }
        if (a == null || a.size < 9) throw EcuSilent(FlashStep.IDENTIFY)
        // revs in two bytes and the battery
        val v = try { stock(FlashStep.IDENTIFY, b(0xA8, 0, 0, 0, 0x0E, 0, 0, 0x0F, 0, 0, 0x1C)).takeIf { it.size >= 4 } } catch (_: FlashTrouble) { null }
        return EcuVitals.of(a.copyOfRange(4, 9), v)
    }

    override fun start(family: EcuFamily, kernel: ByteArray, progress: (Float) -> Unit): String {
        require(!family.can && family.genuine(kernel))
        speed(4800)
        stock(FlashStep.WAKE, b(0x81))
        stock(FlashStep.WAKE, b(0x83, 0))
        for (i in 0..1) {
            val seed = try { stock(FlashStep.SEED, b(0x27, 1)) } catch (e: EcuRefused) { throw EcuShut(e.step, e.code) }
            if (seed.size < 6) throw EcuSilent(FlashStep.SEED)
            try { stock(FlashStep.KEY, b(0x27, 2) + family.cipher.key(seed.copyOfRange(2, 6))); break } catch (e: EcuRefused) { if (i == 1) throw e }
        }
        try { stock(FlashStep.MODE, b(0x10, 0x85, 0x02)) } catch (e: EcuRefused) { throw EcuShut(e.step, e.code) }
        speed(15625)
        return load(family, kernel, progress) { stock(FlashStep.LOAD, it, timeoutMs = 3000) }
    }

    /**
     * The bootloader by itself, as a real one of an SH7055 does it: at 15625 from the start, without the SSM and without a key.
     * It listens only now and then, so it is asked again and again; if nobody is there, the usual way is tried.
     */
    override fun revive(family: EcuFamily, kernel: ByteArray, progress: (Float) -> Unit): String {
        require(!family.can && family.genuine(kernel))
        speed(15625)
        return try {
            load(family, kernel, progress) { ask -> for (i in 1..LISTENS) try { stock(FlashStep.LOAD, ask, timeoutMs = 250); break } catch (e: EcuSilent) { if (i == LISTENS) throw e } }
        } catch (e: EcuSilent) { if (e.step != FlashStep.LOAD) throw e; start(family, kernel, progress) }
    }

    /** The program into the RAM of an ECU that waits for it, and its start. [first] brings the request to load through. */
    private fun load(family: EcuFamily, kernel: ByteArray, progress: (Float) -> Unit, first: (ByteArray) -> Unit): String {
        val p = family.payload(kernel)
        fun three(v: Int) = b(v shr 16, v shr 8, v)
        try { first(b(0x34) + three(family.loadAt) + 4 + three(p.size)) } catch (e: EcuRefused) { throw EcuShut(e.step, e.code) }
        for (at in p.indices step EcuFamily.PIECE) {
            stock(FlashStep.LOAD, b(0x36) + three(family.loadAt + at) + p.copyOfRange(at, minOf(at + EcuFamily.PIECE, p.size)))
            progress(minOf(at + EcuFamily.PIECE, p.size).toFloat() / p.size)
        }
        // the program may be faster than the answer to this: whether it runs, it says itself
        try { stock(FlashStep.RUN, b(0x31, 1, 1), timeoutMs = 3000) } catch (_: EcuSilent) {}
        clock.sleep(100)
        val name = kernel() ?: throw EcuSilent(FlashStep.RUN)
        if (name != family.kernelName) throw FlashTrouble("в блоке отвечает другая программа: $name")
        return name
    }

    override fun ask(cmd: Int, data: ByteArray, timeoutMs: Long): ByteArray {
        var from = 0
        if (cmd != KernelCodec.ID) command = cmd
        return talk(KernelCodec.frame(cmd, data, sum = true), timeoutMs) { b ->
            var hit: ByteArray? = null
            var rest = b.copyOfRange(from, b.size)
            while (hit == null) {
                val m = KernelCodec.find(rest, sum = true) ?: break
                // our own request comes back first: it is a message too, and answers nothing
                hit = KernelCodec.data(cmd, m.body)
                from += m.end
                rest = b.copyOfRange(from, b.size)
            }
            hit to from + KernelCodec.needs(rest, sum = true)
        } ?: throw EcuSilent(FlashStep.KERNEL)
    }

    /**
     * FF, as many as the longest command has: they fill up whatever was cut off, and with one of them in its address or its sum
     * no erase and no programming is taken. A mere question gets zeros: with FF for its length, and the sum fitting by chance,
     * the program would read 64 KB over its own code. An erase may keep it busy for seconds, so it is asked for a while.
     */
    override fun unjam(): Boolean {
        val rest: Byte = if (command == KernelCodec.CRC || command == KernelCodec.READ || command == KernelCodec.VALIDATE) 0 else -1
        repeat(10) {
            wire.write(ByteArray(KernelCodec.CHUNK + 32) { rest })
            clock.sleep(200)
            try { name(); return true } catch (_: FlashTrouble) {}
        }
        FlashLog.say("the program does not answer any more")
        return false
    }

    private companion object {
        /** The longest pause inside an answer: the phone's, not the ECU's. */
        const val GAP_MS = 300L
        const val LONGEST_MS = 5000L
        /** Some twelve seconds with the answer's time: the ignition may just be coming on. */
        const val LISTENS = 40
    }
}

/** The ECU's words about itself, the same over both ways in. */
internal object EcuVitals {
    /** [v]: E8, the revs in quarters (two bytes), the battery in 0.08 V. */
    fun of(id: ByteArray, v: ByteArray?): EcuSays = EcuSays(id.joinToString("") { "%02X".format(it) },
        v?.let { (((it[1].toInt() and 0xFF) shl 8) or (it[2].toInt() and 0xFF)) / 4 }, v?.let { (it[3].toInt() and 0xFF) * .08 })
}

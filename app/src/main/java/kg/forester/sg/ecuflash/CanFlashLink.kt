package kg.forester.sg.ecuflash

/**
 * The way in over CAN, as FastECU goes it: ISO-TP from 7E0 to 7E8, taken apart and put together here. The program in the RAM
 * sends without waiting for leave, repeats our leave back, and does not look at the numbers of the frames it gets.
 */
class CanFlashLink(private val wire: CanWire, private val clock: FlashClock = FlashClock.Real) : FlashLink {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** [rest] fills the last frame up. To the program that is [REST]: a frame lost before it makes these bytes part of the command. */
    private fun send(step: FlashStep, body: ByteArray, rest: ByteArray) {
        fun frame(head: ByteArray, part: ByteArray) {
            val f = byteArrayOf(0) + rest
            head.copyInto(f); part.copyInto(f, head.size)
            if (!wire.send(f)) throw EcuSilent(step)
        }
        if (body.size <= 7) return frame(b(body.size), body)
        frame(b(0x10 or (body.size shr 8), body.size), body.copyOf(6))
        var at = 6
        var n = 1
        while (at < body.size) {
            val until = clock.now() + 1000
            var leave: ByteArray? = null
            while (leave == null) {
                val f = wire.receive((until - clock.now()).coerceAtLeast(0)) ?: throw EcuSilent(step)
                if (f[0].toInt() and 0xF0 == 0x30) when (f[0].toInt() and 15) { 0 -> leave = f; 1 -> Unit; else -> throw EcuSilent(step) }
            }
            var block = leave[1].toInt() and 0xFF
            if (block == 0) block = Int.MAX_VALUE
            val pause = (leave[2].toInt() and 0xFF).let { if (it <= 0x7F) it.toLong() else 1L }.coerceAtLeast(1)
            while (at < body.size && block-- > 0) {
                // one place for a frame in there: the next one must not come before the last is taken out
                clock.sleep(pause)
                frame(b(0x20 or (n++ and 15)), body.copyOfRange(at, minOf(at + 7, body.size)))
                at += 7
            }
        }
    }

    /** The next message, or null. One with a frame missing counts as none. */
    private fun message(until: Long): ByteArray? {
        while (true) {
            val f = wire.receive((until - clock.now()).coerceAtLeast(0)) ?: return null
            when (f[0].toInt() and 0xF0) {
                0x00 -> { val n = f[0].toInt() and 15; if (n in 1..7) return f.copyOfRange(1, 1 + n) }
                0x10 -> {
                    val out = ByteArray(((f[0].toInt() and 15) shl 8) or (f[1].toInt() and 0xFF))
                    if (out.size < 8) continue
                    f.copyInto(out, 0, 2, 8)
                    // a pause of 1 ms between its frames: what its program does unasked
                    if (!wire.send(b(0x30, 0, 1, 0, 0, 0, 0, 0))) return null
                    var at = 6
                    var n = 1
                    while (at < out.size) {
                        val c = wire.receive(GAP_MS) ?: return null
                        if (c[0].toInt() and 0xF0 != 0x20) continue
                        if (c[0].toInt() and 15 != n and 15) return null
                        c.copyInto(out, at, 1, 1 + minOf(7, out.size - at))
                        at += 7; n++
                    }
                    return out
                }
            }
        }
    }

    private fun stock(step: FlashStep, body: ByteArray, timeoutMs: Long = 2000): ByteArray {
        wire.drain()
        send(step, body, ZEROS)
        return answer(step, body, timeoutMs)
    }

    private fun answer(step: FlashStep, body: ByteArray, timeoutMs: Long): ByteArray {
        val until = clock.now() + timeoutMs
        while (true) {
            val m = message(until)
            if (step != FlashStep.LOAD || m == null) FlashLog.say("CAN ${FlashLog.hex(body)} -> ${m?.let(FlashLog::hex) ?: "silence"}")
            if (m == null) throw EcuSilent(step)
            if (m[0] == 0x7F.toByte() && m.size >= 3) { if (m[2] != 0x78.toByte()) throw EcuRefused(step, m[2].toInt() and 0xFF) }
            else if (m[0].toInt() and 0xFF == (body[0].toInt() and 0xFF) or 0x40) return m
        }
    }

    /** The first of two session numbers the ECU agrees to: they differ from one ECU to another. Some refuse the wrong one, some say nothing. */
    private fun session(step: FlashStep, a: Int, b: Int) {
        try { stock(step, b(0x10, a)) } catch (e: FlashTrouble) { if (e !is EcuRefused && e !is EcuSilent) throw e; stock(step, b(0x10, b)) }
    }

    override fun kernel(): String? {
        for (i in 0..1) try { return name(1000) } catch (_: FlashTrouble) {}
        return null
    }

    private fun name(timeoutMs: Long): String = String(ask(KernelCodec.ID, timeoutMs = timeoutMs), Charsets.ISO_8859_1).trimEnd('\u0000')

    override fun identify(): EcuSays {
        var a: ByteArray? = null
        for (i in 0..2) try { a = stock(FlashStep.IDENTIFY, b(0xAA)); break } catch (e: EcuSilent) { if (i == 2) throw e }
        if (a == null || a.size < 9) throw EcuSilent(FlashStep.IDENTIFY)
        val v = try { stock(FlashStep.IDENTIFY, b(0xA8, 0, 0, 0, 0x0E, 0, 0, 0x0F, 0, 0, 0x1C)).takeIf { it.size >= 4 } } catch (_: FlashTrouble) { null }
        return EcuVitals.of(a.copyOfRange(4, 9), v)
    }

    override fun start(family: EcuFamily, kernel: ByteArray, progress: (Float) -> Unit): String {
        require(family.can && family.genuine(kernel))
        session(FlashStep.WAKE, 0x03, 0x43)
        for (i in 0..1) {
            val seed = stock(FlashStep.SEED, b(0x27, 1))
            if (seed.size < 6) throw EcuSilent(FlashStep.SEED)
            try { stock(FlashStep.KEY, b(0x27, 2) + family.cipher.key(seed.copyOfRange(2, 6))); break } catch (e: EcuRefused) { if (i == 1) throw e }
        }
        session(FlashStep.MODE, 0x02, 0x42)
        val p = family.payload(kernel)
        fun three(v: Int) = b(v shr 16, v shr 8, v)
        stock(FlashStep.LOAD, b(0x34, 4, 0x33) + three(family.loadAt) + three(p.size), 3000)
        // FastECU does not insist on an answer to a piece: one that is missing shows in the sum the ECU takes of them all
        var patience = 2000L
        for (at in p.indices step EcuFamily.PIECE) {
            val piece = b(0xB6) + three(family.loadAt + at) + p.copyOfRange(at, at + EcuFamily.PIECE)
            wire.drain()
            send(FlashStep.LOAD, piece, ZEROS)
            try { answer(FlashStep.LOAD, piece, patience) } catch (_: EcuSilent) { patience = 100 }
            progress((at + EcuFamily.PIECE).toFloat() / p.size)
        }
        // FastECU ends with an empty piece behind the last one, and what the ECU makes of that does not matter to it
        val end = b(0xB6) + three(family.loadAt + p.size)
        wire.drain()
        send(FlashStep.LOAD, end, ZEROS)
        try { answer(FlashStep.LOAD, end, 500) } catch (_: EcuSilent) {} catch (_: EcuRefused) {}
        stock(FlashStep.LOAD, b(0x37))
        clock.sleep(100)
        // the program may be faster than the answer to this: whether it runs, it says itself
        try { stock(FlashStep.RUN, b(0x31, 1, 2, 2, 2), 3000) } catch (_: EcuSilent) {}
        clock.sleep(100)
        val name = kernel() ?: throw EcuSilent(FlashStep.RUN)
        if (name != family.kernelName) throw FlashTrouble("в блоке отвечает другая программа: $name")
        return name
    }

    override fun ask(cmd: Int, data: ByteArray, timeoutMs: Long): ByteArray {
        wire.drain()
        send(FlashStep.KERNEL, KernelCodec.frame(cmd, data, sum = false), REST)
        val until = clock.now() + timeoutMs
        while (true) {
            val m = KernelCodec.find(message(until) ?: throw EcuSilent(FlashStep.KERNEL), sum = false) ?: continue
            KernelCodec.data(cmd, m.body)?.let { return it }
        }
    }

    /**
     * The question for its name fits into one frame, which a program waiting for the rest of a command does not take. As long as
     * it does not answer it gets one more frame of [REST].
     */
    override fun unjam(): Boolean {
        repeat(120) {
            try { name(100); return true } catch (_: FlashTrouble) {}
            wire.send(b(0x2F) + REST)
        }
        FlashLog.say("the program does not answer any more")
        return false
    }

    private companion object {
        const val GAP_MS = 500L
        val ZEROS = ByteArray(7)
        /**
         * What may be taken for the rest of any command. Its first frame ends behind the address's first byte, so here come the
         * three others, FF: an erase or a programming at an address there is not is refused. Behind them come the lengths, 0:
         * with FF there too the program would sum up 4 GB, for hours, or read 64 KB over its own code.
         */
        val REST = byteArrayOf(-1, -1, -1, 0, 0, 0, 0)
    }
}

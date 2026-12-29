package kg.forester.sg

import kg.forester.sg.ecuflash.CanWire
import kg.forester.sg.ecuflash.EcuFamily
import kg.forester.sg.ecuflash.FlashClock
import kg.forester.sg.ecuflash.KWire
import kg.forester.sg.ecuflash.KernelCodec
import kg.forester.sg.rom.RomChecksum
import java.io.File
import java.nio.ByteBuffer

/** Time that only goes on when somebody waits. */
class SimClock : FlashClock {
    var t = 0L
    override fun now() = t
    override fun sleep(ms: Long) { t += ms }
}

fun kernelOf(f: EcuFamily): ByteArray = File("src/main/assets/${f.asset}").readBytes()

/** A made-up ROM that fits [f]: no real one may lie in the repository. Its ID is at 2000, like most have it. */
fun simRom(f: EcuFamily, seed: Int = 1, id: String = "A2XX001B"): ByteArray =
    ByteArray(f.romSize).also { b ->
        java.util.Random(seed.toLong()).nextBytes(b)
        id.toByteArray().copyInto(b, 0x2000)
        // a table of sums near the end, as theirs: two areas, the other records off
        val w = ByteBuffer.wrap(b)
        val table = RomChecksum.tableAt(b.size)!!
        for (i in 0 until 17) {
            val r = when (i) { 0 -> 0x8000 to 0x10000; 1 -> 0x10000 to b.size - 0x1000; else -> 0 to 0 }
            w.putInt(table + i * 12, r.first); w.putInt(table + i * 12 + 4, r.second); w.putInt(table + i * 12 + 8, RomChecksum.TOTAL)
        }
        RomChecksum.fix(b)
    }

/** [rom] with one cell changed and its sums put right, as the editor saves it. */
fun edited(rom: ByteArray, at: Int = 0x24000): ByteArray = rom.copyOf().also { it[at] = (it[at].toInt() xor 0x55).toByte(); RomChecksum.fix(it) }

/**
 * What FastECU's own code gives, compiled apart (generate_seed_key and encrypt_payload of its K-line and its CAN class, crc32).
 * The simulator goes by these and by a sum of its own, never by the app's code: a mistake there would otherwise suit both sides.
 */
object Reference {
    private val KLINE = mapOf("00000000" to "2A52F963", "00000001" to "1187E8F6", "12345678" to "E78F1F21", "FFFFFFFF" to "5AD32675",
        "A5C3F00D" to "573C32D2", "80000001" to "59C95ACC", "7F80FF00" to "DAE6D2B6", "DEADBEEF" to "EC4DBBB1")
    private val CAN = mapOf("00000000" to "96712FA4", "00000001" to "EE314EA2", "12345678" to "59A04967", "FFFFFFFF" to "26E6DB59",
        "A5C3F00D" to "F5CAD779", "80000001" to "B0F6A967", "7F80FF00" to "5AEB2BE2", "DEADBEEF" to "B6F52421")
    fun keys(f: EcuFamily) = if (f.can) CAN else KLINE

    /** SHA-256 of each program as it goes over the line: filled up, summed and coded. */
    val UPLOAD = mapOf(EcuFamily.STI04 to "3838fd31100edc6d255ad9608281ef9d28957ba9239da939b2586e1ebe815f7f",
        EcuFamily.STI05 to "568c3dfb7135a2b1f6c7bb1256bd98a51b67c87a74c3f40909f0b94ff44ea694", EcuFamily.CAN to "8645845f6bc2a85acb8d21d64b6a11fdb1cdb121beacf39915771cf0090f7728")

    private val table = LongArray(256).also { t -> for (n in 0..255) { var r = n.toLong(); repeat(8) { val out = r % 2; r /= 2; if (out == 1L) r = r xor 0x5AA5A55AL }; t[n] = r } }
    fun crc(b: ByteArray, from: Int, len: Int): Int {
        var r = 0xFFFFFFFFL
        for (i in from until from + len) r = table[((r xor (b[i].toLong() and 0xFF)) % 256).toInt()] xor (r / 256)
        return (0xFFFFFFFFL - r).toInt()
    }
}

/** The program in the ECU's RAM, written after its source (cmd_parser.c, pl_flash_705x_180nm.c), its weak points included. */
class SimKernel(val family: EcuFamily, val rom: ByteArray) {
    var enabled = false
    val buffer = ByteArray(KernelCodec.PAGE)
    var index = 0
    /** Block starts really erased, in order. */
    val erased = ArrayList<Int>()
    /** Addresses really programmed. */
    val written = ArrayList<Int>()
    /** Commands taken, in order. */
    val commands = ArrayList<Int>()
    /** A cell that can no longer be programmed. */
    var stuck = -1
    /** It says yes to «no writing» and writes all the same. */
    var deaf = false
    /** Questions about more than there is: the real one goes on through all the addresses there can be. */
    var astray = 0
    /** Such an answer was put together over its own code: nothing comes any more. */
    var gone = false
    /** Called with the address of a page just programmed. */
    var programmed: (Int) -> Unit = {}

    private fun u(b: Byte) = b.toInt() and 0xFF
    private fun int(m: ByteArray, at: Int) = (u(m[at]) shl 24) or (u(m[at + 1]) shl 16) or (u(m[at + 2]) shl 8) or u(m[at + 3])
    private fun bytes(v: Int) = ByteArray(4) { (v ushr (24 - 8 * it)).toByte() }
    private fun crc(at: Int, len: Int): Int = if (at < 0 || len < 0 || at.toLong() + len > rom.size) -1 else Reference.crc(rom, at, len)

    /** [m]: a message from its BE EF on, with whatever lies behind it. The answer's body and how long it took. */
    fun answer(m: ByteArray): Pair<ByteArray, Long> {
        val cmd = u(m[4]); val n = (u(m[2]) shl 8) or u(m[3])
        commands += cmd
        val ok = byteArrayOf((cmd or 0x40).toByte())
        fun no(vararg c: Byte) = byteArrayOf(0x7F, cmd.toByte()) + c
        return when (cmd) {
            0x01 -> if (n != 1) no(0x30) to 1 else ok + family.kernelName.toByteArray() + 0 to 1
            0x02 -> if (n != 9) no(0x30) to 1 else ok + bytes(crc(int(m, 5), int(m, 9))) to 40 + (int(m, 9).toLong() and 0xFFFFFFFFL).also { if (it > rom.size) astray++ } / 200
            0x03 -> if (n != 7) no(0x30) to 1 else {
                val at = int(m, 5); val len = (u(m[9]) shl 8) or u(m[10])
                if (len > 0x400) { astray++; gone = true }
                ok + ByteArray(len) { if (at + it in rom.indices) rom[at + it] else 0 } to 1
            }
            0x05 -> ok + bytes(KernelCodec.CHUNK) to 1
            0x06 -> ok + bytes(KernelCodec.PAGE) to 1
            0x20, 0x21 -> { enabled = cmd == 0x20 || deaf; ok to 5 }
            0x25 -> {
                index = 0
                val b = family.blocks.firstOrNull { it.start == int(m, 5) }
                when {
                    n != 5 -> no(0x30) to 1
                    b == null -> no(0x81.toByte()) to 1
                    !enabled -> ok to 1
                    else -> { erased += b.start; rom.fill(0xFF.toByte(), b.start, b.end); ok to 1500 }
                }
            }
            0x22 -> if (n != 5 + KernelCodec.CHUNK) no(0x30) to 1 else {
                m.copyInto(buffer, index, 9, 9 + KernelCodec.CHUNK)
                index = (index + KernelCodec.CHUNK) % KernelCodec.PAGE
                ok to 1
            }
            0x23 -> if (n != 11) no(0x31) to 1 else {
                val len = (u(m[9]) shl 8) or u(m[10])
                if (len > KernelCodec.PAGE) astray++
                val c = Reference.crc(buffer, 0, minOf(len, KernelCodec.PAGE))
                if (c == int(m, 11)) ok to 5 else no(*bytes(c)) to 5
            }
            0x24 -> if (n != 11) no(0x31) to 1 else {
                val at = int(m, 5)
                if (at < 0 || at > rom.size - 1) no(0x82.toByte()) to 1
                else if (at % 128 != 0) no(0x83.toByte()) to 1
                else {
                    if (enabled) {
                        written += at
                        for (i in buffer.indices) if (at + i < rom.size && at + i != stuck) rom[at + i] = (rom[at + i].toInt() and buffer[i].toInt()).toByte()
                        programmed(at)
                    }
                    val same = !enabled || buffer.indices.all { at + it >= rom.size || rom[at + it] == buffer[it] }
                    if (!same) no(0x85.toByte()) to 40
                    else { val c = crc(at, (u(m[9]) shl 8) or u(m[10])); if (c == int(m, 11)) ok to 40 else no(*bytes(c)) to 40 }
                }
            }
            else -> no(0x34) to 1
        }
    }
}

/** An ECU with [rom] in it: its own ROM's side of the way in, then the program in its RAM. */
class SimEcu(val family: EcuFamily, val rom: ByteArray, val id: ByteArray = byteArrayOf(0x3F, 0x12, 0x59, 0x40, 0x06)) {
    var kernel: SimKernel? = null
    /** It ran something that is no program for it: silent until the ignition is switched off. */
    var dead = false
    var rpm = 0
    var volts = 12.6
    var seed = byteArrayOf(0x12, 0x34, 0x56, 0x78)
    /** Another key than the usual one: an ECU locked by a tuner. */
    var locked = false
    /** Requests it says nothing to, though it does what they ask. */
    var silentTo: (ByteArray) -> Boolean = { false }
    /** It knows the sessions 43 and 42 and lets 03 and 02 pass without a word. */
    var otherSessions = false
    /** Every request its own ROM took. */
    val asked = ArrayList<String>()
    var stage = 0
    /** The green test mode connectors: without them a K-line ECU takes no program, neither from its ROM nor from its bootloader. */
    var joined = true
    /** It found no whole ROM at power-on and stays in its bootloader. */
    var boot = false
        private set
    /** The bootloader looks at the line only now and then: so many requests go by unheard. */
    private var unheard = 0
    private val ram = java.util.TreeMap<Int, ByteArray>()
    private var room = 0

    /**
     * The ignition off and on. After a real K-line bootloader (SH7055), run in an emulator: it judges the ROM by its last word
     * alone. Erased, it stays by itself, at 15625 baud and without the SSM; there, it starts the ROM, whole or not.
     */
    fun power() {
        kernel = null; dead = false; stage = 0; boot = false; ram.clear()
        if (family.can) return
        if (rom.takeLast(4).all { it == (-1).toByte() }) { boot = true; stage = 5; unheard = 2 }
        else if (RomChecksum.state(rom) == RomChecksum.State.BAD) dead = true
    }

    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun u(x: Byte) = x.toInt() and 0xFF
    private fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it) }
    private fun three(m: ByteArray, at: Int) = (u(m[at]) shl 16) or (u(m[at + 1]) shl 8) or u(m[at + 2])

    /** The answer's body, or null when it says nothing. */
    fun stock(m: ByteArray): ByteArray? {
        if (unheard > 0) { unheard--; return null }
        asked += m.take(3).joinToString(" ") { "%02X".format(it) }
        if (otherSessions && m[0] == 0x10.toByte()) { if (m[1] == 3.toByte() || m[1] == 2.toByte()) return null; stage = if (m[1] == 0x43.toByte()) 2 else 5; return b(0x50, u(m[1])) }
        return does(m).takeIf { !silentTo(m) }
    }

    private fun does(m: ByteArray): ByteArray {
        fun no(code: Int) = b(0x7F, u(m[0]), code)
        if (boot && u(m[0]) !in listOf(0x34, 0x36, 0x31)) return no(0x10)
        return when (u(m[0])) {
            0xBF -> b(0xFF, 0xA2, 0x10, 0x11) + id + b(0x73, 0xFA)
            0xAA -> b(0xEA, 0xA2, 0x10, 0x11) + id + b(0x73, 0xFA)
            0xA8 -> b(0xE8) + ByteArray((m.size - 2) / 3) { i ->
                when (three(m, 2 + i * 3)) { 0x0E -> (rpm * 4 shr 8).toByte(); 0x0F -> (rpm * 4).toByte(); 0x1C -> Math.round(volts / .08).toByte(); else -> 0 }
            }
            0x81 -> { stage = 1; b(0xC1, 0xEF, 0x8F) }
            0x83 -> if (stage < 1) no(0x22) else { stage = 2; b(0xC3, 0x00) }
            0x09 -> b(0x49, u(m[1]))
            0x10 -> when (u(m[1])) {
                0x03 -> { stage = 2; b(0x50, 0x03) }
                0x43 -> no(0x12)
                0x85, 0x02 -> if (stage < 4) no(0x33) else { stage = 5; b(0x50, u(m[1])) }
                else -> no(0x12)
            }
            0x27 -> if (stage < 2) no(0x22) else if (u(m[1]) == 1) { stage = 3; b(0x67, 1) + seed } else {
                val right = stage == 3 && !locked && hex(m.copyOfRange(2, 6)) == Reference.keys(family).getValue(hex(seed))
                if (right) { stage = 4; b(0x67, 2) } else { stage = 2; no(0x35) }
            }
            0x34 -> {
                val at = if (family.can) three(m, 3) else three(m, 1)
                room = if (family.can) three(m, 6) else three(m, 5)
                if (!family.can && !joined) no(0x10) else if (stage < 5) no(0x33) else if (at != (family.loadAt and 0xFFFFFF)) no(0x42) else { stage = 6; ram.clear(); if (family.can) b(0x74, 0x20, 0, 0x84) else b(0x74, 0x84) }
            }
            0x36, 0xB6 -> if (stage != 6) no(0x24) else { ram[three(m, 1)] = m.copyOfRange(4, m.size); b(u(m[0]) or 0x40) }
            0x37 -> if (stage != 6) no(0x24) else b(0x77)
            0x31 -> if (stage != 6) no(0x24) else { run(); b(0x71) + m.copyOfRange(1, m.size) }
            else -> no(0x11)
        }
    }

    private fun run() {
        val coded = ram.values.fold(ByteArray(0)) { a, x -> a + x }
        val whole = ram.keys.zip(ram.values).fold((family.loadAt and 0xFFFFFF) as Int?) { at, (a, x) -> if (at == a) a + x.size else null } != null
        if (whole && coded.size == room && EcuFamily.sha(coded) == Reference.UPLOAD[family]) kernel = SimKernel(family, rom) else dead = true
    }
}

/** What comes back, each piece not before its time. */
private class Out<T>(val clock: SimClock) {
    val q = ArrayDeque<Pair<Long, T>>()
    fun put(at: Long, v: T) { q.addLast(maxOf(at, q.lastOrNull()?.first ?: 0L) to v) }
    fun take(timeoutMs: Long): T? {
        val h = q.firstOrNull()
        if (h == null || h.first > clock.t + timeoutMs) { clock.t += timeoutMs; return null }
        q.removeFirst(); clock.t = maxOf(clock.t, h.first)
        return h.second
    }
    fun drain() { while (q.isNotEmpty() && q.first().first <= clock.t) q.removeFirst() }
}

/** The K-line to [ecu] through a cable that hears itself ([echo]), as a KKL does. */
class SimKLine(val ecu: SimEcu, val clock: SimClock, val echo: Boolean = true) : KWire {
    private val out = Out<Int>(clock)
    private var baud = 4800
    private var ecuBaud = 4800
    /** What becomes of a byte on its way to the ECU and back: another one, or null for lost. */
    var there: (Int) -> Int? = { it }
    var back: (Int) -> Int? = { it }
    private var got = ByteArray(0)
    private var last = 0L
    private var busy = 0L

    override fun baud(b: Int) { baud = b }
    override fun drain() = out.drain()
    override fun read(timeoutMs: Long): Int = out.take(timeoutMs) ?: -1

    override fun write(b: ByteArray) {
        for (x in b) {
            clock.t += if (baud < 20000) 1 else 0
            if (echo) out.put(clock.t, x.toInt() and 0xFF)
            val v = there(x.toInt() and 0xFF) ?: continue
            if (ecu.dead || clock.t < busy) continue
            hear(v)
        }
        clock.t += b.size * 10_000L / baud
    }

    private fun send(frame: ByteArray, took: Long) {
        busy = clock.t + took
        for (x in frame) back(x.toInt() and 0xFF)?.let { out.put(busy, it) }
    }

    private fun hear(v: Int) {
        val kernel = ecu.kernel
        ecuBaud = when { kernel != null -> 62500; ecu.stage >= 5 -> 15625; else -> 4800 }
        // a byte at another speed is a framing error: whatever was begun is dropped
        if (baud != ecuBaud || clock.t - last > 4000) got = ByteArray(0)
        last = clock.t
        if (baud != ecuBaud) return
        got += v.toByte()
        if (kernel != null) {
            // kline_get_message: two header bytes, the length, then as many as it says and the sum
            if (got.size == 1 && v != 0xBE || got.size == 2 && v != 0xEF) { got = ByteArray(0); return }
            if (got.size < 5) return
            val n = ((got[2].toInt() and 0xFF) shl 8) or (got[3].toInt() and 0xFF)
            if (got.size < maxOf(n, 1) + 5) { if (got.size > 0x1100) got = ByteArray(0); return }
            val m = got; got = ByteArray(0)
            if (KernelCodec.sum(m, 0, m.size - 1) != m.last()) return
            val (body, took) = kernel.answer(m + ByteArray(16))
            if (kernel.gone) { ecu.dead = true; return }
            send(KernelCodec.frame(body[0].toInt() and 0xFF, body.copyOfRange(1, body.size), sum = true), took)
        } else {
            while (got.isNotEmpty() && got[0] != 0x80.toByte()) got = got.copyOfRange(1, got.size)
            if (got.size < 4 || got.size < 5 + (got[3].toInt() and 0xFF)) return
            val m = got; got = ByteArray(0)
            if (m[1] != 0x10.toByte() || m[2] != 0xF0.toByte() || KernelCodec.sum(m, 0, m.size - 1) != m.last()) return
            val a = ecu.stock(m.copyOfRange(4, m.size - 1)) ?: return
            val f = byteArrayOf(0x80.toByte(), 0xF0.toByte(), 0x10, a.size.toByte()) + a
            send(f + KernelCodec.sum(f, 0, f.size), 20)
        }
    }
}

/** The CAN bus to [ecu]. Frames have a sum of their own there: one comes right or not at all. */
class SimCan(val ecu: SimEcu, val clock: SimClock) : CanWire {
    private val out = Out<ByteArray>(clock)
    /** False: this frame is lost, on the way to the ECU and back. */
    var there: (ByteArray) -> Boolean = { true }
    var back: (ByteArray) -> Boolean = { true }
    private var msg = ByteArray(0)
    private var want = 0
    private var sn = 1
    private var tail = ArrayDeque<ByteArray>()
    private var busy = 0L
    val stalled: Boolean get() = want > 0

    override fun drain() = out.drain()
    override fun receive(timeoutMs: Long): ByteArray? {
        // the program in RAM waits for nobody: what is left of its answer comes by itself
        if (out.q.isEmpty() && ecu.kernel != null) release()
        return out.take(timeoutMs)
    }

    private fun put(f: ByteArray, at: Long = clock.t) { val p = f.copyOf(8); if (back(p)) out.put(at, p) }
    private fun release() { while (tail.isNotEmpty()) put(tail.removeFirst(), busy) }

    private fun reply(body: ByteArray, took: Long) {
        busy = clock.t + took
        tail.clear()
        if (body.size <= 7) { put(byteArrayOf(body.size.toByte()) + body, busy); return }
        put(byteArrayOf((0x10 or (body.size shr 8)).toByte(), body.size.toByte()) + body.copyOf(6), busy)
        var at = 6; var n = 1
        while (at < body.size) { tail.addLast(byteArrayOf((0x20 or (n++ and 15)).toByte()) + body.copyOfRange(at, minOf(at + 7, body.size))); at += 7 }
    }

    override fun send(frame: ByteArray): Boolean {
        require(frame.size == 8) { "a frame of ${frame.size}" }
        clock.t += 1
        if (!there(frame) || ecu.dead || clock.t < busy && tail.isEmpty()) return true
        val kernel = ecu.kernel
        val kind = frame[0].toInt() and 0xF0
        when {
            // can_get_message in the middle of a long one: no numbers looked at, nothing else taken, no end to the waiting
            want > 0 && kernel != null -> {
                if (kind == 0x20) take(frame, kernel) else if (kind == 0x30) put(frame)
            }
            kind == 0x30 -> { if (kernel != null) put(frame); release() }
            kind == 0x00 -> { want = 0; done(frame.copyOfRange(1, 8), frame[0].toInt() and 15, kernel) }
            kind == 0x10 -> {
                want = ((frame[0].toInt() and 15) shl 8) + (frame[1].toInt() and 0xFF) - 6
                msg = frame.copyOfRange(2, 8); sn = 1
                put(byteArrayOf(0x30, 0, 0))
            }
            kind == 0x20 && want > 0 -> if ((frame[0].toInt() and 15) == (sn and 15)) { sn++; take(frame, null) } else want = 0
        }
        return true
    }

    private fun take(frame: ByteArray, kernel: SimKernel?) {
        val n = minOf(7, want)
        msg += frame.copyOfRange(1, 1 + n); want -= n
        if (want == 0) done(msg, msg.size, kernel)
    }

    private fun done(m: ByteArray, n: Int, kernel: SimKernel?) {
        if (kernel == null) { ecu.stock(m.copyOf(n))?.let { reply(it, 10) }; return }
        if (m[0] != 0xBE.toByte() || m[1] != 0xEF.toByte()) { reply(KernelCodec.frame(0x7F, byteArrayOf(0x35) + m.copyOf(16), sum = false), 1); return }
        val (body, took) = kernel.answer(m + ByteArray(16))
        if (kernel.gone) { ecu.dead = true; return }
        reply(KernelCodec.frame(body[0].toInt() and 0xFF, body.copyOfRange(1, body.size), sum = false), took)
    }
}

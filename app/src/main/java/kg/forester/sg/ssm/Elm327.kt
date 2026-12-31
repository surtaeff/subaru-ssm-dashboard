package kg.forester.sg.ssm

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * ELM327-compatible OBD adapter (Bluetooth "OBD2" dongles and their clones) on any byte stream:
 * "AT…" commands and hex requests end with CR, every answer ends with the '>' prompt.
 *
 * Limits that shape the SSM transports below: the ELM sends at most one CAN frame / 7 data bytes per
 * request, so a read carries one address at a time.
 */
class Elm327(private val input: InputStream, private val output: OutputStream, private val link: Closeable) {
    var version = ""
        private set

    // what the link did, for the journal's line when it breaks (see [story])
    private val sinceMs = System.nanoTime() / 1_000_000
    @Volatile private var sent = 0
    @Volatile private var answers = 0
    @Volatile private var answeredMs = 0L
    @Volatile private var lastLine = ""

    /**
     * It began a connection of its own («BUS INIT») where ATBI had told it not to: a clone that only says OK to it. The
     * ECU then gets another protocol's greeting instead of SSM's request, and no SSM goes over the K-line through it.
     */
    @Volatile var ignoresBypass = false
        private set

    /** What came for a request sent after ATBI, whole or cut off by the time. */
    fun afterBypass(got: String) {
        if (ignoresBypass || !got.contains("BUS INIT", true)) return
        ignoresBypass = true
        SsmTrace.log("ELM ($version): begins a connection of its own in spite of ATBI, no SSM on the K-line through it", keep = true)
    }

    /** The link has carried answers for a while: when it breaks it is a dropout, not an adapter that won't have us. */
    val held: Boolean get() = answers > 0 && answeredMs - sinceMs > 10_000

    /**
     * How the link went until now, for the journal when it breaks: at once or after a while, in the middle of the poll
     * or after a silence, on which command. The owner of 88UNQXJP saw «Broken pipe» again and again, and nothing told why.
     */
    fun story(nowMs: Long = System.nanoTime() / 1_000_000): String {
        fun s(ms: Long) = "%.1f s".format(java.util.Locale.US, ms / 1000.0)
        return "up ${s(nowMs - sinceMs)}, $sent sent, $answers answered, " +
            (if (answers > 0) "the last answer ${s(nowMs - answeredMs)} before" else "never an answer") +
            (if (lastLine.isNotEmpty()) ", last sent $lastLine" else "")
    }

    /**
     * Throws [ElmTimeout] when the link is up but nothing answers as an ELM327, any other IOException when the link went
     * (service.BtLinkPlan.classify tells them apart).
     */
    fun open() {
        try {
            start()
        } catch (e: ElmTimeout) {
            // a Bluetooth link the other end has closed may show no bytes instead of an error: only a write tells
            output.write("\r".toByteArray()); output.flush()
            throw e
        }
    }

    private fun start() {
        // wake it up and let the answer to the empty line (a prompt, "?" or a repeat) arrive, however slow the link
        output.write("\r".toByteArray()); output.flush()
        val deadline = System.currentTimeMillis() + 1500
        while (System.currentTimeMillis() < deadline) {
            if (input.available() > 0) {
                val c = input.read()
                if (c < 0) throw IOException("ELM327: связь потеряна")
                if (c == '>'.code) break
            } else Thread.sleep(10)
        }
        Thread.sleep(50)
        drain()
        version = cmd("ATZ", 4000).lines().lastOrNull { it.contains("ELM", true) || it.contains("STN", true) }?.trim() ?: "?"
        Thread.sleep(100) // some clones print a second banner after the reset
        drain()
        cmd("ATE0"); cmd("ATL0"); cmd("ATS0")
        cmd("ATAT1") // adaptive timing
        cmd("ATST FF") // wait up to ~1 s for an answer
    }

    /** Sends one line and returns everything up to the prompt, without the prompt. */
    @Synchronized
    fun cmd(line: String, timeoutMs: Long = 2500): String {
        drain() // a late or unasked-for answer must not be taken for this one's
        SsmTrace.log(">> $line")
        lastLine = line
        sent++
        output.write((line + "\r").toByteArray(Charsets.US_ASCII))
        output.flush()
        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (input.available() > 0) {
                val c = input.read()
                if (c < 0) throw IOException("ELM327: связь потеряна")
                if (c == '>'.code) {
                    val r = sb.toString().replace("\u0000", "").trim()
                    SsmTrace.log("<< ${r.replace('\r', '|')}")
                    answers++
                    answeredMs = System.nanoTime() / 1_000_000
                    return r
                }
                sb.append(c.toChar())
            } else {
                Thread.sleep(4)
            }
        }
        SsmTrace.log("<< timeout: ${sb.toString().trim().replace('\r', '|')}")
        throw ElmTimeout("ELM327: нет ответа на «$line»", sb.toString())
    }

    private fun drain() {
        var stale = 0
        while (input.available() > 0) { input.read(); stale++ }
        if (stale > 0) SsmTrace.log("(dropped $stale stale bytes)")
    }

    fun close() {
        runCatching { link.close() }
    }

    companion object {
        private val errors = listOf("NO DATA", "ERROR", "?", "STOPPED", "UNABLE", "BUS BUSY", "FB ERROR", "DATA ERROR", "BUFFER FULL")

        fun isError(r: String) = r.isEmpty() || errors.any { r.contains(it, true) }

        fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it.toInt() and 0xFF) }

        /**
         * Hex text to bytes; anything that is not hex (an "OK", a message) gives an empty array, and so does an odd
         * number of digits: a character was lost on the way, and every byte after it would be another number.
         */
        fun bytes(h: String): ByteArray {
            val s = h.filter { it.isLetterOrDigit() }
            if (s.length % 2 != 0 || s.any { it !in "0123456789ABCDEFabcdef" }) return ByteArray(0)
            return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        }
    }
}

/** SSM over CAN through an ELM327: 500 kbit/s 11-bit (ATSP6), ECU 7E0/7E8, TCU 7E1/7E9. */
/** No answer within the time: the adapter or the car is slow or silent, the link itself may still be up. */
class ElmTimeout(message: String, val got: String = "") : IOException(message)

class ElmCanTransport(private val elm: Elm327) : SsmTransport {
    override val name = "ELM327, CAN"
    override val isCan = true
    override val maxReadAddrs = 1 // A8 00 + one 3-byte address fills the single frame
    private var dest = -1
    /**
     * A read of one address gets one frame back, and the ELM327 (v1.3 on) takes a digit after the bytes for how many
     * answers to wait for: it gives the answer as soon as that one has come instead of waiting out its timeout for
     * more. With one request per address that wait was in every one of them (VWBNW9VF: 95 ms each, 2.8 s a round).
     * Null until tried, false for good once the adapter refuses it («?»).
     */
    private var countTaken: Boolean? = null

    fun open() {
        elm.cmd("ATSP6"); elm.cmd("ATCAF1"); elm.cmd("ATH0")
    }

    override fun exchange(dest: Int, body: ByteArray): ByteArray? {
        if (body.size > 7) return null
        if (dest != this.dest) {
            val tx = if (dest == SsmClient.TCU) "7E1" else "7E0"
            val rx = if (dest == SsmClient.TCU) "7E9" else "7E8"
            elm.cmd("ATSH$tx"); elm.cmd("ATCRA$rx")
            this.dest = dest
        }
        val one = oneFrame(body) && countTaken != false
        val plain = { runCatching { elm.cmd(Elm327.hex(body), 3000) }.getOrNull() }
        var r = runCatching { elm.cmd(Elm327.hex(body) + if (one) " 1" else "", 3000) }.getOrNull()
        if (one && countTaken == null) {
            when {
                // no prompt at all, a refusal, or no answer only with the digit: once without it. An answer then puts it
                // down to the digit (a clone that hangs on it, or takes it but gives up too soon); none either and the
                // ECU is just silent, the digit tried again later
                r == null || r.trim() == "?" || Elm327.isError(r) -> {
                    val refused = r?.trim() == "?"
                    r = plain() ?: return null
                    if (refused || !Elm327.isError(r)) {
                        countTaken = false
                        SsmTrace.log("ELM: no answer count after the request, waiting out its timeout")
                    }
                }
                else -> {
                    countTaken = true
                    SsmTrace.log("ELM: answer count taken, no wait after each answer")
                }
            }
        }
        if (r == null) return null
        if (Elm327.isError(r)) return null
        return parse(r)?.takeUnless { it.isNotEmpty() && it[0] == 0x7F.toByte() }
    }

    /** A8 00 and one address: E8 and one byte come back, a single frame. */
    private fun oneFrame(body: ByteArray) = body.size == 5 && body[0] == 0xA8.toByte() && body[1] == 0x00.toByte()

    /** Single frame: one hex line. Multi-frame (ATCAF1): a length line, then "0:…", "1:…" lines. */
    private fun parse(r: String): ByteArray? {
        val lines = r.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("SEARCHING", true) }
        if (lines.isEmpty()) return null
        if (lines.any { it.length > 2 && it[1] == ':' }) {
            val len = lines.first().takeIf { !it.contains(':') }?.toIntOrNull(16) ?: return null
            val data = lines.filter { it.contains(':') }.joinToString("") { it.substringAfter(':') }
            return Elm327.bytes(data).takeIf { it.size >= len }?.copyOf(len)
        }
        return Elm327.bytes(lines.first()).takeIf { it.isNotEmpty() }
    }

    override fun close() {}
}

/**
 * SSM2 on the K-line through an ELM327 (experimental): ISO 9141 at 4800 baud without the slow init
 * (ATIB48 + ATBI, genuine ELM v1.4+; many clones ignore them). The ELM adds the header 80 <dest> F0 and a
 * sum checksum, which is exactly SSM's.
 */
class ElmKLineTransport(private val elm: Elm327) : SsmTransport {
    override val name = "ELM327, K-Line"
    override val isCan = false
    override val maxReadAddrs = 1 // length byte + A8 00 + one address = 6 of the 7 bytes
    private var dest = -1

    fun open() {
        elm.cmd("ATSP3"); elm.cmd("ATIB48"); elm.cmd("ATH1")
        runCatching { elm.cmd("ATBI") }
    }

    override fun exchange(dest: Int, body: ByteArray): ByteArray? {
        if (body.size > 6) return null
        if (dest != this.dest) {
            elm.cmd("ATSH80%02XF0".format(dest))
            this.dest = dest
        }
        val r = runCatching { elm.cmd(Elm327.hex(byteArrayOf(body.size.toByte()) + body), 3000) }
            .onFailure { if (it is ElmTimeout) elm.afterBypass(it.got) }.getOrNull() ?: return null
        elm.afterBypass(r)
        if (Elm327.isError(r)) return null
        val all = Elm327.bytes(r.replace("\r", "").replace("\n", ""))
        for (i in 0..all.size - 4) {
            if (all[i] == 0x80.toByte() && all[i + 1] == 0xF0.toByte() && all[i + 2] == dest.toByte()) {
                val len = all[i + 3].toInt() and 0xFF
                if (i + 4 + len <= all.size) return all.copyOfRange(i + 4, i + 4 + len)
            }
        }
        return null
    }

    override fun close() {}
}

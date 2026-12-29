package kg.forester.sg.ecuflash

/**
 * The messages of the program running in the ECU's RAM: BE EF, the length in two bytes, the command and its data, and on the
 * K-line the sum of all that. An answer carries the command with 40 added, a refusal 7F, the command and a code.
 */
object KernelCodec {
    const val ID = 0x01; const val CRC = 0x02; const val READ = 0x03; const val MESSAGE = 0x05; const val BLOCK = 0x06
    /** Real writing on; off: an erase only says it was done. */
    const val ENABLE = 0x20; const val DISABLE = 0x21
    const val BUFFER = 0x22; const val VALIDATE = 0x23; const val COMMIT = 0x24; const val ERASE = 0x25

    /** What goes into the buffer at a time, and what the buffer holds: programmed as a whole. */
    const val CHUNK = 0x200
    const val PAGE = 0x1000
    /** Read at a time. */
    const val SHEET = 0x400
    private const val LONGEST = PAGE + 16

    /** [body]: the command and what follows it; [end]: where the next message may begin. */
    class Frame(val body: ByteArray, val end: Int)

    fun frame(cmd: Int, data: ByteArray = ByteArray(0), sum: Boolean): ByteArray {
        val n = data.size + 1
        val f = ByteArray(4 + n + if (sum) 1 else 0)
        f[0] = 0xBE.toByte(); f[1] = 0xEF.toByte(); f[2] = (n shr 8).toByte(); f[3] = n.toByte(); f[4] = cmd.toByte()
        data.copyInto(f, 5)
        if (sum) f[f.size - 1] = sum(f, 0, f.size - 1)
        return f
    }

    fun sum(b: ByteArray, from: Int, to: Int): Byte { var s = 0; for (i in from until to) s += b[i]; return s.toByte() }

    /** The first whole and undamaged message in [b], whatever lies before it. */
    fun find(b: ByteArray, sum: Boolean): Frame? {
        for (i in 0..b.size - 5) {
            if (b[i] != 0xBE.toByte() || b[i + 1] != 0xEF.toByte()) continue
            val n = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            val end = i + 4 + n
            if (n !in 1..LONGEST || end + (if (sum) 1 else 0) > b.size) continue
            if (sum && sum(b, i, end) != b[end]) continue
            return Frame(b.copyOfRange(i + 4, end), if (sum) end + 1 else end)
        }
        return null
    }

    /** How many bytes there must be before [find] can find anything in [b]: no use looking at every one that comes. */
    fun needs(b: ByteArray, sum: Boolean): Int {
        for (i in 0..b.size - 4) if (b[i] == 0xBE.toByte() && b[i + 1] == 0xEF.toByte()) {
            val n = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            if (n in 1..LONGEST) return maxOf(b.size + 1, i + 4 + n + if (sum) 1 else 0)
        }
        return b.size + 1
    }

    /** What [body] is to the question [cmd]: its data, null when it answers something else, a [KernelRefused] when it is a no. */
    fun data(cmd: Int, body: ByteArray): ByteArray? = when {
        body[0].toInt() and 0xFF == cmd or 0x40 -> body.copyOfRange(1, body.size)
        body.size >= 3 && body[0] == 0x7F.toByte() && body[1].toInt() and 0xFF == cmd -> throw KernelRefused(cmd, body.copyOfRange(2, body.size))
        else -> null
    }

    /** The program's own sum: made like the usual CRC-32, but with another polynomial, so the system's CRC32 does not fit. */
    fun crc32(b: ByteArray, from: Int = 0, len: Int = b.size): Int {
        var c = -1
        for (i in from until from + len) c = (c ushr 8) xor CRC_TABLE[(c xor b[i].toInt()) and 0xFF]
        return c.inv()
    }

    private val CRC_TABLE = IntArray(256) { n -> (0..7).fold(n) { c, _ -> if (c and 1 != 0) (c ushr 1) xor 0x5AA5A55A else c ushr 1 } }
}

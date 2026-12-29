package kg.forester.sg.ecuflash

import java.nio.ByteBuffer
import java.security.MessageDigest

/** A part of the flash that is erased as a whole. */
class FlashBlock(val start: Int, val size: Int) {
    val end: Int get() = start + size
    override fun toString() = "%06X-%06X".format(start, end - 1)
}

private const val K = 0x400
private val SH7055 = List(8) { 4 * K } + 32 * K + List(7) { 64 * K }
private val SH7058 = List(8) { 4 * K } + 96 * K + List(7) { 128 * K }

/**
 * The ECUs that can be read and written, by the «flashmethod» and «memmodel» of their definition: nothing else is tried.
 * [asset]: the program that runs in the ECU's RAM meanwhile, FastECU's own file, unchanged, known by [sha256] and sent to [loadAt].
 */
enum class EcuFamily(val method: String, val chip: String, private val sizes: List<Int>, val can: Boolean, val asset: String, val sha256: String, val loadAt: Int,
    /** What the program calls itself once it runs: another one there, or one for another chip, is not worked with. */
    val kernelName: String) {
    STI04("sti04", "SH7055", SH7055, false, "ecuflash/ssmk_kline_sh7055.bin", "d5a95659e666b97b5df08fd0ac8e6eeee6f89fb7809466ca5d9178682668c93d", 0xFFFF6004.toInt(), "FastECU Subaru SH7055 K-Line Kernel v1.00"),
    STI05("sti05", "SH7058", SH7058, false, "ecuflash/ssmk_kline_sh7058.bin", "ba3f803a8f0bbca55cc84040dc74311d7918e2d96c32dfed9a3f906d8504c931", 0xFFFF3000.toInt(), "FastECU Subaru SH7058 K-Line Kernel v1.00"),
    CAN("subarucan", "SH7058", SH7058, true, "ecuflash/ssmk_can_tp_sh7058.bin", "8952e54eb6c5dab36d60500676276b0067f12287f560efab7a8f198640b290fb", 0xFFFF3000.toInt(), "FastECU Subaru SH7058 iso15765 Kernel v1.00");

    val blocks: List<FlashBlock> = sizes.runningFold(FlashBlock(0, 0)) { b, n -> FlashBlock(b.end, n) }.drop(1)
    val romSize: Int = sizes.sum()

    /**
     * [some] of the blocks with the last one among them. A K-line ECU takes the ROM's last word for the sign that there is one,
     * and looks at nothing else: whatever is written, that word goes first and comes back last ([EcuFlasher.write]).
     */
    fun withLast(some: List<FlashBlock>): List<FlashBlock> = if (some.isEmpty() || some.any { it === blocks.last() }) some else some + blocks.last()
    val cipher: DensoCipher get() = if (can) DensoCipher.CAN else DensoCipher.KLINE

    fun genuine(kernel: ByteArray): Boolean = sha(kernel) == sha256

    /** [kernel] as the ECU takes it: filled up to whole pieces, its last bytes making the sum the ECU looks for, coded. */
    fun payload(kernel: ByteArray): ByteArray {
        val sum = if (can) 4 else 2
        val whole = if (can) PIECE else 4
        val p = kernel.copyOf((kernel.size + sum + whole - 1) / whole * whole)
        val w = ByteBuffer.wrap(p)
        val rest = (0 until p.size / 4).sumOf { w.getInt(it * 4) }
        if (can) w.putInt(p.size - 4, 0x5AA5A55A - rest) else w.putShort(p.size - 2, (0x5AA5 - rest).toShort())
        return cipher.encrypt(p)
    }

    companion object {
        /** The ECU's own bootloader and its ID lie below: never erased, so whatever happens above, they stay. */
        const val BOOT = 0x8000
        /** The program goes into the ECU in pieces of this many bytes. */
        const val PIECE = 128

        fun of(method: String, memmodel: String): EcuFamily? = entries.firstOrNull { it.method.equals(method, true) && it.chip.equals(memmodel, true) }
        fun sha(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    }
}

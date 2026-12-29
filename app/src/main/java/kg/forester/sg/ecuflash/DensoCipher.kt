package kg.forester.sg.ecuflash

/**
 * The cipher a Denso ECU of these families asks for: the key to its seed (16 rounds) and the program sent into its RAM
 * (4 rounds). The figures are those of FastECU (github.com/miikasyvanen/FastECU, GPL-3), the code is written anew.
 */
class DensoCipher private constructor(private val key: IntArray, private val payload: IntArray) {
    fun key(seed: ByteArray): ByteArray { require(seed.size == 4); return words(seed, key) }
    fun encrypt(plain: ByteArray): ByteArray = words(plain, payload)
    fun decrypt(coded: ByteArray): ByteArray = words(coded, payload.reversedArray())

    companion object {
        /** The two ways in have figures of their own: with the other's key the ECU does not let anybody in. */
        val KLINE = DensoCipher(intArrayOf(0x88F0, 0x6E74, 0x6B70, 0x3563, 0x9D34, 0xDBA3, 0x503D, 0xAFB8, 0x3608, 0x834F, 0x3382, 0x7CA3, 0x437D, 0x72EB, 0x33BC, 0x53DA),
            intArrayOf(0x7856, 0xCE22, 0xF513, 0x6E86))
        val CAN = DensoCipher(intArrayOf(0x862B, 0x3ECC, 0x8961, 0x1895, 0x93F9, 0x4B75, 0x7F4A, 0xB046, 0x5E71, 0xFD21, 0x35F4, 0xAD6B, 0x9EA5, 0x201C, 0x4625, 0x78B1),
            intArrayOf(0xC85B, 0x32C0, 0xE282, 0x92A0))
        private val NIBBLES = intArrayOf(0x5, 0x6, 0x7, 0x1, 0x9, 0xC, 0xD, 0x8, 0xA, 0xD, 0x2, 0xB, 0xF, 0x4, 0x0, 0x3,
            0xB, 0x4, 0x6, 0x0, 0xF, 0x2, 0xD, 0x9, 0x5, 0xC, 0x1, 0xA, 0x3, 0xD, 0xE, 0x8)

        private fun word(w: Int, rounds: IntArray): Int {
            var v = w
            for (k in rounds) {
                val low = v and 0xFFFF
                val i = (low xor k).let { it or (it shl 16) }
                var key = 0
                for (n in 0..3) key += NIBBLES[(i ushr (4 * n)) and 0x1F] shl (4 * n)
                key = ((key ushr 3) + (key shl 13)) and 0xFFFF
                v = (key xor (v ushr 16)) + (low shl 16)
            }
            return (v ushr 16) or (v shl 16)
        }

        private fun words(b: ByteArray, rounds: IntArray): ByteArray {
            require(b.size % 4 == 0) { "${b.size} bytes are not whole words" }
            val from = java.nio.ByteBuffer.wrap(b)
            val to = java.nio.ByteBuffer.allocate(b.size)
            while (from.hasRemaining()) to.putInt(word(from.int, rounds))
            return to.array()
        }
    }
}

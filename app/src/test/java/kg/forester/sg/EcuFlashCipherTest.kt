package kg.forester.sg

import kg.forester.sg.ecuflash.DensoCipher
import kg.forester.sg.ecuflash.EcuFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The key and the payload of the way into a Denso ECU. The figures come from the reference program's own C code, compiled apart. */
class EcuFlashCipherTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun ByteArray.hex() = joinToString("") { "%02X".format(it) }

    /** Over CAN the ECU wants other keys than over the K-line. */
    @Test fun theKeyToEverySeedIsTheReferencesOwn() {
        for (f in EcuFamily.entries) for ((seed, key) in Reference.keys(f)) assertEquals("${f.name} seed $seed", key, f.cipher.key(hex(seed)).hex())
    }

    private val plain = ByteArray(64) { (it * 37 + 11).toByte() }
    private val coded = mapOf(
        DensoCipher.KLINE to "98778134AC4534FBBDB6B800D62A9091C9D1618E4F79341B64BF0088A1B4D07D603247F5AFD2267F475E982CB8F5C39C037B273BC3DE782CB60786DD8CBABC75",
        DensoCipher.CAN to "D4747BA282E1967E0753AA124DB263D479C201DCB0379E1D96BDB08300A69FD0F77A000E2CD579B5F8B1924B073689E7D934BDFAB1C68E7B5918A795EC74A411")

    @Test fun thePayloadIsCodedAsTheReferenceDoes() { for ((c, text) in coded) assertEquals(text, c.encrypt(plain).hex()) }
    @Test fun theCodedPayloadReadsBack() { for ((c, text) in coded) assertEquals(plain.hex(), c.decrypt(hex(text)).hex()) }

    /** The whole program as FastECU would send it, to the last byte. */
    @Test fun theProgramGoesOutAsTheReferenceSendsIt() {
        for (f in EcuFamily.entries) assertEquals(f.name, Reference.UPLOAD[f], EcuFamily.sha(f.payload(kernelOf(f))))
    }

    /** Half a word would be lost without a trace. */
    @Test fun onlyWholeWordsAreCoded() {
        for (c in coded.keys) assertNotEquals(null, runCatching { c.encrypt(ByteArray(6)) }.exceptionOrNull())
    }
}

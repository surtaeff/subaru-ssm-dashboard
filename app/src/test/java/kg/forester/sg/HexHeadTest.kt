package kg.forester.sg

import kg.forester.sg.ssm.SsmTrace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HexHeadTest {
    @Test fun shortStaysWhole() = assertEquals("80 10 F0", SsmTrace.hexHead(byteArrayOf(0x80.toByte(), 0x10, 0xF0.toByte())))

    @Test fun aFloodIsCut() {
        val s = SsmTrace.hexHead(ByteArray(925_102), 4)
        assertEquals("00 00 00 00 … (+925098 bytes)", s)
        assertTrue(SsmTrace.hexHead(ByteArray(1_000_000)).length < 2000)
    }
}

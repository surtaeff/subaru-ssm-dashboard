package kg.forester.sg

import kg.forester.sg.service.Tpms
import org.junit.Assert.assertEquals
import org.junit.Test

class TpmsRetryTest {
    @Test fun aFailedScanIsTriedAgainSoonThenSeldom() {
        assertEquals(10_000L, Tpms.retryDelay(1))
        assertEquals(30_000L, Tpms.retryDelay(2))
        assertEquals(60_000L, Tpms.retryDelay(3))
        assertEquals(5 * 60_000L, Tpms.retryDelay(4))
        assertEquals(5 * 60_000L, Tpms.retryDelay(40))
    }
}

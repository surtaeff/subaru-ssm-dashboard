package kg.forester.sg

import kg.forester.sg.ui.DtcDemo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The independent review of wip/uxfix, #24: what it found, fixed. */
class UxReviewDtcTest {
    @Test fun aDemoThatEndsUnderTheQuestionClearsNoCar() {
        assertEquals(DtcDemo.Clear.DEMO, DtcDemo.clearAction(atPress = true, now = true))
        assertEquals("pressed in the demo, the car came on line meanwhile", DtcDemo.Clear.NONE, DtcDemo.clearAction(atPress = true, now = false))
        assertEquals("the demo began meanwhile", DtcDemo.Clear.DEMO, DtcDemo.clearAction(atPress = false, now = true))
        assertEquals(DtcDemo.Clear.CAR, DtcDemo.clearAction(atPress = false, now = false))
        assertTrue(DtcDemo.ENDED.contains("ничего не отправлено"))
    }
}

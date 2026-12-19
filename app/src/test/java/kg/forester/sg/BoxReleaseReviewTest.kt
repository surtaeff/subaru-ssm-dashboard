package kg.forester.sg

import kg.forester.sg.addons.BoxRelease
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** wip/addons2 review: the SensorBox told after a crash only while its add-on is off, only by a box, not forever. */
class BoxReleaseReviewTest {
    // --- SensorBox released after a crash --------------------------------------------------------------------------

    @Test fun theBoxIsToldOnlyWhileTheAddOnIsStillOff() {
        val hello = "I SENSORBOX board=nano id=42 rate=10 ch=A0,A1 fw=3"
        assertEquals(listOf("X", "H 0"), BoxRelease.answer(hello, pending = true, addonOn = false))
        // switched on during the 6 s the device was being asked: its own loop sets the box up, nothing is said
        assertEquals(emptyList<String>(), BoxRelease.answer(hello, pending = true, addonOn = true))
        // the note went meanwhile (the box loop told it): nothing again
        assertEquals(emptyList<String>(), BoxRelease.answer(hello, pending = false, addonOn = false))
        // any other device's answer: nothing
        assertEquals(emptyList<String>(), BoxRelease.answer("OK 4800", pending = true, addonOn = false))
        assertEquals(emptyList<String>(), BoxRelease.answer("", pending = true, addonOn = false))
    }

    @Test fun theNoteGoesOnlyWhenBothLinesWentOut() {
        val said = ArrayList<String>()
        assertTrue(BoxRelease.say(listOf("X", "H 0")) { said += it })
        assertEquals(listOf("X", "H 0"), said)
        // the first write failed (the cable pulled): the second is still tried, the note stays
        said.clear()
        assertFalse(BoxRelease.say(listOf("X", "H 0")) { if (it == "X") throw java.io.IOException("gone") else said += it })
        assertEquals(listOf("H 0"), said)
        assertFalse(BoxRelease.say(emptyList()) { said += it })
    }

    @Test fun anEcuCableWithTheBoxsVidPidIsNotAsked() {
        // a CH340 KKL and a CH340 box without serials both read "1A86:7523"
        val ids = listOf("1A86:7523", "1A86:7523", "2341:8036")
        val remembered = listOf("1A86:7523", "2341:8036")
        assertEquals(listOf(0, 1, 2), BoxRelease.worthAsking(ids, remembered, listOf(true, true, true)))
        assertEquals(listOf(1, 2), BoxRelease.worthAsking(ids, remembered, listOf(true, true, true), listOf(true, false, false)))
    }

    @Test fun aBoxNeverFoundIsNotLookedForAtEveryStart() {
        assertTrue(BoxRelease.seekAtStart(pending = true, addonOn = false, starts = 0))
        assertTrue(BoxRelease.seekAtStart(pending = true, addonOn = false, starts = BoxRelease.MAX_STARTS - 1))
        assertFalse(BoxRelease.seekAtStart(pending = true, addonOn = false, starts = BoxRelease.MAX_STARTS))
        assertFalse(BoxRelease.seekAtStart(pending = true, addonOn = true, starts = 0))
    }
}

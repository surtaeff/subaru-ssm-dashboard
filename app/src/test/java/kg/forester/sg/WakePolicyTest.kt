package kg.forester.sg

import kg.forester.sg.service.HeadUnitSign
import kg.forester.sg.service.IdlePolicy
import kg.forester.sg.service.audio.GENERIC
import kg.forester.sg.service.audio.PlatformSignals
import kg.forester.sg.service.audio.detectFamily
import kg.forester.sg.service.WakePolicy
import kg.forester.sg.service.WakePolicy.Why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F87H4RUJ (a tablet, 40 h out of the car, 1.0-beta19): 334 deep-sleep wakes, the app in front after each, GPS asked
 * 1129 times and a Wi-Fi ELM327 looked for 892 times. A head unit's wake is the ignition; a phone's is not.
 */
class WakePolicyTest {
    @Test fun wakeKinds() {
        assertEquals(Why.ACC, WakePolicy.why("com.fyt.boot.ACCON"))
        assertEquals(Why.ACC, WakePolicy.why("android.intent.action.ACC_ON"))
        assertEquals(Why.SLEEP_GAP, WakePolicy.why("deep sleep 312 s"))
        assertEquals(Why.SCREEN, WakePolicy.why("android.intent.action.SCREEN_ON"))
        assertEquals(Why.SCREEN, WakePolicy.why("android.intent.action.USER_PRESENT"))
        assertEquals(Why.BOOT, WakePolicy.why("android.intent.action.BOOT_COMPLETED"))
        assertEquals(Why.BOOT, WakePolicy.why("android.intent.action.QUICKBOOT_POWERON"))
        assertEquals(Why.OTHER, WakePolicy.why("wake"))
    }

    /** headUnit, interactive, charging, adapter → open, for each wake. */
    @Test fun truthTable() {
        for (why in listOf(Why.ACC, Why.SLEEP_GAP, Why.SCREEN, Why.BOOT, Why.OTHER)) {
            // a head unit: as before, whatever it reports of itself
            assertTrue("head unit, $why", WakePolicy.shouldOpen(why, headUnit = true, interactive = false, charging = false, adapterNear = false))
        }
        for (why in listOf(Why.SLEEP_GAP, Why.SCREEN, Why.BOOT)) {
            for (i in listOf(false, true)) for (c in listOf(false, true)) for (a in listOf(false, true)) for (k in listOf(false, true)) {
                // the cable on USB stands for the charger (a generic unit's fake battery), never for the screen or the adapter
                assertEquals("phone, $why, screen $i, charging $c, adapter $a, cable $k", i && a && (c || k),
                    WakePolicy.shouldOpen(why, headUnit = false, interactive = i, charging = c, adapterNear = a, cableOnUsb = k))
            }
        }
        assertFalse("an unknown wake on a phone", WakePolicy.shouldOpen(Why.OTHER, false, true, true, true))
        assertTrue("an ACC broadcast on a unit not yet known as one", WakePolicy.shouldOpen(Why.ACC, false, true, true, false))
        assertFalse(WakePolicy.shouldOpen(Why.ACC, false, false, true, true))
    }

    @Test fun theTabletOfF87H4RUJ() {
        // in a drawer, screen off, on battery: 334 wakes, none opens the app
        repeat(334) { assertFalse(WakePolicy.shouldOpen(WakePolicy.why("deep sleep ${300 + it} s"), false, false, false, false)) }
        // in the car: the screen on, the charger on with the ignition, the cable on USB
        assertTrue(WakePolicy.shouldOpen(WakePolicy.why("android.intent.action.USER_PRESENT"), false, true, true, true))
    }

    /**
     * A generic head unit (no known service, no ACC broadcast) whose fake battery reports «unplugged»: up to 1.0-beta19
     * it opened on every wake; by the charger alone it never would. Its KKL cable on USB is the car's sign instead. A
     * tablet out of the car (F87H4RUJ: its CH340 only ever on the car's hub) has no cable and stays shut.
     */
    @Test fun aGenericUnitWithAFakeBatteryOpensByItsCable() {
        assertTrue(WakePolicy.shouldOpen(WakePolicy.why("deep sleep 900 s"), headUnit = false, interactive = true, charging = false,
            adapterNear = true, cableOnUsb = true))
        assertTrue(WakePolicy.shouldOpen(Why.BOOT, false, true, false, true, true))
        assertFalse("its screen still off", WakePolicy.shouldOpen(WakePolicy.why("deep sleep 900 s"), false, false, false, true, true))
        assertFalse("the tablet at home", WakePolicy.shouldOpen(WakePolicy.why("deep sleep 300 s"), false, true, false, true, false))
        val src = java.io.File("src/main/java/kg/forester/sg/service/WakeWatch.kt").readText()
        assertTrue(src.contains("DeviceNow.serialOnUsb(ctx)"))
        assertTrue(src.contains("WakePolicy.shouldOpen(WakePolicy.why(why), headUnit, interactive, charging, near, cable)"))
    }

    /**
     * B73CBUF9 and Q5255HMQ (Topway, no ACC broadcast ever) opened the app after a sleep gap 29 times in beta19, as their
     * ACC on. The quick look sees TWUtil's class but not its open, so the audio code's family is «generic» there; a
     * head unit all the same, kept on the head unit's rule, not the phone's (charging, and its FTDI back on USB within the
     * 3 s after the wake: 2.4 s on B73CBUF9 12-01).
     */
    @Test fun headUnitSignsOfTheQuickLook() {
        val topway = PlatformSignals(classes = setOf("android.tw.john.TWUtil"))
        assertEquals("the audio family can't tell it", GENERIC, detectFamily(topway).id)
        assertTrue(HeadUnitSign.of(topway))
        assertTrue("TS without its binder", HeadUnitSign.of(PlatformSignals(packages = setOf("com.ts.MainUI"))))
        assertTrue("NWD with one of its two packages", HeadUnitSign.of(PlatformSignals(packages = setOf("com.nwd.kernel"))))
        assertTrue("FYT", HeadUnitSign.of(PlatformSignals(packages = setOf("com.syu.ms"))))
        assertFalse("a phone or tablet shows none", HeadUnitSign.of(PlatformSignals()))
    }

    @Test fun whyNotForTheLog() {
        assertEquals("the screen is off, not charging, no adapter", WakePolicy.whyNot(false, false, false))
        assertEquals("not charging", WakePolicy.whyNot(true, false, true))
    }
}

class IdlePolicyTest {
    private val min = 60_000L

    @Test fun idleAfterTenMinutesOfNothing() {
        val p = IdlePolicy()
        assertNull(p.round(0L, headUnit = false, interactive = false, charging = false, usbAttached = false))
        assertNull(p.round(9 * min, false, false, false, false))
        assertFalse(p.on)
        assertEquals(true, p.round(10 * min, false, false, false, false))
        assertTrue(p.on)
        assertNull(p.round(11 * min, false, false, false, false))
    }

    @Test fun eachWakeEndsIt() {
        for (wake in listOf("screen", "charger", "usb")) {
            val p = IdlePolicy()
            p.round(0L, false, false, false, false)
            assertEquals(true, p.round(10 * min, false, false, false, false))
            val back = p.round(12 * min, false, interactive = wake == "screen", charging = wake == "charger", usbAttached = wake == "usb")
            assertEquals(wake, false, back)
            assertFalse(p.on)
            // the screen off again: another ten minutes first
            assertNull(wake, p.round(13 * min, false, false, false, false))
            assertNull(wake, p.round(21 * min, false, false, false, false))
            assertEquals(wake, true, p.round(22 * min, false, false, false, false))
        }
    }

    @Test fun neverOnAHeadUnit() {
        val p = IdlePolicy()
        for (t in 0..120) assertNull(p.round(t * min, headUnit = true, interactive = false, charging = false, usbAttached = false))
        assertFalse(p.on)
    }

    @Test fun neverWhileTheScreenIsOnOrCharging() {
        val p = IdlePolicy()
        for (t in 0..30) assertNull(p.round(t * min, false, interactive = true, charging = false, usbAttached = false))
        for (t in 31..60) assertNull(p.round(t * min, false, interactive = false, charging = true, usbAttached = false))
        assertFalse(p.on)
    }

    @Test fun anAdapterResetsTheTime() {
        val p = IdlePolicy()
        p.round(0L, false, false, false, false)
        p.adapter()
        assertNull(p.round(9 * min, false, false, false, false))
        assertNull(p.round(18 * min, false, false, false, false))
        assertEquals(true, p.round(19 * min, false, false, false, false))
        p.adapter()
        assertFalse(p.on)
    }
}

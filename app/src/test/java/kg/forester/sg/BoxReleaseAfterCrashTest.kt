package kg.forester.sg

import kg.forester.sg.addons.BoxRelease
import kg.forester.sg.addons.ComponentPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The review's two open notes: a box never told after a crash, a listener never bound again after a kill. */
class BoxReleaseAfterCrashTest {
    private val main = File(if (File("src/main").isDirectory) "src/main" else "app/src/main", "java/kg/forester/sg")

    @Test fun theSwitchOffIsWrittenDownAndTheNextSessionOrSwitchOnForgetsIt() {
        assertEquals(true, BoxRelease.noteOnChange(wasOn = true, on = false))
        assertEquals(false, BoxRelease.noteOnChange(wasOn = false, on = true))
        assertEquals(false, BoxRelease.noteOnChange(wasOn = null, on = true))
        // another add-on changed while the box's was off already: the note stays as it was
        assertNull(BoxRelease.noteOnChange(wasOn = false, on = false))
        assertNull(BoxRelease.noteOnChange(wasOn = null, on = false))
    }

    @Test fun onlyAStartWithTheAddOnStillOffLooksForTheBox() {
        assertTrue(BoxRelease.seekAtStart(pending = true, addonOn = false))
        assertFalse(BoxRelease.seekAtStart(pending = true, addonOn = true)) // its own loop sets it up anew
        assertFalse(BoxRelease.seekAtStart(pending = false, addonOn = false))
    }

    @Test fun onlyARememberedBoxWithPermissionIsAsked() {
        val ids = listOf("1A86:7523/ABC", "0403:6001/OP2", "2341:8036")
        assertEquals(listOf(0), BoxRelease.worthAsking(ids, listOf("1A86:7523/ABC"), listOf(true, true, true)))
        assertEquals(emptyList<Int>(), BoxRelease.worthAsking(ids, listOf("1A86:7523/ABC"), listOf(false, true, true)))
        // no serial readable: VID:PID alone
        assertEquals(listOf(2), BoxRelease.worthAsking(ids, listOf("2341:8036/X1"), listOf(true, true, true)))
        assertEquals(emptyList<Int>(), BoxRelease.worthAsking(ids, emptyList(), listOf(true, true, true)))
    }

    @Test fun theWiring() {
        val box = File(main, "addons/BoxRelease.kt").readText()
        // nothing is said before the device answers as the box
        assertTrue(box.indexOf("parseInfo(") in 0 until box.indexOf("lines(known = true, addonOn = false)"))
        // the note is on disk before the loop is stopped
        assertTrue(box.contains("putBoolean(KEY, true).commit()"))
        val addons = File(main, "addons/Addons.kt").readText()
        assertTrue(addons.contains("BoxRelease.changed(AddonCatalog.SENSORBOX in s.on)"))
        val link = File(main, "service/SensorBoxLink.kt").readText()
        assertTrue(link.contains("BoxRelease.sent()"))
        assertTrue(File(main, "service/EcuService.kt").readText().contains("BoxRelease.afterCrash(scope, usb)"))
    }

    @Test fun theListenerIsAskedToBindAgainAtTheFirstLook() {
        // switched on now: always
        assertTrue(ComponentPlan.rebind(reconcile = false, changedOn = true, wanted = true, granted = false, sdk = 28))
        // on already, a new process, access granted: the kill may have come before the request
        assertTrue(ComponentPlan.rebind(reconcile = true, changedOn = false, wanted = true, granted = true, sdk = 28))
        assertFalse(ComponentPlan.rebind(reconcile = true, changedOn = false, wanted = true, granted = false, sdk = 28))
        assertFalse(ComponentPlan.rebind(reconcile = false, changedOn = false, wanted = true, granted = true, sdk = 28))
        assertFalse(ComponentPlan.rebind(reconcile = true, changedOn = false, wanted = false, granted = true, sdk = 28))
        assertFalse(ComponentPlan.rebind(reconcile = true, changedOn = true, wanted = true, granted = true, sdk = 23))
        assertTrue(File(main, "addons/Addons.kt").readText().contains("ComponentSwitch.sync(app, c.on, log, reconcile = true)"))
    }
}

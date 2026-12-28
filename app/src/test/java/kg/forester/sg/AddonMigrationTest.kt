package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.AddonController
import kg.forester.sg.addons.AddonPrefs
import kg.forester.sg.addons.AddonProfile
import kg.forester.sg.addons.AddonStore
import kg.forester.sg.addons.InstallKind
import kg.forester.sg.addons.MemoryAddonPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonMigrationTest {
    private val reg = AddonCatalog.registry
    private val all = reg.ids.toSet()
    /** What an install that updates keeps: all but the add-ons that are new functions, the experimental ROM editor. */
    private val kept = reg.all.filter { it.defaultForExisting }.map { it.id }.toSet()

    /** The old settings file as an earlier version left it; the migration may only read it. */
    private val settings = mapOf<String, Any?>("setupDone" to true, "f_video" to false, "f_sensors" to false, "homeTiles" to "rpm:1:2::;player:1:4::", "uiScale" to 1.1f)

    private fun start(prefs: AddonPrefs, kind: InstallKind, legacy: Map<String, Any?> = settings, t: Long = 1000): AddonController =
        AddonController(reg) { t }.also { it.start(AddonStore(prefs, reg), { kind }, { k -> legacy["f_$k"] as? Boolean ?: true }, 60) }

    @Test fun anExistingInstallKeepsEverything() {
        val c = start(MemoryAddonPrefs(), InstallKind.EXISTING, emptyMap())
        assertEquals(kept, c.on)
        assertFalse("rom_editor" in c.on)
        assertEquals(all, c.state.value.known)
        assertFalse(c.state.value.seen)
        assertFalse(c.state.value.profilePending)
        assertTrue(c.state.value.undo.items.single().base)
    }

    @Test fun anOldSwitchedOffScreenStaysOff() {
        listOf("video", "perf", "motion").forEach { id ->
            val c = start(MemoryAddonPrefs(), InstallKind.EXISTING, mapOf("f_$id" to false))
            assertEquals(id, kept - id, c.on)
            assertEquals(false, c.legacy(id))
        }
    }

    @Test fun theOldSettingsAreNotTouched() {
        val before = settings.toMap()
        val legacy = HashMap(settings)
        start(MemoryAddonPrefs(), InstallKind.EXISTING, legacy)
        assertEquals(before, legacy)
    }

    @Test fun aSecondStartChangesNothing() {
        val prefs = MemoryAddonPrefs()
        start(prefs, InstallKind.EXISTING)
        val saved = prefs.all()
        val c = start(prefs, InstallKind.NEW, t = 99_999) // the kind isn't asked again
        assertEquals(saved, prefs.all())
        assertEquals(kept - "video", c.on)
    }

    @Test fun aNewInstallGetsStandardUntilItPicks() {
        val c = start(MemoryAddonPrefs(), InstallKind.NEW)
        assertEquals(reg.profile(AddonProfile.STANDARD), c.on)
        assertTrue(c.state.value.profilePending)
        c.finishFirstRun(emptySet())
        assertEquals(emptySet<String>(), c.on)
        assertFalse(c.state.value.profilePending)
        assertTrue(c.state.value.seen)
        assertNull(c.undoTarget()) // the base is what was picked
    }

    @Test fun skipSetupIsEverythingOnANewInstallOnly() {
        val n = start(MemoryAddonPrefs(), InstallKind.NEW)
        n.skipSetup()
        assertEquals(all, n.on)
        val e = start(MemoryAddonPrefs(), InstallKind.EXISTING)
        e.set("media", false)
        e.skipSetup()
        assertEquals(kept - "video" - "media", e.on)
    }

    @Test fun anUnreadableFileIsEverythingOn() {
        val broken = object : AddonPrefs {
            override fun all(): Map<String, Any?> = throw IllegalStateException("bad xml")
            override fun write(values: Map<String, Any?>) = Unit
        }
        val c = start(broken, InstallKind.NEW)
        assertEquals(all, c.on)
    }

    @Test fun aFileWithoutItsSchemaMigratesAgain() {
        val c = start(MemoryAddonPrefs(mapOf("on" to "media")), InstallKind.EXISTING)
        assertEquals(kept - "video", c.on)
    }

    @Test fun anAddonOfALaterVersionFollowsDefaultForExisting() {
        val prefs = MemoryAddonPrefs(mapOf("schema" to 1, "kind" to "existing", "on" to "media", "known" to "media,video"))
        val c = start(prefs, InstallKind.EXISTING)
        // every add-on but video was unknown and moved existing functions in: on; video was known and off: stays off
        assertEquals(kept - "video", c.on)
        assertEquals(all, c.state.value.known)
    }

    @Test fun changesAreSavedWholeAndCanBeUndone() {
        val prefs = MemoryAddonPrefs()
        val c = start(prefs, InstallKind.EXISTING, emptyMap())
        var notified = 0
        c.onChange = { notified++ }
        assertTrue(c.set("media", false))
        assertFalse(c.set("media", false))
        assertEquals("car3d,video,maps,voice_alerts,voice_assistant,perf,motion,sensorbox,wideband,usb_screen,tpms,lpg", prefs.map["on"])
        assertEquals(1, notified)
        val again = start(prefs, InstallKind.NEW)
        assertEquals(kept - "media", again.on)
        assertEquals(kept, again.undo()!!.on)
        assertEquals(kept, again.on)
        assertNull(again.undoTarget())
    }

    @Test fun theOldSwitchGoesThroughTheAddon() {
        val c = start(MemoryAddonPrefs(), InstallKind.EXISTING, emptyMap())
        assertTrue(c.setLegacy("perf", false))
        assertFalse("perf" in c.on)
        assertFalse(c.setLegacy("sensors", false)) // not an add-on: the settings keep it
        assertNull(c.legacy("sensors"))
    }

    @Test fun seenIsKept() {
        val prefs = MemoryAddonPrefs()
        start(prefs, InstallKind.EXISTING).markSeen()
        assertTrue(start(prefs, InstallKind.EXISTING).state.value.seen)
    }

    /** The migration's save is on the disk at once: lost, a new install's next start would take itself for an update. */
    @Test fun theFirstSaveIsDurableTheOthersNeedNotBe() {
        val prefs = MemoryAddonPrefs()
        val c = start(prefs, InstallKind.NEW)
        assertEquals(1, prefs.durable)
        assertEquals("new", prefs.map["kind"])
        assertEquals(true, prefs.map["profilePending"])
        c.set("media", false)
        assertEquals(1, prefs.durable)
        // a second start with nothing to migrate writes nothing
        start(prefs, InstallKind.EXISTING)
        assertEquals(1, prefs.durable)
    }

    /** A new install doesn't fetch the 64 MB natural voice before it has picked its profile. */
    @Test fun theNaturalVoiceWaitsForTheFirstRunsChoice() {
        val n = start(MemoryAddonPrefs(), InstallKind.NEW)
        assertTrue(AddonCatalog.VOICE_ALERTS in n.on) // «Стандарт» stands in…
        assertFalse(n.naturalVoices()) // …but no voice is fetched for it
        n.finishFirstRun(reg.profile(AddonProfile.MINIMUM))
        assertFalse(n.naturalVoices())
        val s = start(MemoryAddonPrefs(), InstallKind.NEW)
        s.finishFirstRun(reg.profile(AddonProfile.STANDARD))
        assertTrue(s.naturalVoices())
        val e = start(MemoryAddonPrefs(), InstallKind.EXISTING, emptyMap())
        assertTrue(e.naturalVoices())
        e.set(AddonCatalog.VOICE_ALERTS, false)
        assertFalse(e.naturalVoices())
        val speech = java.io.File("src/main/java/kg/forester/sg/service/Speech.kt").readText()
        assertTrue(speech.contains("val current get() = if (kg.forester.sg.addons.Addons.naturalVoices())"))
        val picker = java.io.File("src/main/java/kg/forester/sg/ui/AddonProfilePicker.kt").readText()
        assertTrue("«Готово» gets a kept voice ready", picker.contains("Speech.prepare(ctx)"))
    }
}

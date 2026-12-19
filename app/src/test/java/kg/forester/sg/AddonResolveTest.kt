package kg.forester.sg

import kg.forester.sg.addons.Addon
import kg.forester.sg.addons.AddonCategory
import kg.forester.sg.addons.AddonOps
import kg.forester.sg.addons.AddonProfile
import kg.forester.sg.addons.AddonRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hard links on a made-up registry: the app's has none yet, but enabling and disabling must follow them. */
class AddonResolveTest {
    private fun a(id: String, requires: Set<String> = emptySet(), soft: Set<String> = emptySet()) =
        Addon(id, id, id, "Package", AddonCategory.HARDWARE, requires = requires, soft = soft, stops = listOf(id))

    // c needs b, b needs a; d is loosely with a
    private val reg = AddonRegistry(
        listOf(a("a"), a("b", setOf("a")), a("c", setOf("b")), a("d", soft = setOf("a")), a("e")),
        mapOf(AddonProfile.MINIMUM to emptySet(), AddonProfile.STANDARD to setOf("a", "b")),
    )

    @Test fun enablingPullsWhatItNeeds() {
        val ch = AddonOps.enable(reg, emptySet(), setOf("c"))
        assertEquals(setOf("a", "b", "c"), ch.on)
        assertEquals(setOf("a", "b"), ch.alsoOn)
        assertEquals(setOf("a", "b", "c"), ch.turnedOn)
    }

    @Test fun disablingTakesWhatNeedsIt() {
        val ch = AddonOps.disable(reg, setOf("a", "b", "c", "d", "e"), setOf("a"))
        assertEquals(setOf("d", "e"), ch.on)
        assertEquals(setOf("b", "c"), ch.alsoOff)
    }

    @Test fun alsoOffIsOnlyWhatWasOn() {
        val ch = AddonOps.disable(reg, setOf("a", "b"), setOf("a"))
        assertEquals(setOf("b"), ch.alsoOff)
    }

    @Test fun softLinksPullNothing() {
        assertEquals(setOf("d"), AddonOps.enable(reg, emptySet(), setOf("d")).on)
        assertEquals(setOf("d"), AddonOps.disable(reg, setOf("a", "d"), setOf("a")).on)
    }

    @Test fun repeatingIsANoOp() {
        val on = setOf("a", "b")
        assertTrue(AddonOps.enable(reg, on, setOf("b")).empty)
        assertTrue(AddonOps.disable(reg, on, setOf("e")).empty)
    }

    @Test fun profileOfIsExactOrCustom() {
        assertEquals(AddonProfile.MINIMUM, reg.profileOf(emptySet()))
        assertEquals(AddonProfile.STANDARD, reg.profileOf(setOf("a", "b")))
        assertEquals(AddonProfile.ALL, reg.profileOf(setOf("a", "b", "c", "d", "e")))
        assertEquals(AddonProfile.CUSTOM, reg.profileOf(setOf("a")))
    }

    @Test fun profileAndAllOn() {
        assertEquals(setOf("a", "b"), AddonOps.profile(reg, setOf("e"), AddonProfile.STANDARD).on)
        val all = AddonOps.allOn(reg, setOf("a"))
        assertEquals(reg.ids.toSet(), all.on)
        assertTrue(all.turnedOff.isEmpty())
    }

    @Test fun goingToASetDropsUnknownIdsAndAddsNeeds() {
        assertEquals(setOf("a", "b", "c"), AddonOps.to(reg, emptySet(), setOf("c", "zzz")).on)
    }
}

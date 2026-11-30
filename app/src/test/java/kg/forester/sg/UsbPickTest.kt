package kg.forester.sg

import kg.forester.sg.service.UsbPick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbPickTest {
    private var now = 0L
    private val pick = UsbPick { now }
    private val unit = setOf("chip")
    private fun order(vararg names: String) = pick.order(names.toList(), { it }, { it in unit })

    @Test fun teyesCc3ChipIsKnownByItsNames() {
        assertTrue(UsbPick.isUnitChip("NATIONS", "N32L40x Port"))
        assertTrue(UsbPick.isUnitChip(null, "N32G45x Port"))
        assertFalse(UsbPick.isUnitChip("FTDI", "FT232R USB UART"))
        assertFalse(UsbPick.isUnitChip(null, "USB Serial"))
        assertFalse(UsbPick.isUnitChip(null, null))
    }

    @Test fun theUnitsChipGoesAfterTheCable() = assertEquals(listOf("cable", "chip"), order("chip", "cable"))

    @Test fun orderStaysWithoutReason() = assertEquals(listOf("a", "b", "c"), order("a", "b", "c"))

    @Test fun aWedgedDeviceGivesWayToAnotherCable() {
        pick.seen(setOf("a", "b"))
        assertTrue(pick.wedge("a", mapOf("a" to false, "b" to false)))
        assertEquals(listOf("b", "a"), order("a", "b"))
    }

    @Test fun aWedgedCableBesideOnlyTheUnitsChipKeepsItsTurn() {
        pick.seen(setOf("cable", "chip"))
        assertFalse(pick.wedge("cable", mapOf("cable" to false, "chip" to true)))
        assertEquals(listOf("cable", "chip"), order("chip", "cable"))
    }

    @Test fun aLoneDeviceIsNeverPassedOver() = assertFalse(pick.wedge("a", mapOf("a" to false)))

    @Test fun twoWedgedDevicesNeitherPassesTheOtherForGood() {
        pick.seen(setOf("a", "b"))
        assertTrue(pick.wedge("a", mapOf("a" to false, "b" to false)))
        assertFalse(pick.wedge("b", mapOf("a" to false, "b" to false)))
    }

    @Test fun passingOverEndsAfterAWhile() {
        pick.seen(setOf("a", "b"))
        pick.wedge("a", mapOf("a" to false, "b" to false))
        now += UsbPick.WEDGED_MS
        assertEquals(listOf("a", "b"), order("a", "b"))
    }

    @Test fun aNewDeviceListForgetsIt() {
        pick.seen(setOf("a", "b"))
        pick.wedge("a", mapOf("a" to false, "b" to false))
        pick.seen(setOf("a", "b", "c"))
        assertEquals(listOf("a", "b"), order("a", "b"))
    }
}

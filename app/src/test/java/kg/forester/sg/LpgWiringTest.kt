package kg.forester.sg

import kg.forester.sg.data.FuelBoard
import kg.forester.sg.data.HomeLayout
import kg.forester.sg.data.LPG_CARD
import kg.forester.sg.data.LPG_CARDS
import kg.forester.sg.data.LPG_VALUES
import kg.forester.sg.data.MyBoard
import kg.forester.sg.data.fuelEffective
import kg.forester.sg.service.LogColumns
import kg.forester.sg.ui.Metrics
import kg.forester.sg.ui.gasMarkDp
import kg.forester.sg.ui.headerPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The gas system (ГБО) wired in: nothing changes with it off, and its parts are where the driver looks. */
class LpgWiringTest {
    @Test fun theCsvGetsTheFuelModeOnlyWithTheGasSystemOn() {
        for (wb in listOf(false, true)) {
            val off = LogColumns.offered(widebandOn = wb, lpgOn = false).map { it.key }
            val on = LogColumns.offered(widebandOn = wb, lpgOn = true).map { it.key }
            assertTrue(off.none { it == "fuel_mode" || it == "gas_lh" })
            // the same columns in the same order, the two of the gas at the very end
            assertEquals(off, on.dropLast(2))
            assertEquals(listOf("fuel_mode", "gas_lh"), on.takeLast(2))
        }
        // the tests' default is off (the settings aren't loaded here)
        assertEquals(LogColumns.offered(widebandOn = false, lpgOn = false), LogColumns.offered(widebandOn = false))
    }

    private fun plan(total: Float, gas: Boolean, check: Boolean = false) =
        headerPlan(total, 64f, 18f, 14f, logo = false, demo = false, status = false, valuesWanted = 2, titleChars = 8, check = check, gas = gas)

    @Test fun theHeaderIsAsBeforeOnPetrol() {
        for (w in listOf(600f, 900f, 1280f)) assertEquals(headerPlan(w, 64f, 18f, 14f, false, false, false, 2, 8), plan(w, false))
        assertEquals(0f, plan(1280f, false).gasDp, 0f)
    }

    @Test fun theGasMarkHasItsRoomBeforeTheReadings() {
        val p = plan(1280f, true)
        assertEquals(maxOf(64f, gasMarkDp(14f)), p.gasDp, 0f)
        // the mark is part of what the row can't give away
        assertEquals(plan(1280f, false).mandatoryDp + p.gasDp, p.mandatoryDp, 0.01f)
        var w = 300f
        while (w < 1500f) {
            val q = plan(w, true, check = true)
            if (q.readings) assertTrue("at $w", q.gasDp > 0f)
            // the check-engine icon first
            if (q.gasDp > 0f) assertTrue("at $w", q.checkDp > 0f)
            w += 10f
        }
    }

    @Test fun theBoardsHaveTheGasCardsSwitchedOff() {
        for (b in listOf(HomeLayout.board, MyBoard)) {
            val ids = b.defaults.map { it.id }
            assertTrue(ids.containsAll(LPG_CARDS))
            assertTrue(b.defaults.filter { it.id in LPG_CARDS }.none { it.on })
            // appended: the cards of before keep their places
            assertEquals(LPG_CARDS, ids.takeLast(LPG_CARDS.size))
        }
        assertEquals(LPG_CARD, FuelBoard.defaults.last().id)
        assertFalse(FuelBoard.defaults.last().on)
    }

    @Test fun theFuelScreenOfAGasCarShowsTheGasCard() {
        val big = FuelBoard.parse(fuelEffective("", small = false, lpg = true))
        assertEquals(listOf("inst", "tank", "chart", "trip", LPG_CARD), big.filter { it.on }.map { it.id })
        FuelBoard.rows(big).forEach { r -> assertEquals(12, r.sumOf { it.span }) }
        val small = FuelBoard.parse(fuelEffective("", small = true, lpg = true))
        assertTrue(small.first { it.id == LPG_CARD }.on)
        FuelBoard.rows(small).forEach { r -> assertEquals(12, r.sumOf { it.span }) }
        assertEquals(FuelBoard.defaults.size, small.size)
        // a layout the driver saved is kept as it is
        val saved = FuelBoard.format(FuelBoard.defaults)
        assertEquals(saved, fuelEffective(saved, small = false, lpg = true))
        // without gas as before
        assertEquals("", fuelEffective("", small = false, lpg = false))
    }

    @Test fun theValuesAreInTheCatalogue() {
        for (id in LPG_VALUES) assertNotNull(id, Metrics.of(id, emptyList()))
        // offered only with the gas system on (as the second AVCS side): not among the built-in ones
        assertTrue(Metrics.builtIn.none { it.id in LPG_VALUES })
        val ui = listOf("src/main/java/kg/forester/sg/ui", "app/src/main/java/kg/forester/sg/ui").map(::File).first { it.exists() }
        val panels = File(ui, "GaugePanels.kt").readText()
        assertTrue(panels.contains("in kg.forester.sg.data.LPG_CARDS -> Repo.lpgOn.value"))
    }

    @Test fun theHeaderAndTheCompactScreenShowTheMark() {
        val root = listOf("src/main/java/kg/forester/sg", "app/src/main/java/kg/forester/sg").map(::File).first { it.exists() }
        val main = File(root, "MainActivity.kt").readText()
        assertTrue(main.contains("kg.forester.sg.ui.rememberLpgBadge()"))
        assertTrue(main.contains("if (plan.gasDp > 0f) kg.forester.sg.ui.LpgBadge("))
        assertTrue(File(root, "ui/CompactScreen.kt").readText().contains("LpgBadge()"))
        // the settings section sits under «Топливо»
        val setup = File(root, "ui/CarSetup.kt").readText()
        assertTrue(setup.indexOf("LpgSettings()") > setup.indexOf("FuelSettings()"))
    }
}

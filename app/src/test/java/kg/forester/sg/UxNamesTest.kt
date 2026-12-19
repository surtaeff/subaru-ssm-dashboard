package kg.forester.sg

import kg.forester.sg.ui.Metrics
import kg.forester.sg.ui.OIL_ESTIMATE_MARK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/uxfix #16: the names on Home and in the bars say what the value is. */
class UxNamesTest {
    private val home = File("src/main/java/kg/forester/sg/ui/HomeScreen.kt").readText()

    @Test fun theTwoConsumptionCardsAreToldApart() {
        assertTrue(home.contains("\"fuel\" to (\"Расход, л/ч\""))
        assertTrue(home.contains("\"per100\" to (\"Расход, л/100 км\""))
        // the cards show the catalogue's title, not a bare «Расход»
        assertFalse(home.contains("icon, \"Расход\", trip.slot"))
        assertTrue(home.contains("\"per100\" -> BarCard(st, \"home.\$id\", icon, kg.forester.sg.data.DistanceUnits.label(title)"))
    }

    @Test fun knockCardSaysWhatTheMenuSays() {
        assertTrue(home.contains("\"knock\" to (\"Откат по детонации\""))
        assertFalse(home.contains("icon, \"Детонация\", live.slot"))
        assertTrue(home.contains("\"knock\" -> BarCard(st, \"home.\$id\", icon, title,"))
    }

    @Test fun theBarsRangeIsCalledRange() {
        val m = File("src/main/java/kg/forester/sg/ui/Metrics.kt").readText()
        assertTrue(m.contains("Indicator(\"range\", \"Запас хода\", \"Запас хода\""))
    }

    @Test fun theOilEstimateSaysSoInWords() {
        assertEquals(", оценка", OIL_ESTIMATE_MARK)
        val m = File("src/main/java/kg/forester/sg/ui/Metrics.kt").readText()
        assertTrue(m.contains("g.oilEstimated) OIL_ESTIMATE_MARK else \"\""))
    }
}

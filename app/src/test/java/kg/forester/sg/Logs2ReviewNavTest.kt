package kg.forester.sg

import kg.forester.sg.data.NavFace
import kg.forester.sg.data.NavText
import kg.forester.sg.data.NavText.Fields
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The review of wip/logs2: NavText's arrival words and lines. */
class Logs2ReviewNavTest {
    /** «eta» inside a street's name (Metairie, Metcalfe, Beta) made the whole manoeuvre an arrival line: no words, no arrow. */
    @Test fun aStreetWithEtaInItsNameIsNoArrival() {
        val p = NavText.parts(Fields(title = "300 ft", text = "Turn right onto Metairie Rd", sub = "12 min · 4.2 mi · 6:54 PM ETA"))!!
        assertEquals("300 ft", p.distance)
        assertEquals("Turn right onto Metairie Rd", p.instruction)
        assertEquals("Metairie Rd", p.street)
        assertEquals("12 min · 4.2 mi · 6:54 PM ETA", p.eta)
        assertEquals("Beta St", NavText.parts(Fields(title = "0.2 mi", text = "Turn left onto Beta St"))!!.street)
    }

    /** «Arrive at …» is the finish manoeuvre; only with a clock in it is it the arrival time. */
    @Test fun arriveAtAPlaceIsTheFinish() {
        val p = NavText.parts(Fields(title = "500 ft", text = "Arrive at Main St"))!!
        assertEquals("500 ft", p.distance)
        assertEquals("Arrive at Main St", p.instruction)
        assertEquals("finish", NavFace.kindOf(p.instruction))
        val t = NavText.parts(Fields(title = "500 ft", text = "Turn left · Arrive at 18:54"))!!
        assertEquals("Turn left", t.instruction)
        assertEquals("Arrive at 18:54", t.eta)
    }

    /**
     * A one-line hint «300 м · Поверните направо · 12 мин · 18:54»: the distance before the manoeuvre is the manoeuvre's,
     * not the trip's left (read as the trip, the route's «left» said 300 m and its progress bar jumped).
     */
    @Test fun theDistanceBeforeTheManoeuvreInATimedLineIsTheManoeuvres() {
        val p = NavText.parts(Fields(title = "2ГИС", text = "300 м · Поверните направо · 12 мин · 18:54"), "2ГИС")!!
        assertEquals("300 м", p.distance)
        assertEquals("Поверните направо", p.instruction)
        assertEquals("12 мин · 18:54", p.eta)
        assertEquals(null, NavFace.eta(p.eta).leftM)
        // the trip's line alone stays the trip's
        assertNull(NavText.parts(Fields(title = "2ГИС", text = "12 мин · 4,2 км"), "2ГИС"))
        val trip = NavText.parts(Fields(title = "Поверните направо", text = "800 м", sub = "", lines = listOf("12 мин · 4,2 км · 18:54")))!!
        assertEquals("800 м", trip.distance)
        assertEquals("12 мин · 4,2 км · 18:54", trip.eta)
    }

    /** The manoeuvre after a comma or a junction: «At the fork, keep right» had no arrow (only the first clause was read). */
    @Test fun theManoeuvresClauseIsReadWhereverItIs() {
        assertEquals("slight_right", NavFace.kindOf("At the fork, keep right to continue on I-5"))
        assertEquals("left", NavFace.kindOf("At the end of the road, turn left onto Main St"))
        assertEquals("slight_right", NavFace.kindOf("Через 300 м на развилке держитесь правее"))
        assertEquals("right", NavFace.kindOf("Через 200 м на перекрёстке поверните направо на ул. Левобережную"))
        assertEquals("round", NavFace.kindOf("Через 200 м на круговом движении 2-й съезд"))
        // as before: the first clause that says it, the street after « на » never
        assertEquals("right", NavFace.kindOf("Поверните направо, затем налево"))
        assertEquals("right", NavFace.kindOf("Поверните направо на Кольцевую"))
        assertEquals("sharp_right", NavFace.kindOf("Резко направо на Левобережную"))
        assertEquals("slight_left", NavFace.kindOf("Держитесь левее, проспект Чуй"))
        assertNull(NavFace.kindOf("Поверните на Левобережную"))
        assertNull(NavFace.kindOf("Проспект Чуй, Правобережная"))
    }
}

package kg.forester.sg

import kg.forester.sg.data.CustomAlarm
import kg.forester.sg.data.Mixture
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.ssm.RomRaider
import kg.forester.sg.ssm.RrParam
import kg.forester.sg.ui.Metrics
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * RomRaider lists some mixture parameters in λ first and others in AFR: the mixture the ECU asks for stood as 0.77
 * beside a measured 11.3. All of them are shown in the unit chosen in «Смесь».
 */
class Beta49MixtureTest {
    @Before fun afr() { Mixture.lambda = false }
    @After fun after() { Mixture.lambda = false }

    private val base = RomRaider.parseBase(File("src/main/assets/romraider_ssm.json").readText())
    private val all: List<RrParam> = base.first + base.second.values.flatten()
    private fun p(id: String) = all.first { it.id == id }
    private fun dec(s: String) = s.replace(',', '.')

    @Test fun theMixtureAskedForIsSaidLikeTheMeasuredOne() {
        val asked = p("E123")
        assertEquals("the base has it in λ", "lambda", asked.units)
        assertEquals("11.32", dec(asked.shownText(0.77)))
        assertEquals("AFR", asked.shownUnit)
        assertEquals("—", asked.shownText(null))
        // the front A/F sensor in λ, a map's enrichment in AFR: one unit for them all
        assertEquals("14.70", dec(p("P58").shownText(1.0)))
        assertEquals("11.32", dec(p("E84").shownText(11.32)))
        assertEquals("AFR", p("E84").shownUnit)
    }

    @Test fun withLambdaChosenAllOfThemAreLambda() {
        Mixture.lambda = true
        assertEquals("0.77", dec(p("E123").shownText(0.77)))
        assertEquals("λ", p("E123").shownUnit)
        assertEquals("0.77", dec(p("E84").shownText(11.32)))
        assertEquals("λ", p("E84").shownUnit)
    }

    @Test fun otherParametersKeepTheirs() {
        for (l in listOf(false, true)) {
            Mixture.lambda = l
            // a diesel's λ has no AFR in the base: petrol's 14.7 would be wrong for it
            val smoke = p("P232")
            assertFalse(smoke.mixture)
            assertEquals("0.77", dec(smoke.shownText(0.77)))
            assertEquals("λ", smoke.shownUnit)
            val rpm = p("P8")
            assertEquals("3000", rpm.shownText(3000.0))
            assertFalse(rpm.mixture)
        }
    }

    @Test fun everyParameterWithBothUnitsIsTheMixture() {
        val both = all.filter { x -> x.conversions.keys.let { k -> "lambda" in k && ("afr" in k || "estimated afr" in k) } }
        assertTrue(both.map { it.id }.toSet().containsAll(setOf("P58", "P59", "E74", "E84", "E85", "E115", "E123", "E124")))
        assertTrue(both.all { it.mixture })
        for (x in both) assertEquals(x.id, 14.7, x.afr(if (x.units.lowercase() == "lambda") 1.0 else 14.7), 1e-6)
    }

    @Test fun aCardOfOneHasTheMixturesScale() {
        for (id in listOf("E123", "E84")) {
            Mixture.lambda = false
            val m = Metrics.ofParam(p(id))
            assertTrue(id, m.mixture)
            assertEquals(id, "AFR", m.unit)
            assertEquals(id, 10f, m.min, 0f); assertEquals(id, 20f, m.max, 0f)
            Mixture.lambda = true
            assertEquals(id, "λ", m.unit)
            assertEquals(id, 10f / 14.7f, m.min, 1e-4f); assertEquals(id, 20f / 14.7f, m.max, 1e-4f)
        }
    }

    private fun alarm(metric: String, limit: Float, unit: String, above: Boolean = true) =
        CustomAlarm(1, metric, above, limit, 0.147f, "", unit)

    @Test fun anAlarmOnTheMixtureFollowsTheUnitItIsShownIn() {
        val afr = Metrics.of("afr", emptyList())!!
        val lean = alarm("afr", 13f, "")
        assertSame("AFR is what it was set in", lean, afr.alarmNow(lean))
        Mixture.lambda = true
        val now = afr.alarmNow(lean)
        assertTrue("0.92 is leaner than 13", now.over(0.92f))
        assertFalse(now.over(0.80f))
        assertEquals(0.01f, now.hyst, 1e-4f)
        // set in λ, then back to AFR; and the same line taken twice stays where it is
        assertEquals(now, afr.alarmNow(now))
        Mixture.lambda = false
        assertEquals(13f, afr.alarmNow(now).limit, 1e-3f)
    }

    @Test fun anAlarmSetInLambdaOnAParameterSpeaksInAfr() {
        val asked = Metrics.ofParam(p("E123"))
        val old = alarm("rr:E123", 0.9f, "λ")
        val now = asked.alarmNow(old)
        assertEquals("no pause for another unit", asked.unit, now.unit)
        assertEquals(13.23f, now.limit, 1e-3f)
        Mixture.lambda = true
        assertSame(old, asked.alarmNow(old))
        assertEquals(0.9f, asked.alarmNow(now).limit, 1e-4f)
    }

    @Test fun otherAlarmsKeepTheirLine() {
        Mixture.lambda = true
        val hot = alarm("coolant", 3f, "°C")
        assertSame(hot, Metrics.of("coolant", emptyList())!!.alarmNow(hot))
        // a box input that was volts when the line was set: it waits for a new one, as before
        val volts = alarm("afr", 3f, "В")
        assertSame(volts, Metrics.of("afr", emptyList())!!.alarmNow(volts))
    }

    @Test fun aRangeInLambdaIsNotReadAsAfr() {
        val afr = Metrics.of("afr", emptyList())!!
        val was = EngineGuard.tableKey(afr)
        Mixture.lambda = true
        assertFalse(was == EngineGuard.tableKey(afr))
    }
}

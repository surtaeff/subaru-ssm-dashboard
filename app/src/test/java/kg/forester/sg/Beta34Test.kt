package kg.forester.sg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.FuelInput
import kg.forester.sg.service.FuelMode
import kg.forester.sg.service.LpgCalc
import kg.forester.sg.service.LpgCfg
import kg.forester.sg.service.LpgRules
import kg.forester.sg.service.LpgSwitch
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.RuleInput
import kg.forester.sg.service.lpgNowOf
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import kg.forester.sg.ui.HeatColours
import kg.forester.sg.ui.Metrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What came out of the group, the private messages and the logs of 2026-12-28. */
class Beta34Test {
    private class Run {
        val said = ArrayList<Triple<String, Alerts.Level, String>>()
        val a = Analyzer(MemoryRuleStore(), { id, text, level, _ -> said += Triple(id, level, text) }) { }
        var now = 1_000_000_000L
        /** Ten samples a second, as the stream gives them. */
        fun feed(seconds: Float, input: (Long) -> RuleInput) { repeat((seconds * 10).toInt()) { now += 100; a.process(input(now)) } }
        fun ids() = said.map { it.first }.toSet()
    }

    /** [load] g/rev at [rpm]. */
    private fun car(t: Long, c: Int, rpm: Int, load: Float, speed: Int = 20, thr: Float = 10f) = EcuSnapshot(
        timeMs = t, coolantC = c, rpm = rpm, speedKmh = speed, timingDeg = 20f, intakeC = 5, mafGs = load * rpm / 60f, throttlePct = thr,
        batteryV = 14.1f, injPwMs = 3.2f, atmKpa = 99f, mapKpa = 60f, afCorrPct = 0.8f, afLearnPct = 2f, lambda = 1f,
    )

    // ---- «мотор не прогрет»

    /**
     * 4QGQ9K3N at 16:16:13, 910 rpm, 0 km/h, load 0,98 and rising; SVCDLGHS at 16:02:00, 722 rpm, 3 km/h: pulling away, the
     * manifold fills and the air by the turn leaps over 1 g. All nine «cold» warnings of the logs kept were this one.
     */
    @Test fun pullingAwayOnAColdEngineIsNoFullThrottle() {
        val r = Run()
        r.feed(20f) { RuleInput(car(it, 70, 800, 0.35f, speed = 0), cold = true) }
        r.feed(1.5f) { RuleInput(car(it, 70, 910, 1.05f, speed = 0, thr = 37f), cold = true) }
        r.feed(0.6f) { RuleInput(car(it, 70, 2200, 1.05f, speed = 8, thr = 30f), cold = true) }
        r.feed(10f) { RuleInput(car(it, 70, 2200, 0.6f), cold = true) }
        assertFalse(r.ids().toString(), "cold" in r.ids())
    }

    @Test fun loadOnTheMoveAndRevsOnAColdEngineAreStillTold() {
        val load = Run()
        load.feed(20f) { RuleInput(car(it, 60, 2600, 0.5f), cold = true) }
        assertFalse("cold" in load.ids())
        load.feed(3f) { RuleInput(car(it, 60, 2600, 1.2f, thr = 80f), cold = true) }
        assertTrue("cold" in load.ids())
        val revs = Run()
        revs.feed(2f) { RuleInput(car(it, 60, 4000, 0.5f), cold = true) }
        assertTrue("cold" in revs.ids())
    }

    // ---- a cold gearbox (Timofey, «Идеи»)

    private fun box(t: Long, atf: Int?) = TcuSnapshot(timeMs = t, atfC = atf, gear = 2, range = "D")
    private fun drive(atf: Int?, coolant: Int = 88, rpm: Int = 4200, load: Float = 0.8f, cold: Boolean = false) = Run().apply {
        feed(20f) { RuleInput(car(it, coolant, 2000, 0.4f), box(it, atf), automatic = true, cold = cold) }
        assertFalse("nothing is said of a quiet drive", "atfCold" in ids())
        feed(3f) { RuleInput(car(it, coolant, rpm, load), box(it, atf), automatic = true, cold = cold) }
    }

    @Test fun aColdGearboxUnderAWarmEngineIsTold() {
        val r = drive(atf = 31)
        val (_, level, text) = r.said.first { it.first == "atfCold" }
        assertEquals(Alerts.Level.INFO, level)
        assertTrue(text, "31°" in text)
        assertTrue("by load as well", "atfCold" in drive(atf = 31, rpm = 2600, load = 1.2f).ids())
    }

    @Test fun aWarmGearboxAColdEngineOrNoReadingSayNothingOfIt() {
        // Enderold: 50–60° in town is usual, 4th and the lock-up work there
        assertFalse("atfCold" in drive(atf = 40).ids())
        assertFalse("atfCold" in drive(atf = 55).ids())
        assertFalse("atfCold" in drive(atf = null).ids())
        // the engine is cold too: one warning, the engine's
        val both = drive(atf = 31, coolant = 60, cold = true)
        assertTrue("cold" in both.ids())
        assertFalse("atfCold" in both.ids())
        // an unplugged sensor reads the bottom of its scale: its own warning, not this one
        assertFalse("atfCold" in drive(atf = -50).ids())
    }

    // ---- gas: back on petrol at high revs (gt86, «Идеи»)

    private val rules = LpgRules(switchC = 35, delayS = 0, minRpm = 1600, petrolRpm = 3800)
    private fun LpgSwitch.at(t: Long, rpm: Int, left: Double? = 30.0, r: LpgRules = rules) = step(t, true, 80, rpm, left, true, r)

    @Test fun overItsRevsTheGasSystemIsBackOnPetrolAndReturns() {
        val sw = LpgSwitch()
        assertEquals(FuelMode.GAS, sw.at(1000, 2000).mode)
        assertEquals(FuelMode.GAS, sw.at(1500, 3799).mode)
        assertEquals(FuelMode.PETROL, sw.at(2000, 3800).mode)
        // no flicker around the line
        assertEquals(FuelMode.PETROL, sw.at(2500, 3700).mode)
        assertEquals(FuelMode.GAS, sw.at(3000, 3500).mode)
        // it does not wait for «revs to switch» again: it goes back on gas at idle too
        assertEquals(FuelMode.PETROL, sw.at(3500, 5000).mode)
        assertEquals(FuelMode.GAS, sw.at(4000, 900).mode)
    }

    @Test fun withoutThatLineTheGasStaysAtAnyRevs() {
        val sw = LpgSwitch()
        val r = rules.copy(petrolRpm = 0)
        sw.at(1000, 2000, r = r)
        assertEquals(FuelMode.GAS, sw.at(1500, 6500, r = r).mode)
        assertEquals(0, LpgRules().petrolRpm)
    }

    @Test fun gasRunningOutAtHighRevsIsSaidOnce() {
        val sw = LpgSwitch()
        sw.at(1000, 2000); sw.at(1500, 4500)
        assertTrue(sw.at(2000, 4500, left = 0.0).ranOut)
        assertFalse(sw.at(2500, 4500, left = 0.0).ranOut)
    }

    @Test fun theScreensSayWhyItIsOnPetrol() {
        val sw = LpgSwitch()
        val cfg = LpgCfg(enabled = true, rules = rules, usableL = 40.0)
        fun now(t: Long) = lpgNowOf(sw, t, cfg, 30.0, 10.0, 60.0, null, emptyList(), 10.0)
        sw.at(1000, 2000)
        assertEquals("На газу", LpgCalc.status(now(1000), rules.minRpm))
        sw.at(1500, 4500)
        assertEquals("На бензине: обороты от 3800", LpgCalc.status(now(1500), rules.minRpm))
        // the mark stays in its place, only unlit: the header must not jump at every pull
        assertEquals(false to "ГАЗ", LpgCalc.badge(now(1500)))
    }

    @Test fun theFormTakesTheRevsBackToPetrol() {
        fun lpg(back: String, min: String = "1600") = FuelInput.lpgForm("35", "60", min, "60", "80", "1,200", "1,200", "", "", methane = false, petrolRpm = back)
        assertEquals(3800, lpg("3800").petrolRpm)
        assertEquals(0, lpg("0").petrolRpm)
        assertTrue(lpg("0").errors.isEmpty())
        assertTrue(lpg("").errors.single().startsWith("Обороты возврата на бензин"))
        assertTrue("under the switch to gas", lpg("1500").errors.single().startsWith("Обороты возврата на бензин"))
        assertTrue(lpg("9000").errors.single().startsWith("Обороты возврата на бензин"))
    }

    // ---- «нет "AVCS впуск, правый"» (AVS)

    @Test fun withBothSidesOnTheRightIntakeHasItsNameToo() {
        assertNull("one side: the card stays «AVCS»", Metrics.avcsNames(both = false))
        assertEquals("AVCS впуск, правый" to "AVCS прав.", Metrics.avcsNames(both = true))
    }

    // ---- the log table's colours on a light theme (ecutunr)

    private fun Color.saturation(): Float { val m = maxOf(red, green, blue); return if (m == 0f) 0f else (m - minOf(red, green, blue)) / m }
    private fun contrast(a: Color, b: Color): Float { val x = a.luminance() + 0.05f; val y = b.luminance() + 0.05f; return if (x > y) x / y else y / x }

    @Test fun theBrightCellsAreBrightOnWhiteAndTheirNumbersReadable() {
        for (i in 0..32) {
            val soft = HeatColours.cell(i / 32f, bright = false).compositeOver(Color.White)
            val bright = HeatColours.cell(i / 32f, bright = true).compositeOver(Color.White)
            assertTrue("$i: ${bright.saturation()} against ${soft.saturation()}", bright.saturation() >= 0.65f && bright.saturation() > soft.saturation() + 0.2f)
            // the same on a dark theme: the cell covers what is under it
            assertEquals(bright, HeatColours.cell(i / 32f, bright = true).compositeOver(Color.Black))
            assertTrue("$i: ${contrast(HeatColours.BRIGHT_TEXT, bright)}", contrast(HeatColours.BRIGHT_TEXT, bright) >= 4.5f)
        }
        assertTrue("green", HeatColours.cell(0f, true).let { it.green > it.red })
        assertTrue("red", HeatColours.cell(1f, true).let { it.red > it.green })
    }

    @Test fun brightByItselfOnALightThemeAndAsPickedAnywhere() {
        assertTrue(HeatColours.bright(picked = null, darkTheme = false))
        assertFalse(HeatColours.bright(picked = null, darkTheme = true))
        assertFalse(HeatColours.bright(picked = false, darkTheme = false))
        assertTrue(HeatColours.bright(picked = true, darkTheme = true))
    }
}

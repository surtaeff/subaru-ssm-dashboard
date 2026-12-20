package kg.forester.sg

import kg.forester.sg.data.BoxBoard
import kg.forester.sg.data.LoadKind
import kg.forester.sg.data.Manual
import kg.forester.sg.data.OutChannel
import kg.forester.sg.data.OutTemplates
import kg.forester.sg.data.Relays
import kg.forester.sg.service.RelayEngine
import kg.forester.sg.service.RuleRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** «Включить на N с»: an output on by hand for a while, the safety rules first. */
class RelayPulseTest {
    private fun tpl(id: String) = OutTemplates.all.first { it.id == id }.make(1, "D4")

    @Before fun clean() { Relays.channels.value = emptyList(); Relays.timed.value = emptyMap(); Relays.allOff.value = false }
    @After fun after() { clean() }

    @Test fun onForItsTimeThenBackToTheRules() {
        val r = RuleRunner()
        // the water spray: by the rule only under boost
        val meth = tpl("meth")
        fun at(t: Long, until: Long?) = r.evaluate(meth, { when (it) { "boost" -> 0f; "afr" -> 14.7f; "rpm" -> 3000f; else -> null } }, t, false, until)
        assertFalse(at(0, null).want)
        val on = at(1_000, 6_000)
        assertTrue(on.want)
        assertEquals("Включено кнопкой на время: ещё 5 с", on.why)
        assertEquals("Включено кнопкой на время: ещё 1 с", at(5_500, 6_000).why)
        // the time is up: the rule decides again
        assertFalse(at(6_000, 6_000).want)
    }

    @Test fun aNeverRuleAndAllOffStillWin() {
        val r = RuleRunner()
        // the meth template never runs below 2500 rpm: a press at idle doesn't start the pump either
        val meth = tpl("meth")
        assertFalse(r.evaluate(meth, { if (it == "rpm") 900f else null }, 0, false, 10_000).want)
        // the screen button template: never with a weak battery, pressed or not
        val b = tpl("button")
        assertFalse(r.evaluate(b, { 11.5f }, 0, false, 10_000).want)
        assertTrue(r.evaluate(b, { 12.6f }, 1, false, 10_000).want)
        assertFalse(r.evaluate(b.copy(manual = Manual.ON), { 12.6f }, 2, true, 10_000).want)
    }

    @Test fun aPressBeatsAHandOff() {
        val r = RuleRunner()
        val b = tpl("button")
        assertEquals(Manual.OFF, b.manual)
        assertTrue(r.evaluate(b, { 12.6f }, 0, false, 5_000).want)
        assertFalse(r.evaluate(b, { 12.6f }, 5_000, false, 5_000).want)
    }

    @Test fun theLengthIsCapped() {
        val c = tpl("empty")
        assertEquals(10, Relays.pulseSeconds(c))
        assertEquals(Relays.MAX_PULSE_S, Relays.pulseSeconds(c.copy(pulseS = 600)))
        assertEquals(1, Relays.pulseSeconds(c.copy(pulseS = 0)))
        // the box's own «не дольше» is shorter: that one
        assertEquals(8, Relays.pulseSeconds(c.copy(pulseS = 30, maxOnS = 8)))
        assertEquals(30, Relays.pulseSeconds(c.copy(pulseS = 30, maxOnS = 0)))
    }

    @Test fun pressAndStop() {
        val c = tpl("empty").copy(pulseS = 5)
        Relays.channels.value = listOf(c)
        Relays.pulse(1, now = 1_000)
        assertEquals(6_000L, Relays.timed.value[1])
        assertTrue(Relays.pulsing(1, now = 5_999))
        assertFalse(Relays.pulsing(1, now = 6_000))
        Relays.stopPulse(1)
        assertNull(Relays.timed.value[1])
        // no such output: nothing
        Relays.pulse(7, now = 1_000)
        assertNull(Relays.timed.value[7])
    }

    /** The box away: no engine round drops the press whose time is up, it must not read as running («Стоп» stuck). */
    @Test fun aPressWhoseTimeIsUpIsOverWithoutTheEngine() {
        val c = tpl("empty").copy(pulseS = 5)
        Relays.channels.value = listOf(c)
        Relays.pulse(1, now = 1_000)
        assertTrue(Relays.running(Relays.timed.value[1], 5_999))
        assertFalse(Relays.running(Relays.timed.value[1], 6_000))
        assertFalse(Relays.running(null, 0))
        // the entry still there: a tap after the end starts a new press, it doesn't stop the old one
        assertEquals(6_000L, Relays.timed.value[1])
        Relays.togglePulse(1, now = 7_000)
        assertEquals(12_000L, Relays.timed.value[1])
        // a tap while it runs stops it
        Relays.togglePulse(1, now = 8_000)
        assertNull(Relays.timed.value[1])
    }

    @Test fun noPressUnderAllOff() {
        Relays.channels.value = listOf(tpl("empty"))
        Relays.allOff.value = true
        Relays.pulse(1, now = 1_000)
        assertNull(Relays.timed.value[1])
        // the rules given back: nothing left over from the press that didn't count
        Relays.allOff.value = false
        assertFalse(Relays.pulsing(1, now = 2_000))
        Relays.pulse(1, now = 2_000)
        assertTrue(Relays.pulsing(1, now = 2_500))
    }

    @Test fun theTimedButtonIsNoLevel() {
        val led = OutChannel(1, "D9", "LED", "light", LoadKind.LED, false, 0, 0, 0, kg.forester.sg.data.LostState.OFF)
        val pin = BoxBoard.entries.first { it.pwmPins.isNotEmpty() }.let { b -> led.copy(pin = b.pwmPins.first()) to b }
        assertTrue(pin.first.copy(widget = "slider").pwm(pin.second))
        assertFalse(pin.first.copy(widget = "pulse").pwm(pin.second))
        // stored and read back
        val back = OutChannel.fromJson(c().toJson())
        assertEquals(20, back.pulseS)
        assertEquals("pulse", back.widget)
        assertEquals(10, OutChannel.fromJson(c().toJson().apply { remove("pulse") }).pulseS)
    }

    @Test fun theBoxEndsAPressByItself() {
        // the time left and a little more: the app's own «O» comes first, the box's end is the backstop
        assertEquals("P 3 11500", RelayEngine.pulseCmd(3, until = 11_000, now = 1_000))
        assertEquals("P 3 1500", RelayEngine.pulseCmd(3, until = 1_000, now = 1_000))
        // the box takes at most a minute; a press of 60 s is refreshed by the resend every 3 s
        assertEquals("P 3 60000", RelayEngine.pulseCmd(3, until = 61_000, now = 1_000))
        assertEquals("P 3 1", RelayEngine.pulseCmd(3, until = 0, now = 5_000))
    }

    /** «Включить на время» as its own start among «Добавить выход» (Yaroslav found only the water-methanol there). */
    @Test fun theTimedTemplateIsOnlyAPress() {
        val t = tpl("pulse")
        assertEquals("pulse", t.widget)
        assertEquals(10, Relays.pulseSeconds(t))
        assertEquals(Manual.OFF, t.manual)
        val r = RuleRunner()
        // off until pressed, and says so
        val idle = r.evaluate(t, { 12.6f }, 0, false, null)
        assertFalse(idle.want)
        assertEquals("Выключено. Кнопка включает на 10 с", idle.why)
        // pressed: on for its time, then off by itself
        assertTrue(r.evaluate(t, { 12.6f }, 1_000, false, 11_000).want)
        assertFalse(r.evaluate(t, { 12.6f }, 11_000, false, 11_000).want)
        // a flat battery: not even pressed
        assertFalse(r.evaluate(t, { 11.5f }, 2_000, false, 12_000).want)
        // the box's own guard is the press's cap too
        assertEquals(Relays.MAX_PULSE_S, t.maxOnS)
    }

    private fun c() = tpl("empty").copy(pulseS = 20, widget = "pulse")
}

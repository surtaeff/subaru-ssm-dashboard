package kg.forester.sg

import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.RuleInput
import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuParams
import kg.forester.sg.ssm.TcuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Real drives of healthy cars through the rules: no warning they don't deserve. The fixtures (test resources, logs/)
 * are the ECU and TCU answers of exchange logs, nothing else: «<ms> E|T <addresses> <data>» decoded here with the
 * app's own EcuParams/TcuParams. An exchange log keeps a full sample now and then (every 1 to 15 s, a minute at
 * times): each is held, repeated every half second, up to the next one while the engine ran at both ends (up to two
 * minutes); a longer gap or a stopped engine between is the ignition off. The EJ20T and EZ30 logs are short (half a
 * minute to a minute of driving): they check the values of a cruise; the A41009's has twenty minutes with a long
 * idle in D.
 */
class LogReplayTest {
    private class Sample(val ms: Long, val tcu: Boolean, val addrs: IntArray, val raw: ByteArray)

    private fun load(name: String): Pair<EcuInit?, List<Sample>> {
        var init: EcuInit? = null
        val out = ArrayList<Sample>()
        for (line in File("src/test/resources/logs/$name").readLines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val p = line.split(' ')
            if (p[0] == "INIT") {
                init = EcuInit(p[1], p[2], p[3].chunked(2).map { it.toInt(16).toByte() }.toByteArray())
                continue
            }
            out += Sample(p[0].toLong(), p[1] == "T", p[2].split(',').map { it.toInt(16) }.toIntArray(),
                p[3].chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        }
        return init to out
    }

    /** The highest level each alert id reached over the drive. */
    private fun replay(name: String, automatic: Boolean, litres: Float, turbo: Boolean, tcuData: Boolean = true): Map<String, Alerts.Level> {
        val (init, samples) = load(name)
        val fired = HashMap<String, Alerts.Level>()
        val a = Analyzer(MemoryRuleStore(), { id, _, level: Alerts.Level, _ -> if ((fired[id]?.ordinal ?: -1) < level.ordinal) fired[id] = level }) { }
        val base = 1_000_000_000L
        var prev: EcuSnapshot? = null
        var tcu: TcuSnapshot? = null
        fun feed(e: EcuSnapshot) = a.process(RuleInput(e, tcu?.takeIf { e.timeMs - it.timeMs in 0L..30_000L }?.copy(timeMs = e.timeMs), e.timeMs,
            automatic = automatic, displacementL = litres, turbo = turbo))
        // the log has full rounds and shorter reads between them (a fast-poll frame, the ticked parameters): each
        // address keeps its last byte, as the app's own snapshot does between rounds
        val latest = LinkedHashMap<Int, Byte>()
        for (s in samples) {
            val t = base + s.ms
            if (s.tcu) { if (tcuData) tcu = TcuParams.decode(s.addrs, s.raw, t); continue }
            s.addrs.forEachIndexed { i, a -> latest[a] = s.raw[i] }
            if (EcuParams.RPM_H !in s.addrs) continue
            val addrs = latest.keys.toIntArray()
            val skip = init?.let { EcuParams.unsupported(it, addrs) } ?: emptySet()
            val e = EcuParams.decode(addrs, latest.values.toByteArray(), t, skip)
            if (e.rpm == null) continue
            prev?.let { p ->
                if (t - p.timeMs in 1_000L..120_000L && (p.rpm ?: 0) > 400 && (e.rpm ?: 0) > 400) {
                    var k = p.timeMs + 500
                    while (k < t) { feed(p.copy(timeMs = k)); k += 500 }
                }
            }
            feed(e)
            prev = e
        }
        return fired
    }

    private fun loud(fired: Map<String, Alerts.Level>) = fired.filterValues { it != Alerts.Level.INFO }.keys

    @Test fun anEj20TurboWithA4eatStandingInDrive() {
        val fired = replay("ej20t-4eat.txt", automatic = true, litres = 2.0f, turbo = true)
        assertEquals("$fired", emptySet<String>(), loud(fired))
    }

    @Test fun anEz30WithA5eat() {
        val fired = replay("ez30-5eat.txt", automatic = true, litres = 3.0f, turbo = false)
        assertEquals("$fired", emptySet<String>(), loud(fired))
    }

    @Test fun anA41009Automatic() {
        val fired = replay("a41009-at.txt", automatic = true, litres = 2.0f, turbo = false)
        assertEquals("$fired", emptySet<String>(), loud(fired))
    }

    @Test fun theLongDriveDoesReachTheIdleRules() {
        // the A41009's warm idle (2.45 g/s at 685 rpm) taken for a 3.6-litre engine's: «too little air at idle». Proof
        // that the replay gets to a warm idle long enough for the rules, so the silence above means something
        val fired = replay("a41009-at.txt", automatic = false, litres = 3.6f, turbo = false)
        assertTrue("$fired", "idleMaf" in fired)
    }
}

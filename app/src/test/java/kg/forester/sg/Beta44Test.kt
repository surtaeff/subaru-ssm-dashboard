package kg.forester.sg

import kg.forester.sg.data.KnockStats
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.FreezeNote
import kg.forester.sg.service.LinkAwake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A phone with its screen off must not sleep through a log, and says so when it did. */
class Beta44Test {
    @Test fun theLockIsRenewedWhileTheEcuAnswersAndRunsOutAfter() {
        val held = ArrayList<Long>(); var now = 0L
        val a = LinkAwake { ms -> assertEquals(LinkAwake.HOLD_MS, ms); held.add(now) }
        // ten samples a second for a minute and a half
        while (now <= 90_000) { a.sample(now); now += 100 }
        assertEquals(listOf(0L, 20_000L, 40_000L, 60_000L, 80_000L), held)
        // the slowest units give a sample in 0.7 s, a stuck one in 10 s: the lock must not run out between two renewals
        assertTrue(LinkAwake.RENEW_MS + 30_000 <= LinkAwake.HOLD_MS)
        // after an hour without the ECU the first sample takes it at once
        now = 3_700_000; a.sample(now); assertEquals(now, held.last())
    }

    @Test fun onlyAFreezeThatCutTheReadingIsWorthAWord() {
        // the log of 2026-12-30: frozen for 229.8 s and 72.7 s, the last sample under a second before
        assertTrue(FreezeNote.cut(229_800, 1_000_000, 1_000_000 - 229_800 - 640))
        assertTrue(FreezeNote.cut(72_700, 500_000, 500_000 - 72_700 - 640))
        // the first sample after the freeze may come before the watch looks
        assertTrue(FreezeNote.cut(72_700, 500_000, 499_990))
        // the cable was out for ten minutes already, the app sat in the background
        assertFalse(FreezeNote.cut(386_900, 1_000_000, 1_000_000 - 386_900 - 600_000))
        // never read an ECU in this run; a freeze of a few seconds
        assertFalse(FreezeNote.cut(94_200, 1_000_000, 0))
        assertFalse(FreezeNote.cut(4_600, 1_000_000, 995_000))
    }

    @Test fun theLengthIsSaidInWords() {
        assertEquals("3 мин 50 с", FreezeNote.words(229_800))
        assertEquals("1 мин 13 с", FreezeNote.words(72_700))
        assertEquals("45 с", FreezeNote.words(45_200))
    }

    @Test fun theWatchTellsAboutTheFreeze() {
        assertTrue(File("src/main/java/kg/forester/sg/CarPulseApp.kt").readText().contains("MainWatch.onFrozen = { ms, now -> kg.forester.sg.service.FreezeNote.frozen(this, ms, now) }"))
        assertTrue(File("src/main/java/kg/forester/sg/MainActivity.kt").readText().contains("FreezeAdvice(!setup)"))
    }

    /** «Обучение по детонации» warned of about -3° while the counter on the home screen stood at 0 (a ROM without an FBKC address). */
    @Test fun aLearnedPullCountsWithoutAnFbkcToo() {
        assertEquals(-3f, EngineGuard.livePull(0f, null, false, -3f)!!, 0f)
        assertEquals(-3f, EngineGuard.livePull(null, null, false, -3f)!!, 0f)
        // the standard byte carries the advance: a plus there hides no pull
        assertEquals(-3f, EngineGuard.livePull(3.2f, null, false, -3f)!!, 0f)
        assertTrue(EngineGuard.livePull(3.2f, null, false, -3f)!! <= KnockStats.START_DEG)
        // the byte holds the learned part already on some ROMs: the deeper of the two, never their sum
        assertEquals(-2.8f, EngineGuard.livePull(-2.8f, null, false, -1.4f)!!, 0f)
        // an FBKC of a sibling ROM reading a constant 0 hides it no more either
        assertEquals(-3f, EngineGuard.livePull(1f, 0f, false, -3f)!!, 0f)
        // nothing learned: as before
        assertEquals(3.2f, EngineGuard.livePull(3.2f, null, false, 0f)!!, 0f)
        assertEquals(3.2f, EngineGuard.livePull(3.2f, null, false, 0.5f)!!, 0f)
        assertEquals(null, EngineGuard.livePull(null, null, false, 0f))
    }

    @Test fun aPlateauOfOneCellIsAPeak() {
        // a torque with one cell above 97 % of its top, as on the screen of 2026-12-30 («Плато момента 2950–2950, было 3150–3150»)
        fun c(top: Int) = (2050..6050 step 100).map { rpm ->
            val nm = if (rpm == top) 417f else 340f - rpm / 100f
            kg.forester.sg.service.DynoPoint(rpm, nm * rpm / 7024f, nm)
        }
        assertEquals("Пик момента на 2950, было 3150 (-200)", kg.forester.sg.service.DynoCalc.compareLines(c(2950), c(3150))[0])
        assertEquals("Пик момента на 2950", kg.forester.sg.service.DynoCalc.compareLines(c(2950), null)[0])
    }

    /** The published cable for these units has three wires and no resistor (alcyone.org.uk/ssm): it is for a weak signal only. */
    @Test fun theOldCarsCableNeedsNoResistorAtFirst() {
        val s = File("src/main/java/kg/forester/sg/ui/CarSetup.kt").readText()
        assertTrue(s.contains("Если блок молчит или идёт мусор, \" +"))
        assertFalse(s.contains("RX на контакт 13 и резистор"))
    }

    private val ratio = 46.5 // rpm per km/h, the fourth gear of the car whose curve had teeth
    /** The power at the wheels the made-up engine gives, hp: a torque falling slowly from 3000, faster from 5000. */
    private fun truth(rpm: Double): Double {
        val nm = when { rpm < 3000 -> 180 + (rpm - 1500) * 160 / 1500; rpm < 5000 -> 340 - (rpm - 3000) / 100; else -> 320 - (rpm - 5000) * 110 / 2500 }
        return nm * rpm * Math.PI / 30 / 735.5
    }

    /** Its pull at 23 samples a second as the ECU told it: rpm off by up to [rough], from the 6th second a full read's hole every 2.7 s. */
    private fun pull(rough: Double, seed: Int): List<kg.forester.sg.service.DynoSample> {
        val rnd = java.util.Random(seed.toLong())
        val out = ArrayList<kg.forester.sg.service.DynoSample>()
        var rpm = 1600.0; var t = 0.0; var next = 0.0; var hole = 6.0
        val m = 1620.0
        while (rpm < 7500) {
            val v = rpm / ratio / 3.6
            val a = (truth(rpm) * 735.5 / v - 0.5 * 1.2 * 0.85 * v * v - 0.015 * m * 9.81) / (m * kg.forester.sg.service.PerfCalc.rotatingMass(rpm.toInt(), v))
            rpm += a * 3.6 * ratio * 0.002; t += 0.002
            if (t < next) continue
            if (t >= hole) { // the full frame alone in its hole, its rpm older than its time
                out += kg.forester.sg.service.DynoSample((t * 1000).toLong() + 720, (rpm + a * 3.6 * ratio * 0.45).toInt(), (v * 3.6).toInt().toFloat(), 100f, 100f)
                next = t + 0.885; hole = t + 2.7
            } else {
                val off = rough * (0.8 * Math.sin(t * 2 * Math.PI * 7.3 + seed) + 1.2 * (rnd.nextDouble() - 0.5))
                out += kg.forester.sg.service.DynoSample((t * 1000).toLong(), (rpm + off).toInt(), (v * 3.6).toInt().toFloat(), 100f, 100f)
                next = t + 0.044
            }
        }
        return out
    }

    /** «Пила» above 6000 rpm on a real pull (2026-12-30): the rpm came off by ±50 from frame to frame, and the window took it for power. */
    @Test fun unevenRevsMakeNoTeeth() {
        val top = (1600..7500 step 50).maxOf { truth(it.toDouble()) }
        for (seed in 1..8) {
            val c = kg.forester.sg.service.DynoCalc.curve(pull(40.0, seed), 1620f, 1f).filter { it.rpm in 4500..7400 }
            // beta45 puts the power at the middle of its window: fewer points beside the holes, all of them nearer the truth
            assertTrue("seed $seed: the curve goes to the end, ${c.map { it.rpm }}", c.last().rpm >= 7000 && c.size >= 9)
            val rms = Math.sqrt(c.map { val e = it.hp / truth(it.rpm.toDouble()) - 1; e * e }.average())
            assertTrue("seed $seed: off by ${"%.1f".format(rms * 100)} %", rms < 0.04)
            assertTrue("seed $seed: the peak ${c.maxOf { it.hp }} of $top", c.maxOf { it.hp } < top * 1.05)
        }
        // even revs keep the narrow window: nothing is rounded off
        val c = kg.forester.sg.service.DynoCalc.curve(pull(3.0, 1), 1620f, 1f)
        for (p in c.filter { it.rpm in 2500..7300 }) assertEquals("at ${p.rpm}", truth(p.rpm.toDouble()), p.hp.toDouble(), truth(p.rpm.toDouble()) * 0.03)
    }

    /** A car's older pulls stood in the editor without the boost and the mixture beside newer ones with them, and it read as a fault. */
    @Test fun aPullWithoutItsMomentSaysWhy() {
        val old = kg.forester.sg.data.KnockCell(1, 0, -1.5f)
        assertEquals("Наддува и смеси у этого отката нет: они записываются с beta42", kg.forester.sg.rom.RomKnock.momentLine(listOf(old)))
        assertTrue(kg.forester.sg.rom.RomKnock.momentLine(listOf(old.copy(boostKpa = 55f, afr = 13.6f)))!!.startsWith("В момент самого глубокого отката: наддув"))
        assertEquals("Наддува и смеси у самого глубокого отката нет: они записываются с beta42", kg.forester.sg.rom.RomKnock.momentLine(listOf(old.copy(count = 2))))
        assertEquals(null, kg.forester.sg.rom.RomKnock.momentLine(emptyList()))
    }

    /** A cable made for a pre-1999 car never hears itself, and its owner was sent to look for the fault in it (3LGVHJL9). */
    @Test fun noEchoIsNoFaultOfAnOldCarsCable() {
        val t = kg.forester.sg.service.NoAnswerText.of("KKL, K-Line, DTR 0 RTS 0", echo = false, obdFailed = false)
        assertTrue(t, "12 и 13 это нормально" in t && "до 1999 года" in t)
        val i18n = kg.forester.sg.data.I18n
        i18n.install(java.io.File("src/main/assets/i18n/en.tsv").readLines()); i18n.english = true
        try { assertTrue(kg.forester.sg.data.tr(t), kg.forester.sg.data.tr(t).endsWith("the app will ask by the old protocol too")) }
        finally { i18n.english = false; i18n.install(emptyList()) }
    }
}

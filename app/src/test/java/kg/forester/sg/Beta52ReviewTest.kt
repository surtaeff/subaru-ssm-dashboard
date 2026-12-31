package kg.forester.sg

import kg.forester.sg.data.I18n
import kg.forester.sg.data.LogRole
import kg.forester.sg.data.tr
import kg.forester.sg.service.LogReview
import kg.forester.sg.service.LogReview.Level
import kg.forester.sg.service.LogReview.Topic
import kg.forester.sg.service.PullFinder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Разбор» of a written log, on made-up drives. */
class Beta52ReviewTest {
    /** A warm drive of [min] minutes, five rows a second: 3 minutes standing, then 72 km/h; every column can be bent. */
    private class Drive(min: Int = 20) {
        val n = min * 60 * 5
        val t = DoubleArray(n) { it / 5.0 }
        val c = HashMap<String, FloatArray>()
        fun set(key: String, f: (Double) -> Float) { c[key] = FloatArray(n) { f(t[it]) } }

        init {
            val go = { s: Double -> s >= 180 }
            set("rpm") { if (go(it)) 2400f else 700f }
            set("speed_kmh") { if (go(it)) 72f else 0f }
            set("coolant_c") { 90f }
            set("throttle_pct") { if (go(it)) 20f else 3f }
            set("pedal_pct") { if (go(it)) 20f else 0f }
            set("maf_gs") { if (go(it)) 20f else 3f }
            set("load_grev") { if (go(it)) 0.9f else 0.3f }
            set("inj_pw_ms") { 3f }
            set("af_corr_pct") { if ((it * 5).toInt() % 2 == 0) 1f else -1f }
            set("af_learn_pct") { 3f }
            set("fuel_lh") { 7.2f }
            set("battery_v") { 14.1f }
            set("iam") { 1f }
            set("fbkc_deg") { 0f }
            set("flkc_deg") { 0f }
            for (i in 1..4) set("misfire_c$i") { 0f }
        }

        fun pulls() = PullFinder.find(t, c["rpm"], c["pedal_pct"], c["throttle_pct"], c["boost_kpa"], c["fbkc_deg"], c["afr"], null)
        fun review() = LogReview.of(t, pulls(), LogReview.Car()) { c[it] }
        fun line(topic: Topic) = review()!!.lines.firstOrNull { it.topic == topic }
    }

    @Test
    fun aHealthyDriveIsAllGood() {
        val r = Drive().review()!!
        assertEquals(listOf(Topic.CHARGE, Topic.HEAT, Topic.KNOCK, Topic.MISFIRE, Topic.MIXTURE), r.lines.map { it.topic }.sortedBy { it.name })
        assertTrue(r.lines.joinToString { "${it.level} ${it.text}" }, r.lines.all { it.level == Level.GOOD })
        // 17 minutes at 72 km/h; 20 minutes at 7.2 l/h
        assertEquals(20.4, r.trip!!.km, 0.1)
        assertEquals(2.4, r.trip!!.litres!!, 0.02)
        assertEquals(1200.0, r.trip!!.seconds, 1.0)
    }

    @Test
    fun theMixtureIsJudgedByTheLiveRulesNumbers() {
        fun with(learn: Float) = Drive().apply { set("af_learn_pct") { learn } }.line(Topic.MIXTURE)!!
        assertEquals(Level.GOOD, with(9f).level)
        assertEquals(Level.NOTE, with(12f).level)
        assertEquals(Level.WARN, with(18f).level)
        assertEquals(Level.NOTE, with(-12f).level)
        assertEquals(Level.WARN, with(-18f).level)
        assertTrue(with(18f).text, "+18" in with(18f).text)
    }

    @Test
    fun aColdEngineAndAnOpenLoopSayNothingAboutTheMixture() {
        val cold = Drive().apply { set("coolant_c") { 50f }; set("af_learn_pct") { 20f } }
        assertNull(cold.line(Topic.MIXTURE))
        assertTrue(cold.review()!!.missing.toString(), Topic.MIXTURE in cold.review()!!.missing)
        val open = Drive().apply { set("af_corr_pct") { 0f }; set("af_learn_pct") { 20f } }
        assertNull(open.line(Topic.MIXTURE))
    }

    @Test
    fun moreAtASmallFlowIsToldApart() {
        // half of the way gently, half of it with 35 g/s
        val d = Drive().apply { set("maf_gs") { if (it < 180) 3f else if (it < 700) 8f else 35f }; set("af_learn_pct") { if (it < 700) 13f else 5f } }
        val l = d.line(Topic.SMALL_FLOW)
        assertNotNull(l)
        assertEquals(Level.NOTE, l!!.level)
        assertTrue(l.text, "+13" in l.text && "+5" in l.text)
        // a real drive of 150 km had 10.9 and 6.4: enough to be told
        val real = Drive().apply { set("maf_gs") { if (it < 180) 3f else if (it < 700) 8f else 35f }; set("af_learn_pct") { if (it < 700) 10.9f else 6.4f } }
        assertEquals(Level.NOTE, real.line(Topic.SMALL_FLOW)!!.level)
        assertNull(Drive().line(Topic.SMALL_FLOW))
    }

    @Test
    fun pullsForKnockAreCountedWhereTheyMeanSomething() {
        val d = Drive().apply {
            // two under load, the deeper at 600 s; one at a light load, which is the sensor's noise
            set("fbkc_deg") { if (it in 400.0..401.0) -2.8f else if (it in 600.0..602.0) -5.6f else if (it in 60.0..61.0) -7f else 0f }
        }
        val l = d.line(Topic.KNOCK)!!
        assertEquals(Level.WARN, l.level)
        assertEquals(600.0, l.atS!!, 1.0)
        assertTrue(l.text, "2" in l.text && Regex("5[.,]6").containsMatchIn(l.text) && "7" !in l.text)
        assertEquals(Level.NOTE, Drive().apply { set("fbkc_deg") { if (it in 400.0..401.0) -2.8f else 0f } }.line(Topic.KNOCK)!!.level)
        assertEquals(Level.NOTE, Drive().apply { set("flkc_deg") { if (it > 400) -1.8f else 0f } }.line(Topic.KNOCK)!!.level)
        assertEquals(Level.WARN, Drive().apply { set("flkc_deg") { if (it > 400) -3.2f else 0f } }.line(Topic.KNOCK)!!.level)
    }

    @Test
    fun aLowMultiplierIsAWarningAndAClimbingOneANote() {
        // low with knock beside it; low alone is as often a battery taken off a day ago, and no knock is claimed then
        val knocks = Drive().apply { set("iam") { 0.5f }; set("fbkc_deg") { if (it in 400.0..401.0) -2.8f else 0f } }.line(Topic.KNOCK)!!
        assertEquals(Level.WARN, knocks.level)
        val alone = Drive().apply { set("iam") { 0.5f } }.line(Topic.KNOCK)!!
        assertEquals(Level.NOTE, alone.level)
        assertTrue(alone.text, "сброс" in alone.text)
        // it was so all the way: there is no moment to show
        assertNull(alone.atS)
        // it fell on the way: that is knock, and there it is
        val fell = Drive().apply { set("iam") { if (it < 700) 1f else 0.6f } }.line(Topic.KNOCK)!!
        assertEquals(Level.WARN, fell.level)
        assertEquals(700.0, fell.atS!!, 1.0)
        // after a reset the ECU brings it up by itself
        assertEquals(Level.NOTE, Drive().apply { set("iam") { if (it < 600) 0.5f else 0.7f } }.line(Topic.KNOCK)!!.level)
        assertEquals(Level.GOOD, Drive().line(Topic.KNOCK)!!.level)
    }

    @Test
    fun aMissingCylinderIsNamed() {
        // forty a minute in the third from the tenth minute on
        val d = Drive().apply { set("misfire_c3") { if (it < 600) 0f else ((it - 600) / 1.5).toInt().toFloat() } }
        val l = d.line(Topic.MISFIRE)!!
        assertEquals(Level.WARN, l.level)
        assertTrue(l.text, "3" in l.text)
        assertTrue("${l.atS}", l.atS!! in 600.0..700.0)
    }

    @Test
    fun heatIsTakenFromMoreThanOneReading() {
        val hot = Drive().apply { set("coolant_c") { if (it in 800.0..820.0) 107f else 90f } }.line(Topic.HEAT)!!
        assertEquals(Level.WARN, hot.level)
        assertTrue("${hot.atS}", hot.atS!! in 799.0..821.0)
        val spike = Drive().apply { c.getValue("coolant_c")[2000] = 140f }.line(Topic.HEAT)!!
        assertEquals(Level.GOOD, spike.level)
        assertEquals(Level.WARN, Drive().apply { set("atf_c") { if (it > 900) 112f else 80f } }.line(Topic.ATF)!!.level)
        assertEquals(Level.GOOD, Drive().apply { set("atf_c") { 85f } }.line(Topic.ATF)!!.level)
    }

    @Test
    fun aThermostatStuckOpen() {
        val d = Drive(35).apply { set("coolant_c") { (10 + it / 20).toFloat().coerceAtMost(65f) } }
        val l = d.line(Topic.HEAT)!!
        assertEquals(Level.WARN, l.level)
        assertTrue(l.text, "термостат" in l.text)
    }

    @Test
    fun theChargeCutOutIsNoDeadAlternator() {
        assertEquals(Level.WARN, Drive().apply { set("battery_v") { 12.4f } }.line(Topic.CHARGE)!!.level)
        assertEquals(Level.GOOD, Drive().apply { set("battery_v") { if (it < 300) 14.2f else 12.8f } }.line(Topic.CHARGE)!!.level)
        assertEquals(Level.WARN, Drive().apply { set("battery_v") { 15.3f } }.line(Topic.CHARGE)!!.level)
    }

    private fun boosted(afr: Float) = Drive().apply {
        val on = 500.0..505.0
        set("rpm") { if (it in on) (2500 + (it - 500) * 700).toFloat() else 2400f }
        set("pedal_pct") { if (it in on) 100f else 20f }
        set("throttle_pct") { if (it in on) 100f else 20f }
        set("boost_kpa") { if (it in on) 85f else -40f }
        set("afr") { if (it in on) afr else 14.7f }
    }

    @Test
    fun theMixtureUnderBoost() {
        assertEquals(1, boosted(11.2f).pulls()!!.pulls.size)
        assertEquals(Level.GOOD, boosted(11.2f).line(Topic.BOOST_MIXTURE)!!.level)
        assertEquals(Level.NOTE, boosted(13.0f).line(Topic.BOOST_MIXTURE)!!.level)
        val lean = boosted(14.6f).line(Topic.BOOST_MIXTURE)!!
        assertEquals(Level.WARN, lean.level)
        assertTrue("${lean.atS}", lean.atS!! in 499.0..506.0)
        // no full-throttle pull under boost: nothing is said
        assertNull(Drive().line(Topic.BOOST_MIXTURE))
    }

    @Test
    fun theWorstComesFirstAndWhatIsNotInTheFileIsNamed() {
        val d = Drive().apply { set("battery_v") { 12.4f }; set("af_learn_pct") { 12f }; c.remove("misfire_c1"); c.remove("misfire_c2"); c.remove("misfire_c3"); c.remove("misfire_c4") }
        val r = d.review()!!
        assertEquals(listOf(Level.WARN, Level.NOTE), r.lines.take(2).map { it.level })
        assertEquals(r.lines.map { it.level }, r.lines.map { it.level }.sortedByDescending { it.ordinal })
        assertTrue(Topic.MISFIRE in r.missing)
        assertFalse(Topic.KNOCK in r.missing)
        // without the revs, or a file of half a minute, there is nothing to say
        assertNull(LogReview.of(d.t, null, LogReview.Car()) { null })
        assertNull(LogReview.of(d.t.copyOf(150), null, LogReview.Car()) { k -> d.c[k]?.copyOf(150) })
    }

    @Test
    fun anotherProgramsColumnsComeInOurUnits() {
        val v = floatArrayOf(194f, 32f)
        assertEquals(listOf(90f, 0f), LogRole.metric(LogRole.COOLANT, v, "°F")!!.toList())
        assertEquals(listOf(194f, 32f), LogRole.metric(LogRole.COOLANT, v, "°C")!!.toList())
        // a temperature of no known unit is not guessed
        assertNull(LogRole.metric(LogRole.COOLANT, v, ""))
        assertEquals(312.2f, LogRole.metric(LogRole.SPEED, v, "mph")!![0], 0.1f)
        assertNull(LogRole.metric(LogRole.MAF, v, "lb/min"))
        assertEquals(14.7f, LogRole.metric(LogRole.AFR, floatArrayOf(1f), "lambda")!![0], 0.001f)
    }

    /** Two and a half hours at eleven rows a second: the log opens on a head unit, not only on a computer. */
    @Test
    fun aLongDriveIsGoneThroughQuickly() {
        val d = Drive(330)
        d.review()
        val from = System.nanoTime()
        repeat(5) { assertNotNull(d.review()) }
        val ms = (System.nanoTime() - from) / 5_000_000
        assertTrue("$ms ms for ${d.n} rows", ms < 60)
    }

    /** Every line a review can give is English through and through, those made of several sentences too. */
    @Test
    fun theReviewIsTranslated() {
        val drives = listOf(
            Drive(), boosted(11.2f), boosted(13.0f), boosted(14.6f),
            Drive().apply { set("af_learn_pct") { 12f }; set("battery_v") { 12.4f }; set("atf_c") { 104f }; set("inj_duty_pct") { 90f } },
            Drive().apply { set("af_learn_pct") { -12f }; set("battery_v") { 15.3f }; set("atf_c") { 115f }; set("coolant_c") { 103f } },
            Drive().apply { set("af_learn_pct") { 18f }; set("coolant_c") { 108f }; set("atf_c") { 85f } },
            Drive().apply { set("af_learn_pct") { -18f } },
            Drive().apply { set("maf_gs") { if (it < 180) 3f else if (it < 700) 8f else 35f }; set("af_learn_pct") { if (it < 700) 13f else 5f } },
            Drive(35).apply { set("coolant_c") { (10 + it / 20).toFloat().coerceAtMost(65f) } },
            Drive().apply { set("iam") { 0.5f }; set("fbkc_deg") { if (it in 400.0..401.0) -5.6f else 0f }; set("flkc_deg") { -3.2f } },
            Drive().apply { set("iam") { if (it < 600) 0.5f else 0.7f }; set("fbkc_deg") { if (it in 400.0..401.0) -2.8f else 0f } },
            Drive().apply { set("iam") { 0.8f }; c.remove("fbkc_deg"); c.remove("flkc_deg") }, Drive().apply { set("iam") { if (it < 700) 1f else 0.6f } },
            Drive().apply { set("misfire_c3") { if (it < 600) 0f else ((it - 600) / 1.5).toInt().toFloat() } },
            Drive().apply { for (i in 1..4) set("misfire_c$i") { if (it < 600) 0f else ((it - 600) / 3).toInt().toFloat() } },
        )
        I18n.install(java.io.File("src/main/assets/i18n/en.tsv").readLines())
        I18n.english = true
        try {
            val said = drives.flatMap { it.review()!!.lines }.flatMap { listOf(tr(it.topic.title), tr(it.text)) }.toSet() + Topic.entries.map { tr(it.title) }
            val russian = said.filter { s -> s.any { it in 'а'..'я' || it in 'А'..'Я' } }
            assertTrue(russian.joinToString("\n"), russian.isEmpty())
            assertTrue(said.size.toString(), said.size > 35)
        } finally {
            I18n.english = false
        }
    }
}

package kg.forester.sg.service

import kg.forester.sg.data.IamScale
import kg.forester.sg.data.KnockMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * «Разбор» of a log already written: what of it is as it should be, what is not and where (asked for by a user,
 * 2026-12-31). The numbers are the live rules' own ([Analyzer], [MisfireWatch], [CoolLimits], [LeanBoost]), so that the
 * log is not judged otherwise than the drive was; nothing is guessed, and what the file has no columns for is named.
 *
 * Fed with the file's own metric columns, NaN for an empty cell.
 */
object LogReview {
    /** In the order they matter: the worst is the last. */
    enum class Level { GOOD, NOTE, WARN }

    /** [columns]: what to look at on the charts, the first the most telling. */
    enum class Topic(val title: String, vararg val columns: String) {
        MIXTURE("Топливные коррекции", "af_learn_pct", "af_corr_pct", "maf_gs", "rpm"),
        SMALL_FLOW("Коррекции на малом газу", "af_learn_pct", "af_corr_pct", "maf_gs", "rpm"),
        BOOST_MIXTURE("Смесь под наддувом", "afr", "wideband_afr", "boost_kpa", "rpm"),
        KNOCK("Детонация", "fbkc_deg", "flkc_deg", "iam", "load_grev", "rpm"),
        MISFIRE("Пропуски зажигания", "misfire_c1", "misfire_c2", "misfire_c3", "misfire_c4", "misfire_c5", "misfire_c6", "rpm"),
        INJECTORS("Форсунки", "inj_duty_pct", "boost_kpa", "rpm"),
        HEAT("Температура мотора", "coolant_c", "speed_kmh", "rpm"),
        ATF("Температура коробки", "atf_c", "speed_kmh", "rpm"),
        CHARGE("Зарядка", "battery_v", "rpm"),
    }

    /** [atS]: the moment of the log where it is seen best, s; null when it is about all of it. */
    data class Line(val topic: Topic, val level: Level, val text: String, val atS: Double? = null)

    /** [litres]: by the log's own fuel rate, null without one. */
    data class Trip(val km: Double, val seconds: Double, val litres: Double?)

    data class Review(val trip: Trip?, val lines: List<Line>, val missing: List<Topic>)

    /** What the log can't tell: the car it is of. [other]: not a Subaru; [warmC], [stuckOpenC]: by its thermostat (see [Warmup]). */
    class Car(
        val cool: CoolLimits = CoolLimits.EJ, val other: Boolean = false, val diesel: Boolean = false,
        val warmC: Float = Warmup.rulesWarmC(null).toFloat(), val stuckOpenC: Int = Warmup.stuckOpenC(null),
    )

    /** A file shorter than this says nothing, s. */
    private const val SHORTEST_S = 60.0
    /** Of steady driving, or standing, for a mean of the trims, s. */
    private const val TRIM_S = 60.0
    private const val FLOW_S = 30.0
    private const val SMALL_GS = 10f
    private const val LARGE_GS = 25f

    private class Mean { var s = 0.0; var sum = 0.0; fun add(v: Float, dt: Double) { s += dt; sum += v * dt }; fun of(min: Double) = if (s >= min) sum / s else null }

    fun of(t: DoubleArray, pulls: PullFinder.Found?, car: Car = Car(), col: (String) -> FloatArray?): Review? {
        if (t.size < 30 || t.last() - t.first() < SHORTEST_S) return null
        val rpm = col("rpm") ?: return null
        return Walk(t, rpm, pulls, car, col).review()
    }

    private class Walk(val t: DoubleArray, val rpm: FloatArray, val pulls: PullFinder.Found?, val car: Car, col: (String) -> FloatArray?) {
        val n = t.size
        /** What lies between two rows further apart was not recorded: it counts for nothing. */
        val gap = Pauses.of(t)?.limitS ?: (Pauses.MIN_MS / 1000.0)
        val speed = col("speed_kmh"); val coolant = col("coolant_c"); val thr = col("throttle_pct") ?: col("pedal_pct")
        val maf = col("maf_gs"); val load = col("load_grev"); val inj = col("inj_pw_ms"); val duty = col("inj_duty_pct")
        val corr = col("af_corr_pct"); val learn = col("af_learn_pct")
        val iam = col("iam"); val fbkc = col("fbkc_deg"); val flkc = col("flkc_deg")
        val volts = col("battery_v"); val atf = col("atf_c"); val lh = col("fuel_lh")
        val mis = (1..LogColumns.MISFIRE_MAX).mapNotNull { col("misfire_c$it") }
        /** For each row: the engine warm and past its first minutes, how long it has been running, s, the foot lifted. */
        val warm = BooleanArray(n)
        val ran = DoubleArray(n)
        val lifted = BooleanArray(n)
        val lines = ArrayList<Line>()
        val missing = ArrayList<Topic>()

        fun at(c: FloatArray?, i: Int): Float? = c?.get(i)?.takeIf { !it.isNaN() }
        fun dt(i: Int): Double = if (i + 1 < n) (t[i + 1] - t[i]).let { if (it > gap) 0.0 else it } else 0.0
        fun say(topic: Topic, level: Level, text: String, atS: Double? = null) { lines.add(Line(topic, level, text, atS?.takeIf { level != Level.GOOD })) }

        init {
            var running = 0.0; var startedWarm = false; var c = Float.NaN; var closing = -1.0; var lastThr = Float.NaN; var lastThrT = 0.0
            for (i in 0 until n) {
                at(coolant, i)?.let { c = it }
                val on = (at(rpm, i) ?: if (running > 0) RUNNING else 0f) >= RUNNING
                if (!on) running = 0.0 else { if (running == 0.0) startedWarm = c >= car.warmC; running += dt(i) }
                ran[i] = running
                warm[i] = on && c >= car.warmC && (startedWarm || running >= 300)
                at(thr, i)?.let { v ->
                    val s = t[i] - lastThrT
                    if (!lastThr.isNaN() && s in 0.05..2.0 && (lastThr - v) / s > 30) closing = t[i] + 1.5
                    lastThr = v; lastThrT = t[i]
                }
                lifted[i] = t[i] < closing
            }
        }

        fun review(): Review {
            mixture(); boost(); knock(); misfires(); injectors(); heat(); gearbox(); charge()
            return Review(trip(), lines.sortedByDescending { it.level.ordinal }, missing)
        }

        fun trip(): Trip? {
            var km = 0.0; var l = 0.0
            for (i in 0 until n) { km += (at(speed, i) ?: 0f) * dt(i) / 3600; l += (at(lh, i) ?: 0f) * dt(i) / 3600 }
            return Trip(km, t.last() - t.first(), l.takeIf { lh != null && it > 0 })
        }

        fun mixture() {
            val move = Mean(); val idle = Mean(); val small = Mean(); val large = Mean()
            val minutes = HashMap<Int, Mean>()
            var corrAt = Double.NEGATIVE_INFINITY; var trim = Float.NaN
            if (corr != null && learn != null) for (i in 0 until n) {
                val a = at(corr, i); val b = at(learn, i)
                if (a != null && a != 0f) corrAt = t[i]
                if (a == null || b == null || !warm[i] || t[i] - corrAt > 5) continue
                val gas = at(thr, i) ?: 0f; val air = at(maf, i); val v = at(speed, i) ?: 0f; val r = at(rpm, i) ?: continue
                // as the live rules have it: closed loop, the injectors open, no overrun
                if (gas >= 60 || (air ?: 0f) >= 50 || (at(inj, i) ?: 1f) <= 0.5f || (gas < 1 && r > 1300 && v > 10)) continue
                trim = a + b
                val d = dt(i)
                if (v > 5) {
                    move.add(trim, d)
                    if (air != null && air < SMALL_GS) small.add(trim, d) else if (air != null && air >= LARGE_GS) large.add(trim, d)
                } else if (v == 0f && r < 1000) idle.add(trim, d)
                minutes.getOrPut((t[i] / 60).toInt()) { Mean() }.add(trim, d)
            }
            val m = move.of(TRIM_S); val id = idle.of(TRIM_S)
            val main = m ?: id
            if (main == null) { missing.add(Topic.MIXTURE); return }
            val nums = listOfNotNull(m?.let { "в движении ${pct(it)}" }, id?.let { "на холостых ${pct(it)}" }).joinToString(", ")
            val worst = minutes.filter { it.value.s >= 20 }.maxByOrNull { val x = it.value.sum / it.value.s; if (main > 0) x else -x }?.key?.let { it * 60.0 }
            when {
                main >= 15 -> say(Topic.MIXTURE, Level.WARN, "ЭБУ постоянно добавляет топливо: $nums. В мотор попадает лишний воздух или не хватает бензина. " +
                    "Проверьте гофру и шланги впуска, датчик расхода воздуха, давление топлива", worst)
                main >= 10 -> say(Topic.MIXTURE, Level.NOTE, "ЭБУ добавляет топлива больше обычного: $nums. Пока терпимо, но стоит проверить впуск на подсос, датчик расхода воздуха и давление топлива", worst)
                main <= -15 -> say(Topic.MIXTURE, Level.WARN, "ЭБУ постоянно убирает топливо: $nums. Частые причины: клапан продувки бензобака, подтекающая форсунка, высокое давление топлива", worst)
                main <= -10 -> say(Topic.MIXTURE, Level.NOTE, "ЭБУ убирает топлива больше обычного: $nums. Пока терпимо, но стоит проверить клапан продувки бензобака и форсунки", worst)
                else -> say(Topic.MIXTURE, Level.GOOD, "В норме: $nums. До 10 % в любую сторону это обычное дело")
            }
            val lo = small.of(FLOW_S); val hi = large.of(FLOW_S)
            if (lo != null && hi != null && lo >= 10 && lo - hi >= 4) say(Topic.SMALL_FLOW, Level.NOTE,
                "На малом газу коррекция ${pct(lo)}, под нагрузкой ${pct(hi)}. Так обычно проявляется лишний воздух: подсос во впуске после датчика расхода или неплотный выпуск перед первой лямбдой")
        }

        fun boost() {
            // lean under boost is how a diesel works
            if (car.diesel) return
            // three seconds: the sensor and the change to the full-throttle map are late by near two
            val p = pulls?.pulls.orEmpty().filter { (it.boostKpa ?: 0f) >= 50 && it.afr != null && it.seconds >= 3 }.maxByOrNull { it.afr!! } ?: return
            val afr = p.afr!!
            when (LeanBoost.judge(afr / 14.7f, null, car.other)) {
                LeanBoost.NONE -> say(Topic.BOOST_MIXTURE, Level.GOOD, "В конце разгона AFR не беднее ${one(afr)}, запас есть")
                LeanBoost.DANGER -> if (afr / 14.7f > LeanBoost.LEAN_LAMBDA) say(Topic.BOOST_MIXTURE, Level.WARN,
                    "В конце разгона под наддувом AFR ${one(afr)}, это бедно. Не давите в пол, пока не проверите давление топлива, фильтр, насос, форсунки и датчик расхода воздуха", p.startS)
                    else say(Topic.BOOST_MIXTURE, Level.NOTE, "В конце разгона под наддувом AFR ${one(afr)}. Обычно на турбо-Subaru 10,5–12: сверьте с тем, сколько просит прошивка", p.startS)
                else -> Unit
            }
        }

        fun knock() {
            if (listOf(iam, fbkc, flkc).all { c -> c == null || c.all { it.isNaN() } }) { missing.add(Topic.KNOCK); return }
            var times = 0; var lastHit = Double.NEGATIVE_INFINITY; var worst = 0f; var worstAt = 0; var learned = 0f; var learnedAt = 0
            var first = Float.NaN; var last = Float.NaN; var lowest = Float.NaN; var lowestAt = 0
            for (i in 0 until n) {
                at(iam, i)?.let { v ->
                    if (ran[i] >= 30) { if (first.isNaN()) first = v; last = v; if (lowest.isNaN() || v < lowest) { lowest = v; lowestAt = i } }
                }
                val r = at(rpm, i) ?: continue
                val l = at(load, i)
                val loaded = if (l != null) !KnockMap.noise(r.toInt(), l) else (at(thr, i) ?: 0f) >= 40 || r >= 3000
                if (!warm[i] || !loaded || lifted[i]) continue
                at(fbkc, i)?.let { v ->
                    if (v < KNOCK_WARN_DEG) { if (t[i] - lastHit > 1) times++; lastHit = t[i]; if (v < worst) { worst = v; worstAt = i } }
                }
                at(flkc, i)?.let { v -> if (v < learned) { learned = v; learnedAt = i } }
            }
            val said = ArrayList<String>(); var level = Level.GOOD; var where: Double? = null
            fun add(l: Level, text: String, i: Int?) { said.add(text); if (l > level) { level = l; where = i?.let { t[it] } } }
            if (!last.isNaN() && last < 0.95f) {
                // a low IAM is knock where there is knock beside it or it fell on the way; else as often a battery that was off
                val fell = first - lowest >= 0.1f
                when {
                    last - first >= 0.05f -> add(Level.NOTE, "IAM растёт, в конце ${IamScale.text(last)}: так бывает после сброса ЭБУ", null)
                    last < 0.75f && (fell || times > 0 || learned <= -1.4f) ->
                        add(Level.WARN, "IAM ${IamScale.text(last)}: ЭБУ сильно убрал угол из-за детонации. Заправьтесь хорошим бензином и не нагружайте мотор", lowestAt.takeIf { fell })
                    else -> add(Level.NOTE, "IAM ${IamScale.text(last)}, ниже полного. После сброса ЭБУ это нормально, он поднимет его сам. Если сброса не было, значит, раньше была детонация", lowestAt.takeIf { fell })
                }
            }
            if (times > 0) add(if (worst <= -4) Level.WARN else Level.NOTE, "Откатов под нагрузкой: $times, самый глубокий ${one(worst)}° на ${at(rpm, worstAt)?.roundToInt()} об/мин", worstAt)
            if (learned <= -1.4f) add(if (learned <= -2.8f) Level.WARN else Level.NOTE, "Выученная поправка до ${one(learned)}°: ЭБУ уже снимал угол на этом режиме, присмотритесь к бензину", learnedAt)
            if (level == Level.GOOD) say(Topic.KNOCK, Level.GOOD, if (last.isNaN()) "Откатов под нагрузкой нет" else "Откатов под нагрузкой нет, IAM ${IamScale.text(last)}")
            else say(Topic.KNOCK, level, said.joinToString(". "), where)
        }

        fun misfires() {
            if (mis.size < 2 || mis.all { c -> c.all { it.isNaN() } }) { missing.add(Topic.MISFIRE); return }
            val watch = MisfireWatch()
            var worst: MisfireWatch.Result? = null; var worstAt = 0
            var fed = Double.NEGATIVE_INFINITY; val had = FloatArray(mis.size) { Float.NaN }
            for (i in 0 until n) {
                // the counters are read once a second and stand in the rows between: those say nothing new, and an hour has 40 000
                var news = t[i] - fed >= 1
                for (k in mis.indices) { val v = mis[k][i]; if (!v.isNaN() && v != had[k]) { had[k] = v; news = true } }
                if (!news) continue
                fed = t[i]
                if ((at(coolant, i) ?: 90f) < 40 || ran[i] < 30) { watch.reset(); continue }
                val r = watch.feed(mis.map { c -> at(c, i)?.toInt() }, (t[i] * 1000).toLong(), at(rpm, i)?.toInt())
                if (r.verdict == MisfireWatch.Verdict.NONE) continue
                val w = worst
                if (w == null || (r.heavy && !w.heavy) || (r.heavy == w.heavy && r.counts.sum() > w.counts.sum())) { if (w == null || r.heavy != w.heavy) worstAt = i; worst = r }
            }
            val w = worst
            if (w == null) { say(Topic.MISFIRE, Level.GOOD, "По счётчикам ЭБУ их нет"); return }
            val level = if (w.heavy) Level.WARN else Level.NOTE
            if (w.verdict == MisfireWatch.Verdict.ONE) say(Topic.MISFIRE, level, "Цилиндр ${w.cylinder}: до ${w.counts[w.cylinder - 1]} за минуту, в остальных почти нет. Проверьте свечу и катушку этого цилиндра, затем форсунку", t[worstAt])
            else say(Topic.MISFIRE, level, "Сразу в нескольких цилиндрах, до ${w.counts.sum()} за минуту. Причина общая: бедная смесь, плохой бензин или старые свечи", t[worstAt])
        }

        /** The highest that [need] readings in a row held: one wild reading is no temperature. */
        fun held(c: FloatArray?, need: Int = 3): Pair<Float, Int>? {
            if (c == null) return null
            val w = FloatArray(need); var k = 0; var best = Float.NaN; var where = 0
            for (i in 0 until n) {
                val v = at(c, i) ?: continue
                w[k++ % need] = v
                if (k >= need) { val m = w.min(); if (best.isNaN() || m > best) { best = m; where = i } }
            }
            return if (best.isNaN()) null else best to where
        }

        fun injectors() {
            val (v, i) = held(duty, 5) ?: return
            if (v >= 85) say(Topic.INJECTORS, Level.WARN, "Загрузка до ${v.roundToInt()} %: запаса по топливу почти нет, на полном газу это опасно", t[i])
        }

        fun heat() {
            val (v, i) = held(coolant) ?: run { missing.add(Topic.HEAT); return }
            // twenty minutes on the move from a cold start and still not warm
            var moving = 0.0; var cold = false; var stuck = -1
            for (k in 0 until n) {
                val c = at(coolant, k) ?: continue
                if (ran[k] == 0.0 || (ran[k] < 120 && c < 45)) { cold = c < 45; moving = 0.0 }
                if (c >= car.stuckOpenC) cold = false
                if (cold && (at(speed, k) ?: 0f) > 30) moving += dt(k)
                if (cold && moving > 1200) { stuck = k; break }
            }
            when {
                v >= car.cool.red -> say(Topic.HEAT, Level.WARN, "Перегрев: ОЖ до ${v.roundToInt()}°. Проверьте уровень антифриза на остывшем моторе, вентиляторы и радиатор", t[i])
                v >= car.cool.warm -> say(Topic.HEAT, Level.NOTE, "ОЖ до ${v.roundToInt()}°, это больше обычного. Проверьте уровень антифриза на остывшем моторе и вентиляторы", t[i])
                stuck >= 0 -> say(Topic.HEAT, Level.WARN, "Мотор не прогревается: 20 минут в движении, а ОЖ всего ${at(coolant, stuck)?.roundToInt()}°. Похоже, термостат открыт", t[stuck])
                else -> say(Topic.HEAT, Level.GOOD, "ОЖ не выше ${v.roundToInt()}°")
            }
        }

        fun gearbox() {
            val (v, i) = held(atf) ?: return
            when {
                v >= 110 -> say(Topic.ATF, Level.WARN, "ATF до ${v.roundToInt()}°, коробка перегревалась. Проверьте уровень и состояние масла в ней", t[i])
                v >= 100 -> say(Topic.ATF, Level.NOTE, "ATF до ${v.roundToInt()}°, это многовато для долгой езды", t[i])
                else -> say(Topic.ATF, Level.GOOD, "ATF не выше ${v.roundToInt()}°")
            }
        }

        fun charge() {
            val s = Mean(); var top = 0f; var topAt = 0; var low = Float.MAX_VALUE; var lowAt = 0
            var seen = 0f
            for (i in 0 until n) {
                val v = at(volts, i) ?: continue
                if (ran[i] < 60 || v < 6 || v > 20) continue
                seen = maxOf(seen, v)
                if ((at(rpm, i) ?: 0f) < 1500) continue
                s.add(v, dt(i)); if (v > top) { top = v; topAt = i }; if (v < low) { low = v; lowAt = i }
            }
            val mean = s.of(FLOW_S) ?: run { missing.add(Topic.CHARGE); return }
            when {
                mean > 15 -> say(Topic.CHARGE, Level.WARN, "В среднем ${two(mean)} В, это много. Проверьте регулятор генератора", t[topAt])
                // these cars cut the charge out at a light load, 12.5–13 V then: a fault only where it was never seen charging
                seen < 13.6f && mean < 13 -> say(Topic.CHARGE, Level.WARN, "На ходу в среднем ${two(mean)} В, заряда не видно. Проверьте генератор и его ремень", t[lowAt])
                else -> say(Topic.CHARGE, Level.GOOD, "На ходу в среднем ${two(mean)} В")
            }
        }
    }

    private const val RUNNING = 400f
    private val RU = java.util.Locale("ru")
    private fun pct(v: Double) = v.roundToInt().let { if (it > 0) "+$it %" else if (it < 0) "−${abs(it)} %" else "0 %" }
    private fun one(v: Float) = "%.1f".format(RU, v).replace('-', '−')
    private fun two(v: Double) = "%.1f".format(RU, v)
}

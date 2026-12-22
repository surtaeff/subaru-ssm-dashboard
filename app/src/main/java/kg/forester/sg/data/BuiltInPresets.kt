package kg.forester.sg.data

/*
 * The ready-made layouts of every board. The rules they keep (see the presets design notes):
 * - the values that guard the engine (coolant, oil, boost on a turbo, ATF on an automatic) sit in the first row, on the
 *   driver's side, and in the same places across the presets of a board, so switching presets doesn't move them;
 * - a driving layout has one to three big items read in one glance and at most a row of four numbers under them; on a
 *   7–8" screen cards are dropped, never made smaller (CarTokens keeps the text at 20′ of arc);
 * - the dense ones are for a parked car and say so;
 * - grid rows add up to the board's width, so no row is left half empty by mistake.
 */

private fun t(id: String, span: Int = 1, style: String = "") = TileCfg(id, true, span, style)
private fun row(span: Int, vararg ids: String) = ids.map { t(it, span) }
private fun f(id: String, x: Float, y: Float, w: Float, h: Float, style: String = "") = TileCfg(id, true, 3, style, FreeRect(x, y, w, h))

const val G_DRIVE = "Езда"
const val G_ENGINE = "Мотор и турбо"
const val G_OFFROAD = "Бездорожье и АКПП"
const val G_NIGHT = "Ночь и минимум"
const val G_DIAG = "Диагностика"
const val G_PANELS = "Готовые панели"
const val G_LOOKS = "Оформление"

/** The order of the groups in the window. */
val PRESET_GROUPS = listOf(G_DRIVE, G_LOOKS, G_ENGINE, G_OFFROAD, G_NIGHT, G_DIAG, G_PANELS)

/**
 * A preset's whole look ([BoardLook]): the card style and one of the app's own backgrounds (or none). A preset with a
 * look sets all of it, a picture of the driver's own included; «Вернуть» brings that back.
 */
private fun look(t: TileStyle, bg: BuiltInBg?, dim: Int = BoardLook.DIM_DEFAULT) =
    mapOf(LOOK_EXTRA to BoardLook(t, bg?.let { BoardLook.BUILT_IN + it.id } ?: "", dim = dim).format())

/** Free cards round a big dial in the middle, three a side, for «Кокпит». */
private fun cockpit(dial: String, left: List<String>, right: List<String>): List<TileCfg> {
    val ys = listOf(0.02f to 0.31f, 0.35f to 0.31f, 0.68f to 0.30f)
    return left.mapIndexed { i, id -> f(id, 0.01f, ys[i].first, 0.30f, ys[i].second) } +
        f(dial, 0.32f, 0.02f, 0.36f, 0.96f, "cockpit") +
        right.mapIndexed { i, id -> f(id, 0.69f, ys[i].first, 0.30f, ys[i].second) }
}

/** Two rows of three dials in [style] and the table beside them over the whole height. */
private fun meters(style: String): List<TileCfg> =
    listOf("boost", "afr", "coolant", "wgdc", "avcs", "rpm").mapIndexed { i, id ->
        f(id, 0.005f + 0.215f * (i % 3), if (i < 3) 0.01f else 0.505f, 0.21f, 0.485f, style)
    } + f(TableCfg.CARD, 0.655f, 0.01f, 0.34f, 0.98f)

/** Without a turbine: the load and the throttle in place of the boost and the wastegate. */
private val METER_SWAPS = mapOf("boost" to listOf("load"), "wgdc" to listOf("throttle"))

private val ATF_FOR_INTAKE = listOf(Upgrade("intake", Need.TCU, "atf"))

private fun my(
    id: String, name: String, about: String, group: String, tiles: List<TileCfg>, free: Boolean = false, small: List<TileCfg>? = null,
    needs: Set<Need> = emptySet(), reserve: List<String> = emptyList(), swaps: Map<String, List<String>> = emptyMap(),
    upgrades: List<Upgrade> = emptyList(), extras: Map<String, String> = emptyMap(), short: String = "", parked: Boolean = false, since: Int = 0,
) = BoardPreset("myTiles", name, about, free, tiles, extras, small, reserve, needs, "myTiles/$id", group, swaps, upgrades,
    short = short, parkedOnly = parked, since = since)

private fun panel(id: String, name: String, about: String, needs: Set<Need> = emptySet()) =
    my(id, name, about, G_PANELS, listOf(t(id, 12)), needs = needs)

private val MY = listOf(
    my(
        "everyday", "Каждый день", "Скорость, температуры ОЖ и масла крупно, внизу напряжение, расход, запас хода и впуск", G_DRIVE,
        listOf(t("speed", 4, "neon"), t("coolant", 4, "neon|a"), t("oil", 4, "neon|a")) + row(3, "battery", "per100", "range", "intake"),
        upgrades = ATF_FOR_INTAKE,
    ),
    my(
        "trip", "Трасса", "Скорость, расход и запас хода крупно, внизу итоги поездки и топливо в баке", G_DRIVE,
        listOf(t("speed", 4, "minimal"), t("per100", 4, "minimal"), t("range", 4, "minimal")) + row(3, "tripAvg", "tripFuel", "fuelLeft", "coolant"),
    ),
    my(
        "cluster", "Приборка", "Тахометр и спидометр по краям, температуры и передача между ними, внизу расход и запас хода", G_DRIVE,
        free = true,
        tiles = listOf(
            f("rpm", 0.01f, 0.02f, 0.31f, 0.66f, "sti"),
            f("coolant", 0.335f, 0.03f, 0.16f, 0.32f, "sti"),
            f("oil", 0.505f, 0.03f, 0.16f, 0.32f, "sti"),
            f("gear", 0.335f, 0.37f, 0.33f, 0.29f),
            f("speed", 0.68f, 0.02f, 0.31f, 0.66f, "sti"),
            f("battery", 0.01f, 0.70f, 0.24f, 0.28f),
            f("per100", 0.255f, 0.70f, 0.24f, 0.28f),
            f("range", 0.50f, 0.70f, 0.24f, 0.28f),
            f("fuelLeft", 0.745f, 0.70f, 0.245f, 0.28f),
        ),
    ),
    my(
        "nav", "Навигация", "Приборка с картой и подсказками навигатора, под ней четыре главных числа", G_DRIVE,
        listOf(t("navcluster", 12)) + row(3, "coolant", "per100", "range", "battery"),
        small = listOf(t("navcluster", 12)),
    ),
    my(
        "warmup", "Прогрев и зима", "ОЖ и масло крупно, напряжение, впуск и подсказка, когда можно крутить мотор и глушить турбину", G_DRIVE,
        listOf(t("coolant", 6, "lcd_amber"), t("oil", 6, "lcd_amber")) + row(4, "battery", "intake", "turbo"),
        upgrades = ATF_FOR_INTAKE,
    ),
    my(
        "sport", "Спорт", "Спорт-дисплей и G-метр, под ними температуры, смесь и детонация", G_DRIVE,
        listOf(t("defi", 8), t("gmeter", 4)) + row(3, "coolant", "oil", "afr", "knock"),
        small = listOf(t("defi", 8), t("gmeter", 4)),
    ),
    my(
        "track", "Трек-день", "Масло и ОЖ с тревогой, наддув, перегрузки и пики, внизу смесь, детонация и напряжение", G_DRIVE,
        listOf(t("oil", 4, "sti|a"), t("coolant", 4, "sti|a"), t("boost", 4, "sti")) + row(6, "gmeter", "peaks") +
            row(3, "afr", "knock", "battery", "intake"),
        small = listOf(t("oil", 4, "sti|a"), t("coolant", 4, "sti|a"), t("boost", 4, "sti")) + row(6, "gmeter", "peaks"),
        swaps = mapOf("boost" to listOf("rpm")), upgrades = ATF_FOR_INTAKE,
    ),
    my(
        "cockpit", "Кокпит", "Большой круглый наддув в центре, по бокам скошенные плитки с градиентными шкалами, фон HUD-сетка", G_LOOKS,
        free = true,
        tiles = cockpit("boost", listOf("coolant", "oil", "afr"), listOf("speed", "battery", "intake")),
        swaps = mapOf("boost" to listOf("rpm")), extras = look(TileStyle.COCKPIT, BuiltInBg.HUD, 25),
    ),
    my(
        "neon", "Неон", "Розовые сегменты со шкалой, мин, среднее и макс за поездку, фон «Неоновая волна»", G_LOOKS,
        row(4, "boost", "afr", "coolant", "oil", "battery", "intake"),
        swaps = mapOf("boost" to listOf("rpm")), extras = look(TileStyle.NEON, BuiltInBg.WAVE, 40),
    ),
    my(
        "ice", "Лёд", "Голубые сегменты, двенадцать чисел: смесь, коррекции, зажигание, температуры; фон «Карбон»", G_LOOKS,
        row(3, "afr", "afcorr", "aflearn", "timing", "boost", "knock", "iamV", "battery", "coolant", "intake", "oil", "load"),
        small = row(3, "afr", "afcorr", "aflearn", "timing", "boost", "knock", "iamV", "battery"),
        swaps = mapOf("boost" to listOf("rpm")), extras = look(TileStyle.ICE, BuiltInBg.CARBON, 30),
    ),
    my(
        "redneon", "Красный неон", "Красные светящиеся рамки и крупные числа, фон «Красные линии»", G_LOOKS,
        row(4, "boost", "afr", "coolant", "oil", "fbkc", "battery"),
        swaps = mapOf("boost" to listOf("rpm")), extras = look(TileStyle.RED, BuiltInBg.RED_LINES, 35),
    ),
    my(
        "blueled", "Синий LED", "На стоянке: шестнадцать чисел в плотной сетке, у каждого полоска уровня и мин/макс", G_LOOKS,
        row(3, "afr", "afcorr", "aflearn", "battery", "fbkc", "flkc", "iamV", "timing", "boost", "intake", "coolant", "oil",
            "rpm", "load", "maf", "injDuty"),
        small = row(3, "afr", "afcorr", "aflearn", "battery", "fbkc", "flkc", "iamV", "timing", "boost", "intake", "coolant", "oil"),
        swaps = mapOf("boost" to listOf("map")), extras = look(TileStyle.LED, null),
    ),
    my(
        "turbo", "Турбо", "Наддув и обороты крупно, масло, смесь, откат и IAM, ниже ошибка наддува и форсунки", G_ENGINE,
        listOf(t("boost", 6, "pursuit"), t("rpm", 6, "pursuit")) + row(3, "oil", "afr", "fbkc", "iamV") +
            row(3, "coolant", "intake", "boostErr", "injDuty"),
        small = listOf(t("boost", 6, "pursuit"), t("rpm", 6, "pursuit")) + row(3, "oil", "afr", "fbkc", "iamV"),
        needs = setOf(Need.TURBO), reserve = listOf("timing", "knock", "load"),
    ),
    my(
        "sensorbox", "SensorBox", "Давление и температура масла, температура выхлопа и смесь с ваших датчиков", G_ENGINE,
        listOf(t("@oilP", 4, "sti|a"), t("@oil", 4, "sti|a"), t("@egt", 4, "sti")) + row(3, "boost", "@afr", "coolant", "battery"),
        needs = setOf(Need.BOX), reserve = listOf("oil", "intake", "afr"),
    ),
    my(
        "offroad", "Бездорожье и прицеп", "ATF, ОЖ и масло с тревогой, крен и уклон, муфта полного привода и блокировка", G_OFFROAD,
        listOf(t("atf", 4, "sti|a"), t("coolant", 4, "sti|a"), t("oil", 4, "sti")) + listOf(t("incline", 6), t("transfer", 3), t("lockupPct", 3)),
        needs = setOf(Need.TCU), swaps = mapOf("transfer" to listOf("battery"), "lockupPct" to listOf("per100")),
    ),
    my(
        "night", "Ночной LCD", "Три прибора с цифрами в стиле ЖК-табло, мягкие для глаз ночью", G_NIGHT,
        listOf(t("rpm", 4, "lcd_night"), t("speed", 4, "lcd_night"), t("coolant", 4, "lcd_night")) + row(3, "battery", "per100", "range", "oil"),
    ),
    my(
        "minimal", "Минимум", "Только скорость, температура и напряжение: три крупных прибора без лишнего", G_NIGHT,
        listOf(t("speed", 4, "minimal"), t("coolant", 4, "minimal"), t("battery", 4, "minimal")),
    ),
    my(
        "diag", "Диагностика", "На стоянке: шестнадцать чисел, температуры, смесь и коррекции, зажигание, нагрузка", G_DIAG,
        row(3, "coolant", "intake", "oil", "battery", "afr", "afcorr", "aflearn", "maf", "timing", "knock", "iamV", "load",
            "rpm", "throttle", "injDuty", "wgdc"),
        small = row(3, "coolant", "intake", "oil", "battery", "afr", "afcorr", "aflearn", "maf", "timing", "knock", "iamV", "load"),
        reserve = listOf("map", "pedal", "atm", "speed"),
    ),
    panel("p_tacho_blue", "Тахо-арка: синяя", "Арка оборотов с красным концом, скорость крупно, по краям ОЖ и топливо, внизу расход и пробег"),
    panel("p_tacho_orange", "Тахо-арка: оранжевая", "Та же раскладка, тёплая оранжевая арка"),
    panel("p_tacho_teal", "Тахо-арка: бирюзовая", "Та же раскладка, градиент и точка на конце арки"),
    panel("p_turbo", "Турбо-панель", "Наддув в барах и PSI с разрежением ниже нуля, сбоку расход, скорость, ОЖ, пробег (только с турбиной)", setOf(Need.TURBO)),
    panel("p_tilt", "Крен и тангаж", "Машина сбоку и сзади наклоняется по датчику, шкалы ±40° (нужен обнулённый акселерометр)", setOf(Need.MOTION)),
    panel("p_gradar", "G-радар", "Сектор по направлению перегрузки, в центре G и скорость (нужен обнулённый акселерометр)", setOf(Need.MOTION)),
    panel("gforce", "G-сила", "Точка по перегрузке и максимумы по четырём сторонам (нужен обнулённый акселерометр)", setOf(Need.MOTION)),
    panel("p_web", "Паутина", "Скорость в центре, вокруг шесть значений: что есть из ОЖ, напряжения, оборотов, наддува, времени, высоты"),
    panel("p_accel", "Разгон: график", "Кривая последнего разгона 0–100: время и путь"),
    panel("p_brake", "Торможение: график", "Кривая последнего торможения 100–0: время и путь"),
    // 1.0-beta20
    my(
        "city", "Город", "Для пробок: расход в час и средний за поездку, ОЖ крупно, внизу впуск, напряжение, запас хода и скорость", G_DRIVE,
        listOf(t("fuel", 4), t("tripAvg", 4), t("coolant", 4)) + row(3, "intake", "battery", "range", "speed"),
        upgrades = ATF_FOR_INTAKE, short = "Пробки: расход и температуры", since = 20,
    ),
    my(
        "na", "Атмо", "Мотор без турбины: обороты и нагрузка крупно, зажигание, смесь и дроссель, ниже MAF, наполнение и температуры", G_ENGINE,
        listOf(t("rpm", 6), t("load", 6)) + row(3, "timing", "afr", "throttle", "coolant") + row(3, "maf", "ve", "intake", "oil"),
        small = listOf(t("rpm", 6), t("load", 6)) + row(3, "timing", "afr", "throttle", "coolant"),
        needs = setOf(Need.NA), short = "Без турбины: нагрузка и УОЗ", since = 20,
    ),
    my(
        "diesel", "Дизель EE20", "Наддув, давление в рампе и сажа в фильтре крупно, ниже выхлоп перед фильтром, ОЖ, масло и пробег после регенерации. Параметры ЭБУ включаются в опрос сами",
        G_ENGINE,
        listOf(t("gaugeKpa", 4), t("s1", 4), t("s2", 4)) + row(3, "s3", "coolant", "oil", "s4"),
        needs = setOf(Need.DIESEL, Need.SSM), short = "Сажевый фильтр и рампа", since = 20,
        extras = mapOf("slot1" to "rr:P165", "slot2" to "rr:P192", "slot3" to "rr:P189", "slot4" to "rr:P206"),
    ),
    my(
        "lpg", "ГБО", "Коррекции смеси крупно: на газу они уходят первыми. Смесь, ОЖ, впуск, расход и температура редуктора с SensorBox", G_ENGINE,
        listOf(t("afcorr", 4), t("aflearn", 4), t("afr", 4)) + row(3, "coolant", "intake", "per100", "@lpgT"),
        reserve = listOf("maf"), extras = look(TileStyle.ICE, null), short = "Коррекции на газу", since = 20,
    ),
    my(
        "knock", "Детонация", "Откат, обучение и IAM крупно, ниже зажигание, детонация, наддув и смесь, внизу обороты, нагрузка, форсунки и впуск", G_ENGINE,
        listOf(t("fbkc", 4), t("flkc", 4), t("iamV", 4)) + row(3, "timing", "knock", "boost", "wideband_afr") + row(3, "rpm", "load", "injDuty", "intake"),
        small = listOf(t("fbkc", 4), t("flkc", 4), t("iamV", 4)) + row(3, "timing", "knock", "boost", "wideband_afr"),
        needs = setOf(Need.SSM), swaps = mapOf("boost" to listOf("load", "maf"), "wideband_afr" to listOf("afr")),
        extras = look(TileStyle.RED, null), short = "Откат, IAM и зажигание", since = 20,
    ),
    my(
        "tow", "Буксир", "С прицепом: ATF и ОЖ крупно со стрелкой и тревогой, ниже блокировка, передача, нагрузка и скорость", G_OFFROAD,
        listOf(t("atf", 6, "sti|a"), t("coolant", 6, "sti|a")) + row(3, "lockupPct", "gear", "load", "speed"),
        needs = setOf(Need.TCU), extras = look(TileStyle.COCKPIT, null), short = "Прицеп: ATF и ОЖ крупно", since = 20,
    ),
    my(
        "sakura", "Сакура", "Шесть чисел в розовых сегментах со шкалой и мин/макс, фон «Лепестки»", G_LOOKS,
        row(4, "boost", "afr", "coolant", "oil", "battery", "intake"),
        swaps = mapOf("boost" to listOf("rpm")), extras = look(TileStyle.NEON, BuiltInBg.PETALS, 45),
        short = "Розовые сегменты, лепестки", since = 20,
    ),
    my(
        "carbon", "Карбон", "На стоянке: двенадцать чисел в плотной сетке с полоской уровня, фон «Карбон»", G_LOOKS,
        row(3, "afr", "afcorr", "aflearn", "timing", "boost", "knock", "iamV", "battery", "coolant", "intake", "oil", "load"),
        small = row(3, "afr", "afcorr", "aflearn", "timing", "boost", "knock", "iamV", "battery"),
        swaps = mapOf("boost" to listOf("map")), extras = look(TileStyle.LED, BuiltInBg.CARBON, 30),
        short = "Плотная сетка на карбоне", parked = true, since = 20,
    ),
    my(
        "graphite", "Графит", "Обычные карточки темы без фона: скорость и температуры крупно, внизу напряжение, расход, запас хода и наддув", G_LOOKS,
        listOf(t("speed", 4), t("coolant", 4), t("oil", 4)) + row(3, "battery", "per100", "range", "boost"),
        swaps = mapOf("boost" to listOf("intake")), extras = look(TileStyle.CLASSIC, null), short = "Спокойно, без фона", since = 20,
    ),
    // 1.0-beta23
    my(
        "meters", "Приборы и таблица", "Шесть стрелочных приборов с мин и макс за поездку, справа таблица: коррекции, FLKC, IAM, MAF и пропуски по цилиндрам", G_ENGINE,
        free = true, tiles = meters("meter_needle_dark"), swaps = METER_SWAPS, extras = look(TileStyle.CLASSIC, null),
        short = "Стрелки с мин/макс и таблица", since = 23,
    ),
    my(
        "ledmeters", "LED-кольца и таблица", "Шесть приборов с кольцом сегментов, мин и макс за поездку, справа таблица: коррекции, FLKC, IAM, MAF и пропуски по цилиндрам", G_LOOKS,
        free = true, tiles = meters("meter_led_blue"), swaps = METER_SWAPS, extras = look(TileStyle.CLASSIC, null),
        short = "Кольца с мин/макс и таблица", since = 23,
    ),
    my(
        "nightroad", "Ночная трасса", "Светящиеся обороты и скорость, между ними наддув над горами, внизу восемь карточек с графиками, фон ночной дороги", G_LOOKS,
        free = true,
        tiles = listOf(
            f("rpm", 0.005f, 0.01f, 0.29f, 0.53f, "lumen_silver"), f("boost", 0.30f, 0.01f, 0.40f, 0.44f, "lumen_horizon"),
            f("speed", 0.705f, 0.01f, 0.29f, 0.53f, "lumen_arc"),
        ) + listOf("coolant", "oil", "intake", "battery", "afr", "afcorr", "timing", "knock").mapIndexed { i, id ->
            f(id, listOf(0.005f, 0.2535f, 0.502f, 0.7505f)[i % 4], if (i < 4) 0.555f else 0.78f, 0.2445f, 0.215f)
        },
        swaps = mapOf("boost" to listOf("load")), extras = look(TileStyle.NIGHT, BuiltInBg.NIGHT_ROAD, 15),
        short = "Свет, графики и ночная дорога", since = 23,
    ),
)

private fun home(
    id: String, name: String, about: String, group: String, cluster: Int?, tiles: List<TileCfg>, free: Boolean = false,
    small: List<TileCfg>? = null, needs: Set<Need> = emptySet(), swaps: Map<String, List<String>> = emptyMap(),
    upgrades: List<Upgrade> = emptyList(), extras: Map<String, String> = emptyMap(), short: String = "", parked: Boolean = false, since: Int = 0,
) = BoardPreset(
    "homeTiles", name, about, free, tiles, (if (cluster != null) mapOf("clusterSize" to "$cluster") else emptyMap()) + extras,
    small, emptyList(), needs, "homeTiles/$id", group, swaps, upgrades, short = short, parkedOnly = parked, since = since,
)

private val HOME = listOf(
    home(
        "simple", "Просто", "Большой блок с машиной и приборами, пять главных чисел", G_DRIVE, 2,
        row(1, "coolant", "battery", "per100", "range", "boost"),
        // as the «Просто» chip always did: without a turbine the ATF on an automatic, else the intake air
        swaps = mapOf("boost" to listOf("atf", "intake")),
    ),
    home(
        "everyday", "Каждый день", "Машина и приборы, температуры, напряжение, расход, запас хода и смесь", G_DRIVE, 1,
        row(1, "coolant", "oil", "battery", "per100", "range", "intake", "afr", "timing", "fuel", "gps"),
        small = row(1, "coolant", "oil", "battery", "per100", "range", "intake", "afr", "timing"),
        upgrades = ATF_FOR_INTAKE,
    ),
    home(
        "trip", "Трасса", "Большие приборы, расход, средний, запас хода и топливо в баке", G_DRIVE, 2,
        row(1, "per100", "tripAvg", "range", "fuelLeft", "coolant"),
    ),
    home(
        "warmup", "Прогрев", "ОЖ, масло, напряжение, впуск и подсказка про прогрев и охлаждение турбины", G_DRIVE, 1,
        row(1, "coolant", "oil", "battery", "intake", "turbo"),
        upgrades = ATF_FOR_INTAKE,
    ),
    home(
        "nav", "Навигация", "Карта с маршрутом на две трети, спидометр и четыре числа", G_DRIVE, null,
        free = true,
        tiles = listOf(
            f("navmap", 0f, 0f, 0.655f, 1f),
            f("speedo", 0.67f, 0f, 0.33f, 0.48f),
            f("coolant", 0.67f, 0.50f, 0.16f, 0.24f),
            f("per100", 0.835f, 0.50f, 0.165f, 0.24f),
            f("range", 0.67f, 0.76f, 0.16f, 0.24f),
            f("battery", 0.835f, 0.76f, 0.165f, 0.24f),
        ),
    ),
    home(
        "cockpit", "Кокпит", "Большой круглый наддув в центре, по бокам скошенные плитки с градиентными шкалами, фон HUD-сетка", G_LOOKS, null,
        free = true,
        tiles = cockpit("boost", listOf("coolant", "oil", "afr"), listOf("battery", "intake", "per100")),
        swaps = mapOf("boost" to listOf("tach")), extras = look(TileStyle.COCKPIT, BuiltInBg.HUD, 25),
    ),
    home(
        "neon", "Неон", "Машина и приборы, под ними пять чисел в розовых сегментах, фон «Неоновая волна»", G_LOOKS, 1,
        row(1, "coolant", "oil", "battery", "afr", "boost"),
        swaps = mapOf("boost" to listOf("intake")), extras = look(TileStyle.NEON, BuiltInBg.WAVE, 40),
    ),
    home(
        "nightroad", "Ночная трасса", "Машина на ночной трассе между светящимися приборами, под ними десять карточек с графиками и отметкой «Норма»", G_LOOKS, 1,
        row(1, "coolant", "intake", "battery", "throttle", "maf", "afr", "afcorr", "aflearn", "timing", "knock"),
        small = row(1, "coolant", "intake", "battery", "afr", "afcorr", "aflearn", "timing", "knock"),
        extras = look(TileStyle.NIGHT, null) + mapOf("tachStyle" to "lumen_silver", "speedoStyle" to "lumen_arc", "car3dScene" to "road"),
        short = "Свет, графики и ночная дорога", since = 23,
    ),
    home(
        "redneon", "Красный неон", "Машина и приборы, пять чисел в красных светящихся рамках, фон «Красные линии»", G_LOOKS, 1,
        row(1, "boost", "afr", "coolant", "oil", "knock"),
        swaps = mapOf("boost" to listOf("intake")), extras = look(TileStyle.RED, BuiltInBg.RED_LINES, 35),
    ),
    home(
        "turbo", "Турбо-контроль", "Наддув, смесь, детонация, IAM и масло, ниже цель наддува и форсунки", G_ENGINE, 1,
        row(1, "boost", "afr", "knock", "iamV", "oil", "coolant", "intake", "targetBoost", "injDuty", "battery"),
        small = row(1, "boost", "afr", "knock", "iamV", "oil", "coolant", "intake", "battery"),
        needs = setOf(Need.TURBO),
    ),
    home(
        "offroad", "Бездорожье", "ATF, ОЖ, масло, крен и уклон, муфта полного привода и блокировка", G_OFFROAD, 1,
        listOf(t("atf"), t("coolant"), t("oil"), t("incline", 2)) + row(1, "transfer", "lockupPct", "slip", "battery", "gps"),
        small = row(1, "atf", "coolant", "oil", "battery") + listOf(t("incline", 2), t("transfer"), t("lockupPct")),
        needs = setOf(Need.TCU),
        swaps = mapOf("transfer" to listOf("per100"), "lockupPct" to listOf("range"), "slip" to listOf("fuel")),
    ),
    home(
        "night", "Ночь", "Мягкие ЖК-приборы и три числа", G_NIGHT, 2,
        row(1, "coolant", "battery", "range"),
        extras = mapOf("tachStyle" to "lcd_night", "speedoStyle" to "lcd_night"),
    ),
    home(
        "diag", "Диагностика", "На стоянке: пятнадцать чисел без машины, температуры, смесь, коррекции, зажигание, давление", G_DIAG, 0,
        row(1, "coolant", "intake", "battery", "alt", "throttle", "maf", "afr", "afcorr", "aflearn", "inj", "timing", "knock", "avcs", "map", "atm"),
    ),
    // 1.0-beta20
    home(
        "city", "Город", "Машина и приборы, под ними расход на 100 км и в час, ОЖ, запас хода и напряжение", G_DRIVE, 1,
        row(1, "per100", "fuel", "coolant", "range", "battery"),
        upgrades = listOf(Upgrade("range", Need.TCU, "atf")), short = "Сцена и расход в пробке", since = 20,
    ),
    home(
        "eco", "Экономия", "Без машины: расход крупно, средний за поездку, запас хода, расход в час, дроссель и скорость", G_DRIVE, 0,
        listOf(t("per100", 2)) + row(1, "tripAvg", "range", "fuel", "throttle", "speed"),
        short = "Мгновенный и средний расход", since = 20,
    ),
    home(
        "pass", "Перевал", "Машина и приборы, высота и атмосферное давление, наддув, ОЖ, ATF и крен", G_DRIVE, 1,
        row(1, "altitude", "atm", "boost", "coolant", "atf", "incline"),
        swaps = mapOf("boost" to listOf("load"), "atf" to listOf("oil"), "incline" to listOf("gear", "intake")),
        short = "Высота, наддув, температуры", since = 20,
    ),
    home(
        "nightscene", "Ночная сцена", "Машина на две трети экрана, справа три числа: ОЖ, запас хода и напряжение", G_LOOKS, null,
        free = true,
        tiles = listOf(
            f("car3d", 0f, 0f, 0.66f, 1f),
            f("coolant", 0.67f, 0f, 0.33f, 0.32f),
            f("range", 0.67f, 0.34f, 0.33f, 0.32f),
            f("battery", 0.67f, 0.68f, 0.33f, 0.32f),
        ),
        extras = look(TileStyle.CLASSIC, null), short = "Сцена на 2/3, три числа", since = 20,
    ),
    home(
        "na", "Атмо", "Большие приборы, под ними нагрузка, зажигание, смесь, ОЖ и масло: для мотора без турбины", G_ENGINE, 2,
        row(1, "load", "timing", "afr", "coolant", "oil"),
        needs = setOf(Need.NA), short = "Тахометр, нагрузка, УОЗ", since = 20,
    ),
)

private fun drive(
    id: String, name: String, about: String, group: String, tiles: List<TileCfg>, small: List<TileCfg>? = null,
    needs: Set<Need> = emptySet(), swaps: Map<String, List<String>> = emptyMap(), reserve: List<String> = emptyList(),
    short: String = "", parked: Boolean = false, since: Int = 0,
) = BoardPreset("driveTiles", name, about, false, tiles, emptyMap(), small, reserve, needs, "driveTiles/$id", group, swaps,
    short = short, parkedOnly = parked, since = since)

private val DRIVE = listOf(
    drive(
        "response", "Отклик", "Педаль и дроссель, нагрузка и детонация, графики педали и зажигания, внизу AVCS, MAF и форсунки", G_DRIVE,
        row(3, "pedal", "throttle", "load", "knock") + row(6, "chartPedal", "chartTiming") + row(4, "avcs", "maf", "injDuty"),
    ),
    drive(
        "track", "Трек", "Спорт-дисплей и G-метр, графики оборотов и зажигания", G_DRIVE,
        listOf(t("defi", 8), t("gmeter", 4)) + row(6, "chartRpm", "chartTiming"),
    ),
    drive(
        "runs", "Замеры", "Разгон, пики поездки и перегрузки, графики последнего разгона и торможения", G_DRIVE,
        row(4, "run", "peaks", "gmeter") + row(6, "p_accel", "p_brake"),
    ),
    drive(
        "accel", "Разгон (турбо)", "Наддув, дроссель и детонация, графики наддува и смеси, форсунки и wastegate", G_ENGINE,
        row(4, "boost", "throttle", "knock") + row(6, "chartBoost", "chartAfr") + row(3, "injDuty", "wgdc", "maf", "pressure"),
        small = row(3, "throttle", "boost", "load", "knock") + row(6, "chartBoost", "chartAfr") + row(4, "injDuty", "maf", "avcs"),
        needs = setOf(Need.TURBO),
    ),
    drive(
        "target", "Наддув: цель", "Цель и факт наддува, IAM, график наддува, wastegate и форсунки", G_ENGINE,
        row(6, "btarget", "iam") + listOf(t("chartBoost", 12)) + row(3, "wgdc", "injDuty", "maf", "pressure"),
        needs = setOf(Need.TURBO, Need.SSM),
    ),
    drive(
        "knock", "Детонация", "Откат и IAM крупно, график зажигания во всю ширину, внизу нагрузка, наддув и дроссель", G_ENGINE,
        row(4, "knock", "iam", "rpm") + listOf(t("chartTiming", 12)) + row(4, "load", "boost", "throttle"),
        needs = setOf(Need.SSM), swaps = mapOf("boost" to listOf("pedal", "maf")),
    ),
    drive(
        "minimal", "Минимум", "Две большие стрелки и график смеси", G_NIGHT,
        listOf(t("boost", 6, "minimal"), t("rpm", 6, "minimal"), t("chartAfr", 12)),
        swaps = mapOf("boost" to listOf("load", "throttle")),
    ),
    drive(
        "mixture", "Смесь и коррекции", "AFR и коррекции, MAF и зажигание на графиках, внизу MAF, нагрузка и форсунки", G_DIAG,
        row(6, "chartAfr", "chartTrims", "chartMaf", "chartTiming") + row(4, "maf", "load", "injDuty"),
        small = row(6, "chartAfr", "chartTrims") + row(4, "maf", "load", "injDuty"),
    ),
    // 1.0-beta20
    drive(
        "na", "Атмо: отклик", "Мотор без турбины: дроссель, педаль и нагрузка, графики зажигания и MAF, внизу обороты, MAF и AVCS", G_ENGINE,
        row(4, "throttle", "pedal", "load") + row(6, "chartTiming", "chartMaf") + row(4, "rpm", "maf", "avcs"),
        small = row(4, "throttle", "pedal", "load") + row(6, "chartTiming", "chartMaf"),
        needs = setOf(Need.NA), short = "Дроссель, MAF и зажигание", since = 20,
    ),
    drive(
        "lpg", "ГБО: коррекции", "График коррекций смеси во всю ширину, под ним смесь и MAF, внизу MAF, нагрузка и форсунки", G_DIAG,
        listOf(t("chartTrims", 12)) + row(6, "chartAfr", "chartMaf") + row(4, "maf", "load", "injDuty"),
        small = listOf(t("chartTrims", 12)) + row(6, "chartAfr", "chartMaf"),
        short = "Графики коррекций смеси", since = 20,
    ),
    drive(
        "lap", "Круг", "Время текущего круга, последний и лучший, пики поездки, ниже перегрузки, обороты и детонация, график оборотов", G_DRIVE,
        row(6, "lap", "peaks") + row(4, "gmeter", "rpm", "knock") + listOf(t("chartRpm", 12)),
        small = row(6, "lap", "peaks") + row(4, "gmeter", "rpm", "knock"),
        swaps = mapOf("gmeter" to listOf("load", "throttle")), short = "Время круга и пики", since = 20,
    ),
)

private fun tcu(
    id: String, name: String, about: String, group: String, tiles: List<TileCfg>, small: List<TileCfg>? = null, factory: Boolean = false,
    short: String = "", parked: Boolean = false, since: Int = 0,
) = BoardPreset("tcuTiles", name, about, false, tiles, small = small, id = "tcuTiles/$id", group = group, factory = factory,
    short = short, parkedOnly = parked, since = since)

private val TCU = listOf(
    tcu("factory", "Как было", "Селектор, ATF и гидротрансформатор, блокировка, давление, муфта, колёса и два графика", G_DRIVE,
        TcuBoard.defaults.filter { it.on }, factory = true),
    tcu("atf", "Температура ATF", "ATF крупно со стрелкой и тревогой, селектор, график температуры: для прицепа и пробок", G_OFFROAD,
        listOf(t("atf", 6, "sti|a"), t("range", 6), t("chartAtf", 12)) + row(4, "lockup", "line", "awd")),
    tcu("awd", "Полный привод", "Муфта, скорость колёс и ATF, графики колёс и блокировки: проверка пробуксовки", G_OFFROAD,
        row(4, "awd", "wheels", "atf") + row(6, "chartWheels", "chartLock")),
    tcu("minimal", "Минимум", "Селектор, ATF и гидротрансформатор, под ними график температуры", G_NIGHT,
        row(4, "range", "atf", "converter") + listOf(t("chartAtf", 12))),
    tcu("lockup", "Блокировка ГДТ", "Гидротрансформатор и блокировка, графики блокировки и оборотов турбины", G_DIAG,
        listOf(t("converter", 6), t("lockup", 6, "minimal")) + row(6, "chartLock", "chartTurbine") + row(4, "range", "atf", "line")),
    tcu("diag", "Диагностика АКПП", "На стоянке: селектор, ATF, гидротрансформатор, давление, муфта, колёса и графики турбины и колёс", G_DIAG,
        listOf(t("range", 3), t("atf", 3), t("converter", 6)) + row(3, "lockup", "line", "awd", "wheels") + row(6, "chartTurbine", "chartWheels"),
        small = listOf(t("range", 3), t("atf", 3), t("converter", 6)) + row(3, "lockup", "line", "awd", "wheels")),
    // 1.0-beta20
    tcu("tow", "Буксир", "С прицепом: ATF крупно со стрелкой и тревогой, рядом её график, ниже блокировка, гидротрансформатор и селектор", G_OFFROAD,
        listOf(t("atf", 6, "sti|a"), t("chartAtf", 6)) + row(4, "lockup", "converter", "range"),
        short = "ATF с тревогой и график", since = 20),
    tcu("fresh", "После замены ATF", "Прогрев и давление после замены жидкости: ATF, давление в магистрали, блокировка и их графики", G_DIAG,
        row(4, "atf", "line", "lockup") + row(6, "chartAtf", "chartLock"),
        short = "Прогрев и давление", since = 20),
)

private fun fuel(id: String, name: String, about: String, tiles: List<TileCfg>, factory: Boolean = false, group: String = "", short: String = "", since: Int = 0) =
    BoardPreset("fuelTiles", name, about, false, tiles, id = "fuelTiles/$id", group = group, factory = factory, short = short, since = since)

private val FUEL = listOf(
    fuel("factory", "Как было", "Текущий расход, бак, график, поездка, режимы и последние поездки", FuelBoard.defaults.filter { it.on }, factory = true),
    fuel("compact", "Компактный", "Текущий расход и бак крупно, под ними поездка во всю ширину", listOf(t("inst", 5), t("tank", 7), t("trip", 12))),
    fuel("trip", "Поездка", "Текущий расход и поездка, ниже график и расход по режимам", listOf(t("inst", 4), t("trip", 8)) + row(6, "chart", "modes")),
    fuel("eco", "Экономия", "Текущий расход и режимы крупно, ниже график и бак", row(6, "inst", "modes") + listOf(t("chart", 8), t("tank", 4))),
    fuel("history", "История", "Бак и последние поездки, график расхода во всю ширину", row(6, "tank", "recent") + listOf(t("chart", 12))),
    // 1.0-beta20
    fuel("refuel", "Перед заправкой", "Бак и последние поездки рядом, ниже текущая поездка во всю ширину", row(6, "tank", "recent") + listOf(t("trip", 12)),
        short = "Бак и последние поездки", since = 20),
)

/**
 * The cards' line of the presets that came before 1.0-beta20 (what they are for, at most [BoardPreset.SHORT_MAX]
 * characters), and the dense ones among them, read parked. Kept apart so the presets above stay as they were written.
 */
private val SHORTS = mapOf(
    "myTiles/everyday" to "Скорость и температуры крупно",
    "myTiles/trip" to "Расход и запас хода в дороге",
    "myTiles/cluster" to "Тахометр и спидометр по краям",
    "myTiles/nav" to "Карта с приборами и 4 числа",
    "myTiles/warmup" to "ОЖ и масло крупно в мороз",
    "myTiles/sport" to "Спорт-дисплей и G-метр",
    "myTiles/track" to "Масло, ОЖ, перегрузки, пики",
    "myTiles/cockpit" to "Круглый наддув, плитки по бокам",
    "myTiles/neon" to "Шесть чисел, шкалы и мин/макс",
    "myTiles/ice" to "12 чисел для стоянки",
    "myTiles/redneon" to "Светящиеся рамки, крупно",
    "myTiles/blueled" to "16 чисел в плотной сетке",
    "myTiles/turbo" to "Наддув и обороты крупно",
    "myTiles/sensorbox" to "Масло и выхлоп с ваших датчиков",
    "myTiles/offroad" to "ATF, крен и муфта привода",
    "myTiles/night" to "Мягкие ЖК-цифры для ночи",
    "myTiles/minimal" to "Скорость, ОЖ и напряжение",
    "myTiles/diag" to "16 чисел мотора для стоянки",
    "myTiles/p_tacho_blue" to "Арка оборотов, скорость крупно",
    "myTiles/p_tacho_orange" to "Та же арка, оранжевая",
    "myTiles/p_tacho_teal" to "Та же арка, бирюзовая",
    "myTiles/p_turbo" to "Наддув и разрежение, бар и PSI",
    "myTiles/p_tilt" to "Крен и тангаж машины",
    "myTiles/p_gradar" to "Перегрузка по секторам",
    "myTiles/gforce" to "Точка перегрузки и максимумы",
    "myTiles/p_web" to "Скорость и шесть значений",
    "myTiles/p_accel" to "Кривая разгона 0–100",
    "myTiles/p_brake" to "Кривая торможения 100–0",
    "homeTiles/simple" to "Машина, приборы и 5 чисел",
    "homeTiles/everyday" to "Машина, приборы и 10 чисел",
    "homeTiles/trip" to "Большие приборы и расход",
    "homeTiles/warmup" to "ОЖ, масло и подсказка прогрева",
    "homeTiles/nav" to "Карта на две трети экрана",
    "homeTiles/cockpit" to "Круглый наддув, плитки по бокам",
    "homeTiles/neon" to "Пять чисел в розовых сегментах",
    "homeTiles/redneon" to "Пять чисел в красных рамках",
    "homeTiles/turbo" to "Наддув, смесь, детонация, IAM",
    "homeTiles/offroad" to "ATF, крен и муфта привода",
    "homeTiles/night" to "Мягкие ЖК-приборы и 3 числа",
    "homeTiles/diag" to "15 чисел без машины",
    "driveTiles/response" to "Педаль, дроссель и графики",
    "driveTiles/track" to "Спорт-дисплей и графики",
    "driveTiles/runs" to "Разгон, торможение и пики",
    "driveTiles/accel" to "Наддув и смесь на графиках",
    "driveTiles/target" to "Цель и факт наддува",
    "driveTiles/knock" to "Откат и зажигание на графике",
    "driveTiles/minimal" to "Две стрелки и график смеси",
    "driveTiles/mixture" to "AFR и коррекции на графиках",
    "tcuTiles/factory" to "Экран АКПП как был",
    "tcuTiles/atf" to "ATF крупно и её график",
    "tcuTiles/awd" to "Муфта и колёса: пробуксовка",
    "tcuTiles/minimal" to "Селектор, ATF и график",
    "tcuTiles/lockup" to "Гидротрансформатор и графики",
    "tcuTiles/diag" to "Всё об АКПП для стоянки",
    "fuelTiles/factory" to "Экран расхода как был",
    "fuelTiles/compact" to "Расход и бак крупно",
    "fuelTiles/trip" to "Поездка и расход по режимам",
    "fuelTiles/eco" to "Режимы и мгновенный расход",
    "fuelTiles/history" to "Бак, поездки и график расхода",
)

/** The dense presets of before 1.0-beta20: «На стоянке» on their cards. */
private val PARKED = setOf("myTiles/ice", "myTiles/blueled", "myTiles/diag", "homeTiles/diag", "tcuTiles/diag")

object BuiltInPresets {
    val all: List<BoardPreset> by lazy {
        (HOME + MY + DRIVE + TCU + FUEL).map { p ->
            if (p.short.isNotEmpty()) p else p.copy(short = SHORTS[p.id] ?: "", parkedOnly = p.id in PARKED)
        }
    }

    fun of(board: String): List<BoardPreset> = all.filter { it.board == board }
}

package kg.forester.sg.data

/**
 * A kind of warning the driver can switch off in «Предупреждения»: its name there, one line on what it is about, the
 * alert ids it covers. [canBeDanger]: some of its alerts come red (overheating, no oil pressure…), and those are shown
 * once a trip even when the kind is off, see [AlertMute.route].
 */
class AlertKind(
    val key: String, val group: String, val title: String, val sub: String,
    val ids: List<String> = listOf(key), val canBeDanger: Boolean = false,
)

/**
 * Every warning the app raises, grouped as the driver thinks of them. A mute is kept by kind, not by alert id: the
 * IAM's four ids are one thing to the driver, and a tyre's warning is one kind whatever the wheel.
 * The test AlertMuteTest scans the sources so that a new alert id can't be left out of this list.
 */
object AlertKinds {
    private const val KNOCK = "Детонация и IAM"
    private const val BOOST = "Наддув"
    private const val MIX = "Смесь и топливо"
    private const val IDLE = "Холостой ход и датчики"
    private const val COOL = "Охлаждение и прогрев"
    private const val OIL = "Масло и выхлоп"
    private const val ATF = "АКПП и привод"
    private const val TYRES = "Шины (TPMS)"
    private const val POWER = "Аккумулятор и генератор"
    private const val OTHER = "Прочее"

    val ALL: List<AlertKind> = listOf(
        AlertKind("iam", KNOCK, "IAM снизился", "ЭБУ убавил угол зажигания: детонация или плохой бензин",
            listOf("iam", "iamDrop", "iamBelow", "iamFuel"), canBeDanger = true),
        AlertKind("iamRelearn", KNOCK, "IAM подбирается заново", "Подсказка: после сброса ЭБУ или плохого бензина угол возвращается не сразу"),
        AlertKind("flkc", KNOCK, "Выученная коррекция (FLKC)", "ЭБУ стабильно снимает угол на одном режиме",
            listOf("flkc", "flkcStep"), canBeDanger = true),
        AlertKind("fbkc", KNOCK, "Откат зажигания (FBKC)", "Мотор детонировал под нагрузкой, ЭБУ убрал угол",
            listOf("fbkc", "fbkcPull"), canBeDanger = true),
        AlertKind("knockCyl", KNOCK, "Детонация в одном цилиндре", "Чаще всего срабатывает один и тот же цилиндр"),
        AlertKind("atShiftKnock", KNOCK, "Откаты на переключениях АКПП", "Похоже на ложную детонацию от щелчков коробки"),

        AlertKind("overboost", BOOST, "Перенаддув", "Наддув выше обычного для этой машины"),
        AlertKind("fuelCut", BOOST, "Отсечка топлива на разгоне", "ЭБУ на мгновение отключил топливо на полном газу", canBeDanger = true),
        AlertKind("springBoost", BOOST, "Наддув на пружине", "ЭБУ отключил управление наддувом после перенаддува"),
        AlertKind("underboost", BOOST, "Недодув", "Наддув не дотягивает до цели или до обычного", listOf("underboost", "underTarget")),
        AlertKind("wgdcMax", BOOST, "Соленоид наддува на пределе", "Турбина или впуск не справляются с запросом ЭБУ"),
        AlertKind("boostFloat", BOOST, "Наддув плавает", "Скачет на разгоне: соленоид, шланги, пружина актуатора"),
        AlertKind("spoolLate", BOOST, "Турбина позже выходит на наддув", "Наддув приходит на более высоких оборотах, чем раньше"),
        AlertKind("spool", BOOST, "Замер спула", "Сообщение, на каких оборотах набран 1 бар"),
        AlertKind("leanBoost", BOOST, "Бедная смесь под наддувом", "Смесь беднее цели на полной нагрузке", canBeDanger = true),
        AlertKind("fuelPump", BOOST, "Топливный насос на пределе", "Под наддувом насос на максимуме, а смесь беднеет"),
        AlertKind("icEff", BOOST, "Интеркулер", "Интеркулер снимает мало тепла на разгоне"),
        AlertKind("heatSoak", BOOST, "Горячий воздух во впуске", "На полном газу воздух на входе намного горячее, чем при пуске"),
        AlertKind("mapLimit", BOOST, "Датчик давления на пределе", "Стандартный параметр не показывает наддув выше 255 кПа"),
        AlertKind("turbo", BOOST, "Турботаймер", "Сколько подождать на холостых перед выключением", listOf("turbo", "turboOk")),

        AlertKind("lean", MIX, "Бедная смесь", "ЭБУ постоянно добавляет топливо: подсос воздуха", canBeDanger = true),
        AlertKind("rich", MIX, "Богатая смесь", "ЭБУ постоянно убирает топливо", canBeDanger = true),
        AlertKind("idleLean", MIX, "Бедно на холостых", "На холостых ЭБУ добавляет больше топлива, чем в движении"),
        AlertKind("afRail", MIX, "Коррекция смеси на пределе", "ЭБУ добавляет или убирает почти всё, что может"),
        AlertKind("afFrozen", MIX, "Датчик состава смеси не работает", "ЭБУ не пользуется датчиком и работает вслепую"),
        AlertKind("trimSwing", MIX, "Коррекция смеси качается", "От упора до упора на ровном газу: стареет датчик"),
        AlertKind("resetLoop", MIX, "Смесь после сброса ЭБУ", "Подсказка: коррекция включается не сразу"),
        AlertKind("injDuty", MIX, "Форсунки на пределе", "Форсунки работают почти без пауз", canBeDanger = true),
        AlertKind("mafHigh", MIX, "Датчик расхода воздуха завышает", "ЭБУ убирает топливо при большом расходе"),
        AlertKind("fuelDp", MIX, "Давление топлива", "Не в норме или не успевает за наддувом (SensorBox)"),
        AlertKind("bankSplit", MIX, "Ряды H6 расходятся по смеси", "Одна сторона шестицилиндрового мотора корректируется иначе другой"),
        AlertKind("misfire", MIX, "Пропуски зажигания", "Счётчик пропусков ЭБУ растёт в одном или нескольких цилиндрах"),
        AlertKind("mafMax", MIX, "ДМРВ на пределе шкалы", "Датчик расхода воздуха упёрся в 5 В под нагрузкой"),
        AlertKind("fuelPulse", MIX, "Пульсации давления топлива", "Размах на холостых: демпфер или шланг регулятора"),
        AlertKind("wideband", MIX, "ШДК: два одинаковых адаптера", "Не понятно, какой адаптер ШДК, а какой кабель ЭБУ"),
        AlertKind("lpgEmpty", MIX, "Газ закончился (ГБО)", "По расчёту баллон пуст: дальше расход считается бензином"),

        AlertKind("idleRpm", IDLE, "Обороты холостого хода", "Высокие, низкие или плавающие на прогретом моторе",
            listOf("idleHigh", "idleLow", "idleHunt")),
        AlertKind("idleMaf", IDLE, "Воздух на холостых", "Датчик расхода видит слишком много или мало воздуха"),
        AlertKind("idleMap", IDLE, "Слабое разрежение на холостых", "Подсос воздуха, низкая компрессия или фазы"),
        AlertKind("avcsIdle", IDLE, "AVCS не возвращается", "Фазорегулятор не встаёт на место на холостых"),
        AlertKind("camSkew", IDLE, "Распредвалы стоят по-разному", "Левый и правый разошлись: ремень ГРМ или AVCS"),
        AlertKind("atm", IDLE, "Датчик атмосферного давления", "Показывает нереальное давление"),
        AlertKind("tempPlaus", IDLE, "Датчики температуры не сходятся", "После ночи ОЖ и воздух должны быть одинаковыми"),

        AlertKind("hot", COOL, "Перегрев", "ОЖ 105° и выше", canBeDanger = true),
        AlertKind("warm102", COOL, "Мотор горячее обычного", "ОЖ от 102°"),
        AlertKind("hotSpeed", COOL, "Горячо на скорости", "На ходу ОЖ выше 100°"),
        AlertKind("fans", COOL, "Вентиляторы радиатора", "В пробке греется: похоже, не включаются вентиляторы",
            listOf("fans", "fanRelay")),
        AlertKind("spike", COOL, "Резкий рост температуры ОЖ", "За минуту на ровном ходу: воздух в системе"),
        AlertKind("thermostat", COOL, "Термостат", "Мотор не прогревается в движении: термостат открыт"),
        AlertKind("cold", COOL, "Мотор не прогрет", "Высокие обороты или полный газ на холодном моторе"),
        AlertKind("coldBoost", COOL, "Наддув на холодном моторе", "Под наддувом, пока масло холодное"),

        AlertKind("oilPress", OIL, "Давление масла", "Ниже нормы для оборотов или почти нет (SensorBox)", canBeDanger = true),
        AlertKind("oilRevs", OIL, "Давление масла на 3500 об/мин", "Ниже привычного на прогретом моторе"),
        AlertKind("egt", OIL, "Температура выхлопа (EGT)", "Выше порога датчика"),

        AlertKind("atfHot", ATF, "Перегрев ATF", "Масло в коробке выше 100°", listOf("atfHot", "atfWarm", "atfElevated"), canBeDanger = true),
        AlertKind("atfCold", ATF, "Коробка не прогрета", "Полный газ или высокие обороты, пока масло в коробке холоднее 40°"),
        AlertKind("atfSensor", ATF, "Датчик температуры ATF", "Показывает неправдоподобные значения"),
        AlertKind("atfLamp", ATF, "Лампа температуры АКПП", "Блок АКПП сам видит перегрев или неисправность", canBeDanger = true),
        AlertKind("limp", ATF, "Аварийный режим АКПП", "Коробка держит третью передачу", canBeDanger = true),
        AlertKind("lockSlip", ATF, "Блокировка гидротрансформатора", "Проскальзывает при команде на блокировку",
            listOf("lockSlip", "lockSlipF")),
        AlertKind("gearSlip", ATF, "Пробуксовка на передаче", "Обороты выше обычного для скорости на полном газу"),
        AlertKind("tyres", ATF, "Колёса крутятся по-разному", "Разный износ или давление спереди и сзади"),

        AlertKind("tyre", TYRES, "Низкое давление в шине", "Датчик колеса показывает давление ниже порога", canBeDanger = true),
        AlertKind("leak", TYRES, "Шина теряет давление", "Давление колеса падает"),

        AlertKind("altLow", POWER, "Генератор не заряжает", "Напряжение на работающем моторе низкое", canBeDanger = true),
        AlertKind("altHigh", POWER, "Перезаряд", "Напряжение зарядки выше 15 В", canBeDanger = true),
        AlertKind("altCutout", POWER, "Умная зарядка Subaru", "Подсказка: 12,5–13 В на ходу, и как отличить от неисправного генератора"),
        AlertKind("battLow", POWER, "Аккумулятор разряжен", "Напряжение на стоянке ниже 12,2 В"),
        AlertKind("battCrank", POWER, "Слабый пуск", "Напряжение при пуске или после него", listOf("battCrank", "battRecover")),
        AlertKind("headUnitOn", POWER, "Магнитола не выключается", "Связи с ЭБУ нет, а магнитола работает и разряжает АКБ"),

        AlertKind("service", OTHER, "Напоминания о ТО", "Подошёл срок по пробегу или дате"),
        AlertKind("custom", OTHER, "Свои тревоги", "Ваши пороги из списка «Свои тревоги»", listOf("custom", "customUnits"), canBeDanger = true),
        AlertKind("newCode", OTHER, "Новый код ошибки", "Появился код, которого не было при прошлой проверке"),
        AlertKind("testMode", OTHER, "Тест-режим ЭБУ", "Замкнуты разъёмы тест-режима под рулём"),
        AlertKind("run", OTHER, "Результаты замеров", "Время разгона и торможения после замера"),
        AlertKind("lap", OTHER, "Время круга", "Сообщение после каждого круга"),
        AlertKind("update", OTHER, "Новая версия", "Вышло обновление приложения"),
        AlertKind("home-lost", OTHER, "CarPulse больше не главный экран", "Android снял выбор после аварийного закрытия"),
        AlertKind("splitHelp", OTHER, "Подсказка о разделении экрана", "Как открывать приложения рядом без root"),
        AlertKind("log-upload", OTHER, "Журнал не отправился", "Отправка журнала разработчику не удалась"),
        AlertKind("defogLog", OTHER, "Лог кнопкой обогрева", "Запись лога началась или остановилась кнопкой заднего стекла"),
        AlertKind("voiceMissing", OTHER, "Голос не скачан", "Голос для предупреждений не скачался, а в магнитоле нет русского: пока они звучат сигналом"),
    )

    private val byKey = ALL.associateBy { it.key }
    private val byId = ALL.flatMap { k -> k.ids.map { it to k } }.toMap()
    /** Ids with a part that changes: the wheel of a tyre (tyreFL), the time of an adb test. */
    private val TYRE = Regex("tyre[A-Z0-9_]+")
    private val LEAK = Regex("leak[A-Z0-9_]+")
    private val TEST = Regex("test\\d+")
    private val CUSTOM = Regex("custom[A-Z0-9_]+")

    /** The kind's key for an alert id; an id this list doesn't know is a kind of its own (it can still be muted from its banner). */
    fun keyOf(id: String): String = byId[id]?.key ?: when {
        TYRE.matches(id) -> "tyre"
        LEAK.matches(id) -> "leak"
        TEST.matches(id) -> "test"
        CUSTOM.matches(id) -> "custom"
        else -> id
    }

    fun kind(key: String): AlertKind? = byKey[key]

    /** The groups in their order, each with its kinds. */
    val groups: List<Pair<String, List<AlertKind>>> = ALL.groupBy { it.group }.toList()

    /** About a head unit wired into the car: a phone is taken out with its owner, and no link there means just that. */
    private val HEAD_UNIT_ONLY = setOf("headUnitOn")

    /** Whether the kind [key] has anything to say on this device. */
    fun fits(key: String, phone: Boolean) = !phone || key !in HEAD_UNIT_ONLY

    /** [groups] as this device's list shows them. */
    fun groupsFor(phone: Boolean): List<Pair<String, List<AlertKind>>> =
        groups.map { (g, kinds) -> g to kinds.filter { fits(it.key, phone) } }.filter { it.second.isNotEmpty() }
}

/**
 * What the driver switched off, by kind ([AlertKinds.keyOf]): [hidden] neither shown nor spoken, [silent] shown, not spoken.
 * Kept in the settings (so in a backup), see [Settings.alertMute].
 */
data class AlertMute(val hidden: Set<String> = emptySet(), val silent: Set<String> = emptySet()) {
    fun shown(key: String) = key !in hidden
    fun voiced(key: String) = key !in hidden && key !in silent
    fun show(key: String, on: Boolean) = copy(hidden = if (on) hidden - key else hidden + key)
    fun voice(key: String, on: Boolean) = copy(silent = if (on) silent - key else silent + key)
    val any get() = hidden.isNotEmpty() || silent.isNotEmpty()

    /** Where one warning goes. */
    data class Route(val banner: Boolean, val voice: Boolean, val history: Boolean)

    companion object {
        val ALL_ON = Route(banner = true, voice = true, history = true)
        val NOWHERE = Route(banner = false, voice = false, history = false)

        /**
         * A warning of kind [key] at [danger] level: an ordinary one that is off goes nowhere, not even to the history
         * (50 lines, which a chatty warning would fill); one that is only [silent] is shown and not spoken. A danger
         * keeps its line in the history whatever the setting, and a switched-off one still comes up and speaks the
         * first time this trip ([firstThisTrip]): off for a danger only stops the repeats.
         */
        fun route(mute: AlertMute, key: String, danger: Boolean, firstThisTrip: Boolean): Route {
            val hidden = key in mute.hidden
            val silent = key in mute.silent
            if (!hidden && !silent) return ALL_ON
            if (!danger) return if (hidden) NOWHERE else Route(banner = true, voice = false, history = true)
            return Route(banner = !hidden || firstThisTrip, voice = firstThisTrip, history = true)
        }

        fun parse(s: String): Set<String> = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        fun format(set: Set<String>): String = set.sorted().joinToString(",")
    }
}

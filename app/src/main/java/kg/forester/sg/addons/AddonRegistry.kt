package kg.forester.sg.addons

/**
 * «Дополнения»: the parts of the app a driver can switch off whole (see carpulse-handoff/specs/addons.md). Plain Kotlin,
 * no Android, so the JVM tests check it. A switched-off add-on runs nothing in the background, its screens, cards and
 * settings are hidden and nothing of the driver's is deleted: switched on again, everything is back where it was.
 *
 * The core (gauges, consumption, codes, «Мониторинг», battery, log, apps, CAN) is not an add-on and is always there.
 */
enum class AddonCategory(val title: String) {
    LOOK("Внешний вид"), MEDIA("Мультимедиа"), NAV("Навигация"), VOICE("Голос"), PERF("Замеры"), HARDWARE("Оборудование")
}

/** The profiles of the first run and the chips of the screen; [CUSTOM] is any other choice. */
enum class AddonProfile(val title: String) { MINIMUM("Минимум"), STANDARD("Стандарт"), ALL("Всё"), CUSTOM("Своё") }

class Addon(
    /** Saved in the addons prefs: never rename one (AddonRegistryTest holds the list). */
    val id: String,
    val title: String,
    /** The card's two lines. */
    val description: String,
    /** A Lucide icon's name, turned into the icon by the UI ([kg.forester.sg.ui.addonIcon]). */
    val icon: String,
    val category: AddonCategory,
    /** The «Функции» switch this add-on took over (settings "f_<key>"): an existing install keeps its off. */
    val legacyKey: String? = null,
    /** [kg.forester.sg.Screen] names it owns: gone from the menu while off. */
    val screens: List<String> = emptyList(),
    /** Card ids it owns on every board. */
    val cards: Set<String> = emptySet(),
    /** Card id prefixes it owns (box_A0, outw_3…). */
    val cardPrefixes: Set<String> = emptySet(),
    /** Content packs of these groups belong to it (PackCatalog). */
    val packGroups: Set<String> = emptySet(),
    /** Switched on with it, and off when one of them goes off. */
    val requires: Set<String> = emptySet(),
    /** Only the line «Работает лучше вместе с…». */
    val soft: Set<String> = emptySet(),
    /** An add-on of a later version: on at an existing install if an existing function moved into it, off if it's new. */
    val defaultForExisting: Boolean = true,
    /** The card's line, whole in two lines (at most [LEAD_MAX] characters); [description] is the details sheet's. */
    val lead: String = description,
    /** The load chips of the card: «Память: 7–15 МБ», «Фон: микрофон постоянно». */
    val loads: List<String> = emptyList(),
    /** 0…3: how much it weighs on a weak unit, summed into the screen's load meter. */
    val weight: Int = 1,
    /** The settings it hides while off, for the confirmation («Звук и голос → Музыка при запуске»). */
    val settings: List<String> = emptyList(),
    /** What stops working in the background while off, for the confirmation. */
    val stops: List<String> = emptyList(),
    /** A line added to the confirmation (SensorBox's outputs). */
    val warning: String? = null,
) {
    fun ownsCard(card: String): Boolean = card in cards || cardPrefixes.any { card.startsWith(it) }

    companion object {
        /** Three lines of a card at its narrowest (the two-column grid at 1280×720, the parked text floor): never «…». */
        const val LEAD_MAX = 70
    }
}

/** A set of add-ons with their links; [AddonCatalog.registry] is the app's, the tests build their own. */
class AddonRegistry(val all: List<Addon>, private val profileSets: Map<AddonProfile, Set<String>> = emptyMap()) {
    private val byId = all.associateBy { it.id }
    val ids: List<String> = all.map { it.id }

    operator fun get(id: String): Addon? = byId[id]

    /** The add-on owning [card], null for a core card. */
    fun ownerOfCard(card: String): String? = all.firstOrNull { it.ownsCard(card) }?.id

    /** The add-on owning the screen named [screen], null for the core. */
    fun ownerOfScreen(screen: String): String? = all.firstOrNull { screen in it.screens }?.id

    /** What a profile switches on; ALL is every add-on, CUSTOM has none of its own. */
    fun profile(p: AddonProfile): Set<String> = when (p) {
        AddonProfile.ALL -> ids.toSet()
        AddonProfile.CUSTOM -> emptySet()
        else -> profileSets[p].orEmpty()
    }

    /** The profile [on] is exactly, CUSTOM if none. */
    fun profileOf(on: Set<String>): AddonProfile =
        listOf(AddonProfile.MINIMUM, AddonProfile.STANDARD, AddonProfile.ALL).firstOrNull { profile(it) == on } ?: AddonProfile.CUSTOM

    /** [ids] and everything they need, transitively. */
    fun withRequired(ids: Set<String>): Set<String> {
        val out = LinkedHashSet<String>()
        val todo = ArrayDeque(ids.filter { it in byId })
        while (todo.isNotEmpty()) {
            val id = todo.removeFirst()
            if (out.add(id)) byId[id]?.requires?.forEach { if (it !in out) todo.addLast(it) }
        }
        return out
    }

    /** [ids] and everything that needs them, transitively. */
    fun withDependents(ids: Set<String>): Set<String> {
        val out = LinkedHashSet<String>()
        val todo = ArrayDeque(ids.filter { it in byId })
        while (todo.isNotEmpty()) {
            val id = todo.removeFirst()
            if (out.add(id)) all.filter { id in it.requires && it.id !in out }.forEach { todo.addLast(it.id) }
        }
        return out
    }
}

/** The app's add-ons, in the order of the screen and of the service's start. */
object AddonCatalog {
    const val CAR3D = "car3d"
    const val MEDIA = "media"
    const val VIDEO = "video"
    const val MAPS = "maps"
    const val VOICE_ALERTS = "voice_alerts"
    const val VOICE_ASSISTANT = "voice_assistant"
    const val PERF = "perf"
    const val MOTION = "motion"
    const val SENSORBOX = "sensorbox"
    const val WIDEBAND = "wideband"
    const val USB_SCREEN = "usb_screen"
    const val TPMS = "tpms"
    const val LPG = "lpg"
    const val ROM_EDITOR = "rom_editor"

    val list: List<Addon> = listOf(
        Addon(
            CAR3D, "3D-автомобиль",
            "Вращающаяся 3D-модель вашей машины на главном экране: окраска, номер, 3D-мотор в «Мониторинге». Кузова и моторы скачиваются отдельно (2,5–4,5 МБ). На слабой магнитоле выключите: освободится 7–15 МБ памяти.",
            "Car", AddonCategory.LOOK, cards = setOf("car3d"), packGroups = setOf("body", "engine"),
            // measured: 6–7 MB PSS less with it off on the factory Home at 1280×720 (decoded frames); more on bigger screens
            loads = listOf("Память: 7–15 МБ", "Скачать: кузов 2,5–4,5 МБ"), weight = 3,
            settings = listOf("Внешний вид → Машина на экране", "Мониторинг → Мотор"),
            stops = listOf("3D-машина на «Главной»", "3D-мотор в «Мониторинге»"),
            lead = "3D-модель вашей машины на «Главной» и 3D-мотор в «Мониторинге»",
        ),
        Addon(
            MEDIA, "Медиа",
            "Экран «Медиа», мини-плеер и виджет «Плеер»: радио магнитолы, музыка с флешки и из памяти, Яндекс Музыка, Zaycev, Bluetooth, эквалайзер, музыка при запуске. Выключите, если музыкой управляете в другой программе.",
            "Music", AddonCategory.MEDIA, screens = listOf("Media"), cards = setOf("player"),
            soft = emptySet(), loads = listOf("Память: 5–15 МБ", "Фон: связь с радио магнитолы"), weight = 2,
            settings = listOf("Система → Включать музыку при запуске"),
            stops = listOf("мини-плеер", "связь с радио магнитолы", "музыка при запуске"),
            lead = "Экран «Медиа», мини-плеер и виджет «Плеер»: радио, флешка, Bluetooth",
        ),
        Addon(
            VIDEO, "Видео",
            "Фильмы и сериалы: ts.kg и oc.kg, YouTube, торренты (TorrServer). На ходу видео встаёт на паузу, если включено «Останавливать видео на ходу» (у новых установок включено); выключено — идёт и на ходу, нельзя только выбрать новый торрент.",
            "Clapperboard", AddonCategory.MEDIA, legacyKey = "video", screens = listOf("Video"),
            loads = listOf("Память: 60–150 МБ при просмотре торрента"), weight = 1,
            settings = listOf("Функции → Останавливать видео на ходу", "Функции → Регион видео"),
            stops = listOf("TorrServer"),
            lead = "Фильмы и сериалы: ts.kg, oc.kg, YouTube, торренты",
        ),
        Addon(
            MAPS, "Карты и навигация",
            "Мини-карта, виджет «Карта с маршрутом», подсказки Яндекс Навигатора и 2ГИС на приборке. Карта OpenStreetMap сохраняется для работы без сети.",
            "MapPinned", AddonCategory.NAV, cards = setOf("minimap", "navmap", "navcluster"),
            loads = listOf("Память: 5–20 МБ, пока видна карта", "GPS 10 раз в секунду"), weight = 2,
            stops = listOf("подсказки навигатора на приборке", "связь с 2ГИС"),
            lead = "Мини-карта, карта с маршрутом и подсказки навигатора на приборке",
        ),
        Addon(
            VOICE_ALERTS, "Голоса предупреждений",
            "Естественные голоса без интернета (Ирина, Дмитрий, Supertonic) для голосовых предупреждений. Голос скачивается один раз, 20–123 МБ. Если выключить, предупреждения произносит голос Android или звучит сигнал.",
            "AudioLines", AddonCategory.VOICE,
            loads = listOf("Память: 60–200 МБ на минуту после предупреждения", "Скачать: голос 20–123 МБ"), weight = 2,
            settings = listOf("Звук и голос → Голосовые предупреждения"),
            stops = listOf("естественные голоса (останется голос Android)"),
            lead = "Естественные голоса без интернета для голосовых предупреждений",
        ),
        Addon(
            VOICE_ASSISTANT, "Голосовой помощник",
            "Управление голосом без интернета по слову-активатору: экраны, музыка, навигатор, вопросы о машине. Постоянно слушает микрофон и занимает около 300 МБ памяти: включайте на магнитолах с 3 ГБ и больше.",
            "Mic", AddonCategory.VOICE, packGroups = setOf("voice_model"),
            soft = setOf(MEDIA, MAPS, VOICE_ALERTS),
            loads = listOf("Память: около 300 МБ", "Фон: микрофон постоянно", "Скачать: 41–46 МБ"), weight = 3,
            settings = listOf("Звук и голос → Голосовой помощник"),
            stops = listOf("слово-активатор и голосовые команды"),
            lead = "Управление голосом без интернета: экраны, музыка, навигатор",
        ),
        Addon(
            PERF, "Замеры и трек",
            "Экран «Замеры»: 0–100, 402 м, диностенд, круги и карта трека, виджеты «Разгон» и «Пики». GPS опрашивается с максимальной частотой.",
            "Timer", AddonCategory.PERF, legacyKey = "perf", screens = listOf("Perf"),
            cards = setOf("run", "peaks", "p_accel", "p_brake"), soft = setOf(MOTION),
            loads = listOf("GPS 10 раз в секунду"), weight = 1,
            stops = listOf("запись замеров и трека"),
            lead = "Экран «Замеры»: 0–100, 402 м, диностенд, круги и карта трека",
        ),
        Addon(
            MOTION, "G-метр и крен",
            "Перегрузки и наклон по акселерометру магнитолы: виджеты G-метр и Крен, панели «G-радар» и «Крен и тангаж». Помогает отличать удар на яме от детонации. Датчик опрашивается 50 раз в секунду.",
            "Move3d", AddonCategory.PERF, legacyKey = "motion",
            cards = setOf("gmeter", "incline", "gforce", "p_tilt", "p_gradar"),
            loads = listOf("Фон: датчик 50 раз в секунду"), weight = 1,
            stops = listOf("акселерометр (журнал детонации перестанет отличать ямы)"),
            lead = "Перегрузки и наклон по акселерометру: G-метр, крен, G-радар",
        ),
        Addon(
            SENSORBOX, "SensorBox (Arduino, ESP32)",
            "Своя плата с датчиками: давление и температура масла, ЕГТ (MAX31855), реле и кнопки, дисплеи, CAN. Плата прошивается из приложения, схемы подключения в 3D скачиваются.",
            "Cpu", AddonCategory.HARDWARE, cardPrefixes = setOf("box_", "outw_"), packGroups = setOf("boards3d"),
            loads = listOf("Фон: опрос платы раз в секунду", "Скачать: схемы 3D 5,9 МБ"), weight = 1,
            settings = listOf("Датчики и экраны → SensorBox"),
            stops = listOf("связь с платой", "реле и кнопки", "дисплеи платы"),
            warning = "Выходы платы выключатся: реле и вентиляторы платы останутся выключенными, пока SensorBox снова не включат.",
            lead = "Своя плата с датчиками: масло, ЕГТ, реле и кнопки, дисплеи, CAN",
        ),
        Addon(
            WIDEBAND, "ШДК Innovate по USB",
            "Широкополосный лямбда-зонд Innovate LC-2, LC-1, MTX-L через USB-адаптер: AFR и λ на экранах и в логе.",
            "Flame", AddonCategory.HARDWARE, cards = setOf("wideband_afr", "wideband_lambda"),
            loads = listOf("Фон: раз в секунду"), weight = 1,
            settings = listOf("Датчики и экраны → ШДК по USB"),
            stops = listOf("чтение ШДК"),
            lead = "Лямбда-зонд Innovate по USB: AFR и λ на экранах и в логе",
        ),
        Addon(
            USB_SCREEN, "Цветной USB-экран",
            "Отдельный экран на ESP32 (Waveshare, LilyGO) по USB с вашими приборами. Прошивка скачивается под вашу плату.",
            "Monitor", AddonCategory.HARDWARE, packGroups = setOf("usbscreen_fw"),
            loads = listOf("Фон: поиск экрана на USB", "Скачать: прошивка 0,5 МБ"), weight = 1,
            settings = listOf("Датчики и экраны → Цветной экран"),
            stops = listOf("вывод на USB-экран"),
            lead = "Отдельный экран на ESP32 по USB с вашими приборами",
        ),
        Addon(
            TPMS, "Давление в шинах (TPMS)",
            "Bluetooth-датчики давления и температуры в шинах: виджет «Шины», вкладка в «Мониторинге», предупреждения.",
            "Disc3", AddonCategory.HARDWARE, cards = setOf("tyres"),
            loads = listOf("Фон: поиск датчиков по Bluetooth"), weight = 1,
            settings = listOf("Функции → Давление в шинах", "Мониторинг → Шины"),
            stops = listOf("приём датчиков шин и их предупреждения"),
            lead = "Bluetooth-датчики давления и температуры в шинах, предупреждения",
        ),
        Addon(
            LPG, "ГБО (газ)",
            "Учёт газа и бензина: переключение с бензина на газ, расход и запас газа, заправки по видам топлива.",
            "Fuel", AddonCategory.HARDWARE, cards = setOf("lpg", "lpgLeft", "lpgPer100", "lpgRange"),
            loads = listOf("Нагрузки почти нет"), weight = 0,
            settings = listOf("Машина и адаптер → ГБО (газ)"),
            stops = listOf("учёт газа"),
            lead = "Учёт газа и бензина: расход и запас газа, заправки по видам топлива",
        ),
        Addon(
            ROM_EDITOR, "Редактор прошивок",
            "Эксперимент. Открывает файл прошивки Subaru с описаниями таблиц ECUFlash, правит таблицы, пересчитывает контрольную сумму и сохраняет в новый файл. Умеет прочитать прошивку из блока Denso (SH7055, SH7058) и записать её обратно: на настоящем блоке это проверено один раз, на SH7055.",
            "FileCog", AddonCategory.HARDWARE, screens = listOf("Roms"), defaultForExisting = false,
            loads = listOf("Память: до 10 МБ, пока открыта прошивка"), weight = 0,
            stops = listOf("экран «Прошивки»"),
            lead = "Эксперимент: правка таблиц прошивки, чтение и запись блока",
        ),
    )

    val registry = AddonRegistry(
        list,
        mapOf(
            AddonProfile.MINIMUM to emptySet(),
            AddonProfile.STANDARD to setOf(CAR3D, MEDIA, MAPS, VOICE_ALERTS, PERF, MOTION),
        ),
    )
}

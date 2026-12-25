package kg.forester.sg.data

import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/**
 * The car's own screen over Android Auto ([kg.forester.sg.service.AutoCarService]): the same pages as a big USB screen
 * ([ScreenPage]), drawn on the phone and shown by the car. One set of pages for whatever car the phone is plugged into.
 */
object AutoDisplay : PageStore {
    const val ID = "auto"
    const val HOST = "com.google.android.projection.gearhead"

    override val screens = MutableStateFlow(mapOf(ID to defaults(true)))
    override val pages = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** The car shows CarPulse now: its size and how many frames a second go there; null when it does not. */
    val shown = MutableStateFlow<Shown?>(null)

    data class Shown(val w: Int, val h: Int, val fps: Float)

    /** A session with a car is open: the readings go on with the phone in a pocket. */
    @Volatile var session = false

    /** Android Auto is on this device (a phone): the settings show the car's screen only then. */
    val installed = MutableStateFlow(false)

    override fun cfgOf(id: String): ScreenCfg = screens.value[ID] ?: defaults(true)

    override fun put(id: String, c: ScreenCfg) {
        screens.value = mapOf(ID to c)
        runCatching { Repo.settings.autoDisplay = c.toJson().toString() } // (no settings in the unit tests)
    }

    fun load(saved: String, turbo: Boolean) {
        val c = runCatching { JSONObject(saved).takeIf { it.has("pages") }?.let(ScreenCfg::fromJson) }.getOrNull()
        screens.value = mapOf(ID to (c ?: defaults(turbo)))
    }

    /** What a driver looks at first: two dials, the numbers of a turbo (or not) engine, their own main screen. */
    fun defaults(turbo: Boolean) = ScreenCfg(
        pages = listOf(
            ScreenPage(1, ScreenLayout.GAUGE2, if (turbo) listOf("boost", "coolant") else listOf("rpm", "coolant")),
            ScreenPage(2, ScreenLayout.TILES6, if (turbo) listOf("coolant", "boost", "afr", "intake", "knock", "battery")
                else listOf("coolant", "afr", "timing", "knock", "intake", "battery")),
            ScreenPage(3, ScreenLayout.HOME, emptyList()),
        ),
        alert = true, fps = 10,
    )

    /**
     * Where the page goes on a surface of [w] x [h]: the part the car says nothing of its own ever covers ([stable]),
     * the part free now ([visible]) when it says nothing of that kind, else all of it. Rectangles as left, top, right, bottom.
     */
    fun area(w: Int, h: Int, stable: IntArray?, visible: IntArray?): IntArray {
        fun ok(r: IntArray?) = r?.let { intArrayOf(it[0].coerceIn(0, w), it[1].coerceIn(0, h), it[2].coerceIn(0, w), it[3].coerceIn(0, h)) }
            ?.takeIf { it[2] - it[0] >= w / 4 && it[3] - it[1] >= h / 4 }
        return ok(stable) ?: ok(visible) ?: intArrayOf(0, 0, w, h)
    }

    /** The line under the page when the values are not live; empty while they are. */
    fun note(serviceUp: Boolean, demo: Boolean, link: LinkState, stale: Boolean = false): String = when {
        demo -> "Демо-режим"
        !serviceUp -> "Откройте CarPulse на телефоне"
        link == LinkState.CONNECTED -> if (stale) "Нет новых данных" else ""
        link == LinkState.CONNECTING -> "Подключаюсь к машине…"
        link == LinkState.NO_CABLE -> "Адаптер не найден"
        link == LinkState.NO_PERMISSION -> "Нет доступа к адаптеру: посмотрите на телефон"
        else -> "Нет связи с ЭБУ"
    }
}

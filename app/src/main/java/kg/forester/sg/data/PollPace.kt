package kg.forester.sg.data

import kg.forester.sg.service.SlowPoll
import kotlinx.coroutines.flow.MutableStateFlow

/** How often a value is read: in every request, in its turn (about 0.7 to 3 s), about every ten seconds. */
enum class Pace { EVERY, TURNS, RARE }

/**
 * The dot on each card in the edit mode (Alexander, 2026-12-28): green, yellow or red by how fast its value is read
 * from the engine unit now. It is what the plan of the requests says (service/SlowPoll), not only the driver's choice:
 * the revs are in every request with nothing chosen.
 */
object PollPace {
    /** [paces]: ms by address, 0 in every request; [roles]: the addresses of the guard's roles (EngineGuard). */
    class Plan(val paces: Map<Int, Int> = emptyMap(), val roles: Map<String, IntArray> = emptyMap())

    /** Of the last connection; empty before the first one, then the driver's choice is all there is to go by. */
    val plan = MutableStateFlow(Plan())

    /**
     * In every request whatever is chosen (SlowPoll.hotOf): the needles, the air with the mixture, and what is counted from
     * them. The fuel, the runs and the alarms of the engine live off these, so they can't be made rarer.
     */
    val ALWAYS = setOf("rpm", "speed", "throttle", "maf", "afr", "boost", "gaugeKpa", "map", "load", "fuel", "per100", "ve", "tach", "speedo", "airHp", "airNm")

    /** The parameters read for the guard's roles, by role. */
    @Volatile var roleIds: Map<String, String> = emptyMap()

    /** With the fast poll on: [id]'s own value is not in the stream but read apart from it, by its age. */
    fun apart(id: String, now: Long = Mono.ms()): Boolean =
        (PollRates.ROLES[id].orEmpty().mapNotNull { roleIds[it] } + listOfNotNull(id.takeIf { it.startsWith("rr:") }?.removePrefix("rr:")))
            .any { RrAge.old(it, RrAge.SIDES_MS, now) }

    /**
     * Null: not a value of the engine unit's requests (GPS, the transmission, the extra sensors). [rates]: the driver's
     * choice. [stream]: the fast poll runs and brings all of them in every frame. [params]: the ticked parameters' addresses.
     */
    fun of(id: String, plan: Plan, rates: Map<String, PollRate> = emptyMap(), stream: Boolean = false, params: Map<String, IntArray> = emptyMap()): Pace? {
        if (id !in ALWAYS && PollRates.offered(id).isEmpty()) return null
        if (id in ALWAYS) return Pace.EVERY
        if (stream) return if (apart(id)) Pace.RARE else Pace.EVERY
        val roles = PollRates.ROLES[id].orEmpty().mapNotNull { plan.roles[it] }
        val addrs = roles.ifEmpty { listOfNotNull(PollRates.STANDARD[id], params[id.removePrefix("rr:")].takeIf { id.startsWith("rr:") }) }
        val ms = addrs.flatMap { it.toList() }.mapNotNull { plan.paces[it] }.maxOrNull()
        return when {
            ms != null -> if (ms <= 0) Pace.EVERY else if (ms >= SlowPoll.RARE_MS) Pace.RARE else Pace.TURNS
            else -> when (rates[id]) { PollRate.FAST -> Pace.EVERY; PollRate.RARE -> Pace.RARE; else -> Pace.TURNS }
        }
    }

    /** Of a card of several values: its slowest one; null when none is the engine unit's. */
    fun ofAll(ids: List<String>, plan: Plan, rates: Map<String, PollRate> = emptyMap(), stream: Boolean = false, params: Map<String, IntArray> = emptyMap()): Pace? =
        ids.mapNotNull { of(it, plan, rates, stream, params) }.maxOrNull()
}

package kg.forester.sg.service

import kg.forester.sg.data.MeterStep
import kg.forester.sg.data.Repo
import kg.forester.sg.data.TripMeter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The two counters: [TripTracker] adds each sample's share, «Информация о поездке» shows and resets them. */
open class TripMeterBook(private val read: (Id) -> String, private val write: (Id, String) -> Unit, private val clock: () -> Long) {
    /** [key]: as kept in the settings; [letter]: as shown. */
    enum class Id(val key: String, val letter: String) { A("a", "А"), B("b", "Б") }

    private val now = Id.entries.associateWith { MutableStateFlow<TripMeter?>(null) }
    private val written = HashMap<Id, TripMeter>()
    /** Reset (or begun) since the app started, by the clock as it was then: only those go with a step of the clock. */
    private val dated = HashSet<Id>()

    /** Null until [load]. */
    fun of(id: Id): StateFlow<TripMeter?> = now.getValue(id)

    /** Reads the settings the first time. Both begin at the first start with this version, from nothing. */
    @Synchronized
    fun load() {
        for (id in Id.entries) if (now.getValue(id).value == null) {
            val kept = TripMeter.parse(read(id))
            if (kept != null) { written[id] = kept; now.getValue(id).value = kept } else begin(id)
        }
    }

    @Synchronized
    fun add(step: MeterStep) {
        load()
        if (step.km <= 0 && step.fuelL <= 0 && step.engineS <= 0) return
        for (id in Id.entries) {
            val m = now.getValue(id).value ?: continue
            // begun before the unit had its date: dated as soon as it has one
            val since = if (m.sinceMs == 0L) today().also { if (it != 0L) dated += id } else m.sinceMs
            now.getValue(id).value = (m + step).copy(sinceMs = since)
        }
    }

    /** Called every 30 s with the trip, not on every sample (flash wear). */
    @Synchronized
    fun save() {
        for (id in Id.entries) {
            val m = now.getValue(id).value ?: continue
            if (written[id] == m) continue
            write(id, m.format())
            written[id] = m
        }
    }

    @Synchronized
    fun reset(id: Id) = begin(id)

    /**
     * The clock was set by [d] ms: a counter begun by the old clock is moved with it. One read from the settings is not:
     * it was dated by a clock that was right, and a unit that starts at 1 January every time would push it on and on.
     */
    @Synchronized
    fun shift(d: Long) {
        for (id in dated) now.getValue(id).let { f -> f.value = f.value?.let { if (it.sinceMs == 0L) it else it.copy(sinceMs = (it.sinceMs + d).coerceAtLeast(0)) } }
    }

    private fun begin(id: Id) {
        now.getValue(id).value = TripMeter(sinceMs = today())
        dated += id
        save()
    }

    /** 0 while the unit's clock can't be right yet. */
    private fun today(): Long = clock().let { if (CodeJournal.clockRight(it, 0L)) it else 0L }
}

object TripMeters : TripMeterBook(
    read = { if (it == TripMeterBook.Id.A) Repo.settings.tripMeterA else Repo.settings.tripMeterB },
    write = { id, text -> if (id == TripMeterBook.Id.A) Repo.settings.tripMeterA = text else Repo.settings.tripMeterB = text },
    clock = System::currentTimeMillis,
)

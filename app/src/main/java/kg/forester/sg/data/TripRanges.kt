package kg.forester.sg.data

import kg.forester.sg.service.Peaks
import kotlinx.coroutines.flow.update

/**
 * «Сбросить мин/макс»: one button for the lowest and highest of every card (Alexander, 2026-12-28): the trip's ranges, the
 * «Таблица» card's own, the «Пики поездки». The averages stay, they are the trip's and no extremes; the G-meter's
 * largest pulls have a button of their own (Motion.resetMax).
 */
object TripRanges {
    /** What was there, for «Вернуть». */
    class Kept(val trip: Map<String, Pair<Float, Float>>, val table: Map<String, Pair<Float, Float>>, val peaks: Peaks)

    /** There is something to forget. */
    fun any(): Boolean = Repo.tripRange.value.isNotEmpty() || Repo.tableRange.value.isNotEmpty() || !Repo.peaks.value.empty

    fun reset(now: Long = System.currentTimeMillis()): Kept {
        val was = Kept(Repo.tripRange.value, Repo.tableRange.value, Repo.peaks.value)
        Repo.tripRange.value = emptyMap()
        Repo.tableRange.value = emptyMap()
        Repo.peaks.value = Peaks(sinceMs = now)
        return was
    }

    /** Pressed by accident: the old ones again, with what came since in them. */
    fun back(k: Kept) {
        Repo.tripRange.update { both(k.trip, it) }
        Repo.tableRange.update { both(k.table, it) }
        Repo.peaks.update { k.peaks.with(it) }
    }

    private fun both(a: Map<String, Pair<Float, Float>>, b: Map<String, Pair<Float, Float>>): Map<String, Pair<Float, Float>> {
        val out = HashMap(a)
        for ((k, v) in b) out[k] = a[k]?.let { minOf(it.first, v.first) to maxOf(it.second, v.second) } ?: v
        return out
    }
}

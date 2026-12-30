package kg.forester.sg.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import kg.forester.sg.data.LinkState
import kg.forester.sg.data.Repo
import kg.forester.sg.ssm.RrParam

/** The last section of a list to choose a value from: what has no reading now. */
internal const val NO_VALUE_NOW = "Сейчас без данных: машина этого не отдаёт или ещё не опрошено"

/**
 * [all] in sections by [group], in the order given. With [given] (a car is read) what it has no value for goes down into
 * one section at the end: a pre-1999 unit gives a dozen values, and the driver looked for them among a hundred.
 */
internal fun <T> sections(all: List<T>, group: (T) -> String, given: ((T) -> Boolean)?): List<Pair<String, List<T>>> {
    val (has, not) = if (given == null) all to emptyList() else all.partition(given)
    // nothing at all has come yet: no news about the car, so no section either
    if (has.isEmpty()) return all.groupBy(group).toList()
    return has.groupBy(group).toList() + if (not.isEmpty()) emptyList() else listOf(NO_VALUE_NOW to not)
}

/**
 * Whether [id] has a value in [ctx]; a pre-1999 unit's card by the block it shows instead. The gearbox is read only while
 * something shows it, so without a value it is taken as there, unless [noGearbox].
 */
internal fun hasValue(id: String, avail: List<RrParam>, ctx: MetricCtx, noGearbox: Boolean): Boolean {
    val m = Metrics.of(id, avail) ?: return true
    return m.read(ctx)?.isNaN() == false || (m.group == "АКПП" && !noGearbox)
}

/**
 * [hasValue] of the moment the list was opened, or null while no car is read. Taken once: chips that moved between the
 * sections under the finger would be worse than one late by a second.
 */
@Composable
internal fun rememberGiven(): ((String) -> Boolean)? {
    val link = Repo.link.collectAsState().value == LinkState.CONNECTED
    val avail = Repo.rrAvailable.collectAsState().value
    val ctx = rememberMetricCtx()
    return remember(link, avail) {
        val now = ctx.value
        if (!link || now.e.rpm == null) null
        else { id: String -> hasValue(id, avail, now, Repo.ssm1.value != null || Repo.settings.gearbox == "mt") }
    }
}

/** The catalogue's values in sections for a picker (see [sections]). */
@Composable
internal fun offeredValues(all: List<Indicator>): List<Pair<String, List<Indicator>>> {
    val given = rememberGiven()
    return sections(all, { it.group }, given?.let { g -> { ind: Indicator -> g(ind.id) } })
}

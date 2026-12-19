package kg.forester.sg.addons

import org.json.JSONArray
import org.json.JSONObject

/**
 * One switch, profile or «Включить всё» as the driver confirmed it: the new set and what the links added. [on] is the
 * whole new state; [turnedOn] and [turnedOff] are measured against [before].
 */
class AddonChange(val before: Set<String>, val on: Set<String>, val alsoOn: Set<String> = emptySet(), val alsoOff: Set<String> = emptySet()) {
    val turnedOn: Set<String> get() = on - before
    val turnedOff: Set<String> get() = before - on
    val empty: Boolean get() = on == before
}

/** The transitions of the add-on set. Pure: the store and the screen call these. */
object AddonOps {
    /** Switch [ids] on with what they need. */
    fun enable(reg: AddonRegistry, on: Set<String>, ids: Set<String>): AddonChange {
        val add = reg.withRequired(ids)
        return AddonChange(on, on + add, alsoOn = add - ids - on)
    }

    /** Switch [ids] off with what needs them. */
    fun disable(reg: AddonRegistry, on: Set<String>, ids: Set<String>): AddonChange {
        val drop = reg.withDependents(ids)
        return AddonChange(on, on - drop, alsoOff = (drop - ids).intersect(on))
    }

    fun set(reg: AddonRegistry, on: Set<String>, id: String, value: Boolean): AddonChange =
        if (value) enable(reg, on, setOf(id)) else disable(reg, on, setOf(id))

    /** Exactly [target] (with what it needs): a profile, an undo, a backup. Unknown ids are left out. */
    fun to(reg: AddonRegistry, on: Set<String>, target: Set<String>): AddonChange =
        AddonChange(on, reg.withRequired(target.filter { reg[it] != null }.toSet()))

    fun profile(reg: AddonRegistry, on: Set<String>, p: AddonProfile): AddonChange = to(reg, on, reg.profile(p))

    fun allOn(reg: AddonRegistry, on: Set<String>): AddonChange = AddonChange(on, on + reg.ids)
}

/** A state the driver can return to: «Вернуть как было · 19.12, 01:40». */
data class AddonSnapshot(val at: Long, val on: Set<String>, val why: String, val base: Boolean = false)

/**
 * The undo stack, newest last. At most [MAX]; the base snapshot (the state right after the update to the add-ons, or
 * after the first-run setup) is never pushed out and never taken off, so the way back to «как было после обновления»
 * stays.
 */
class AddonUndo(val items: List<AddonSnapshot> = emptyList()) {

    fun push(s: AddonSnapshot): AddonUndo {
        val all = items + s
        if (all.size <= MAX) return AddonUndo(all)
        val out = all.toMutableList()
        while (out.size > MAX) {
            val i = out.indexOfFirst { !it.base }
            if (i < 0) break
            out.removeAt(i)
        }
        return AddonUndo(out)
    }

    /** The state «Вернуть как было» goes to from [current]: the newest one that differs from it; null if none. */
    fun target(current: Set<String>): AddonSnapshot? = items.lastOrNull { it.on != current }

    /**
     * The stack after returning to [target]: it and everything above it are taken off (the snapshots above were the
     * same state as now), except a base one. A second press then goes deeper.
     */
    fun after(target: AddonSnapshot): AddonUndo {
        val i = items.lastIndexOf(target)
        if (i < 0) return this
        return AddonUndo(items.subList(0, i) + items.subList(i, items.size).filter { it.base })
    }

    fun toJson(): String = JSONArray().also { a ->
        items.forEach { s ->
            a.put(JSONObject().put("at", s.at).put("on", JSONArray(s.on.sorted())).put("why", s.why).also { if (s.base) it.put("base", true) })
        }
    }.toString()

    companion object {
        const val MAX = 10

        /** A broken or missing stack is an empty one. */
        fun parse(json: String?): AddonUndo = runCatching {
            if (json.isNullOrBlank()) return AddonUndo()
            val a = JSONArray(json)
            AddonUndo((0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val on = o.getJSONArray("on").let { l -> (0 until l.length()).map { l.getString(it) }.toSet() }
                AddonSnapshot(o.optLong("at"), on, o.optString("why"), o.optBoolean("base"))
            })
        }.getOrElse { AddonUndo() }
    }
}

/** The saved choice as one CSV string: one putString, so it is written whole or not at all. */
object AddonCsv {
    /** The registry's order, then ids a newer version saved (kept for a later update). */
    fun format(on: Set<String>, reg: AddonRegistry): String = (reg.ids.filter { it in on } + (on - reg.ids.toSet()).sorted()).joinToString(",")
    fun parse(s: String?): Set<String> = s.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
}

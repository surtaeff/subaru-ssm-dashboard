package kg.forester.sg.addons

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The add-ons' logic over a store: [Addons] runs one on the app's prefs, the tests their own. Every confirmed change is
 * one transaction: the state before it goes on the undo stack, the new one is saved whole, [onChange] tells the app.
 */
class AddonController(val reg: AddonRegistry, private val now: () -> Long = System::currentTimeMillis) {
    private var store: AddonStore? = null
    private val _state = MutableStateFlow(AddonState.allOn(reg))
    val state: StateFlow<AddonState> = _state.asStateFlow()

    /** Called after every change (not after [start]): the app bumps Repo.featureVersion and the manifest components. */
    var onChange: (AddonState) -> Unit = {}
    var log: (String) -> Unit = {}

    val on: Set<String> get() = _state.value.on
    fun isOn(id: String): Boolean = id in _state.value.on
    fun cardAllowed(card: String): Boolean = CardOwners.allowed(reg, _state.value.on, card)

    /**
     * The natural voices may be loaded and fetched: «Голоса предупреждений» on, and not a new install still before its
     * profile («Стандарт» stands in until then; the 64 MB voice must not start downloading for someone about to pick
     * «Минимум»). The first run's «Готово» gets the voice ready when it is kept.
     */
    fun naturalVoices(): Boolean = _state.value.let { AddonCatalog.VOICE_ALERTS in it.on && !it.profilePending }

    /** Load or migrate. A file that can't be read leaves everything on (fail-open: an old install loses nothing). */
    fun start(store: AddonStore, kind: () -> InstallKind, legacy: (String) -> Boolean, versionCode: Int) {
        this.store = store
        val saved = try {
            store.load()
        } catch (e: Exception) {
            log("addons: state unreadable ($e), all on")
            _state.value = AddonState.allOn(reg)
            return
        }
        val r = AddonMigration.run(saved, reg, kind, legacy, now(), versionCode)
        if (r.save) save(r.state, now = true)
        log(r.log)
        _state.value = r.state
    }

    /**
     * A confirmed change, [why] for the log («off media», «profile STANDARD»). False if it changed nothing. What it
     * switches goes over what is on now, whatever set it was worked out from: the screen once worked every tap out from
     * the set it had been opened with, and each switch took the one before it back (a journal of 1.0-beta51).
     */
    fun apply(change: AddonChange, why: String): Boolean {
        val s = _state.value
        val to = s.on - change.turnedOff + change.turnedOn
        if (to == s.on) return false
        commit(s.copy(on = to, undo = s.undo.push(AddonSnapshot(now(), s.on, why))))
        log("addons: $why, on=${reg.ids.filter { it in to }}, undo depth ${_state.value.undo.items.size}")
        return true
    }

    /** What switching [id] would change now. */
    fun change(id: String, value: Boolean): AddonChange = AddonOps.set(reg, on, id, value)

    fun set(id: String, value: Boolean, why: String = (if (value) "on " else "off ") + "$id (by user)"): Boolean =
        apply(change(id, value), why)

    /** «Вернуть как было»: the state it goes to now, null when there is none. */
    fun undoTarget(): AddonSnapshot? = _state.value.let { it.undo.target(it.on) }

    /** Return to [undoTarget]; the change made, null if there was nothing to return to. Not itself on the stack. */
    fun undo(): AddonChange? {
        val s = _state.value
        val t = s.undo.target(s.on) ?: return null
        val ch = AddonOps.to(reg, s.on, t.on)
        commit(s.copy(on = ch.on, undo = s.undo.after(t)))
        log("addons: back to ${t.why} (${t.at}), on=${reg.ids.filter { it in ch.on }}, undo depth ${_state.value.undo.items.size}")
        return ch
    }

    /** The tab was opened: the «Новое» mark goes. */
    fun markSeen() {
        if (!_state.value.seen) commit(_state.value.copy(seen = true), notify = false)
    }

    /** The first run's «Готово»: [on] becomes the base the driver can always return to. */
    fun finishFirstRun(on: Set<String>) {
        val s = _state.value
        val target = AddonOps.to(reg, s.on, on).on
        commit(
            s.copy(on = target, undo = AddonUndo().push(AddonSnapshot(now(), target, AddonMigration.AFTER_SETUP, base = true)), seen = true, profilePending = false),
            notify = target != s.on,
        )
        log("addons: first run, on=${reg.ids.filter { it in target }}")
    }

    /**
     * adb … --ez skipSetup true on a new install: the demo and the screenshots with everything. A choice already made
     * stays.
     */
    fun skipSetup() {
        if (_state.value.profilePending) finishFirstRun(reg.ids.toSet())
    }

    /** The «Функции» switch [key] when an add-on took it over, else null. */
    fun legacy(key: String): Boolean? = reg.all.firstOrNull { it.legacyKey == key }?.let { it.id in on }

    /** Set an old «Функции» switch an add-on took over; false if [key] isn't one. */
    fun setLegacy(key: String, value: Boolean): Boolean {
        val a = reg.all.firstOrNull { it.legacyKey == key } ?: return false
        set(a.id, value, (if (value) "on " else "off ") + "${a.id} (old switch)")
        return true
    }

    private fun commit(s: AddonState, notify: Boolean = true) {
        save(s)
        _state.value = s
        if (notify) onChange(s)
    }

    private fun save(s: AddonState, now: Boolean = false) {
        try {
            store?.save(s, now)
        } catch (e: Exception) {
            log("addons: not saved ($e)")
        }
    }
}

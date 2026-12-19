package kg.forester.sg.addons

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** What one add-on runs in the background. Called on the service's main thread; must take being called again. */
interface AddonRuntime {
    val addon: String
    /** Start the work under [scope], a child of the service's scope that the host cancels on [stop]. */
    fun start(scope: CoroutineScope)
    /** Undo start: unregister, unbind, release, clear live values. Never touches the settings or the layouts. */
    fun stop()

    companion object {
        fun of(addon: String, start: (CoroutineScope) -> Unit, stop: () -> Unit = {}): AddonRuntime = object : AddonRuntime {
            override val addon = addon
            override fun start(scope: CoroutineScope) = start(scope)
            override fun stop() = stop()
        }
    }
}

/**
 * The service's add-ons: [add] starts one right away when it is on (so the order of the service's start stays as it
 * was), [watch] then follows the switches. Each runs in its own child job; one that throws is logged and the others
 * go on. A failing add-on is not switched off by itself.
 */
class ModuleHost(private val parent: CoroutineScope, private val isOn: (String) -> Boolean, private val log: (String) -> Unit) {
    private val runtimes = ArrayList<AddonRuntime>()
    private val running = LinkedHashMap<AddonRuntime, CoroutineScope>()

    val started: List<String> get() = synchronized(this) { running.keys.map { it.addon } }

    @Synchronized
    fun add(r: AddonRuntime) {
        runtimes += r
        if (isOn(r.addon)) begin(r)
    }

    /** Bring the runtimes in line with [on]: start the ones switched on, in the order they were added; stop the others. */
    @Synchronized
    fun sync(on: Set<String>) {
        running.keys.filter { it.addon !in on }.forEach { end(it) }
        runtimes.filter { it.addon in on && it !in running }.forEach { begin(it) }
    }

    /** Follow [states] (the add-ons switched on) from now on, in [scope] (the service's main-thread one). */
    fun watch(scope: CoroutineScope, states: Flow<Set<String>>): Job = scope.launch { states.distinctUntilChanged().collect { sync(it) } }

    /** The service ends: everything stops. */
    @Synchronized
    fun stopAll() = running.keys.toList().forEach { end(it) }

    private fun begin(r: AddonRuntime) {
        val child = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
        running[r] = child
        try {
            r.start(child)
            log("addons: ${r.addon} started")
        } catch (e: Exception) {
            log("addons: ${r.addon} start failed: $e")
        }
    }

    private fun end(r: AddonRuntime) {
        val child = running.remove(r) ?: return
        child.cancel()
        try {
            r.stop()
            log("addons: ${r.addon} stopped")
        } catch (e: Exception) {
            log("addons: ${r.addon} stop failed: $e")
        }
    }
}

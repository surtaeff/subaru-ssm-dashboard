package kg.forester.sg

import kg.forester.sg.addons.AddonRuntime
import kg.forester.sg.addons.ModuleHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleHostTest {
    private val calls = ArrayList<String>()
    private val jobs = HashMap<String, Job>()

    private fun fake(id: String, failStart: Boolean = false) = AddonRuntime.of(id, { s ->
        calls += "start $id"
        if (failStart) error("boom")
        jobs[id] = s.launch(Dispatchers.Unconfined) { awaitCancellation() }
    }, { calls += "stop $id" })

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test fun startsTheOnOnesRightAwayInTheirOrder() {
        val on = setOf("a", "c")
        val host = ModuleHost(scope, { it in on }, {})
        listOf("a", "b", "c").forEach { host.add(fake(it)) }
        assertEquals(listOf("start a", "start c"), calls)
        assertEquals(listOf("a", "c"), host.started)
    }

    @Test fun switchingStartsAndStopsOnceEach() {
        val host = ModuleHost(scope, { true }, {})
        listOf("a", "b").forEach { host.add(fake(it)) }
        calls.clear()
        host.sync(setOf("a"))
        host.sync(setOf("a"))
        assertEquals(listOf("stop b"), calls)
        assertTrue(jobs["b"]!!.isCancelled)
        assertFalse(jobs["a"]!!.isCancelled)
        host.sync(setOf("a", "b"))
        host.sync(setOf("a", "b"))
        assertEquals(listOf("stop b", "start b"), calls)
        assertFalse(jobs["b"]!!.isCancelled)
    }

    @Test fun oneFailingDoesNotStopTheOthers() {
        val log = ArrayList<String>()
        val host = ModuleHost(scope, { true }, { log += it })
        host.add(fake("a", failStart = true))
        host.add(fake("b"))
        assertEquals(listOf("start a", "start b"), calls)
        assertTrue(log.any { "a start failed" in it })
        // and it isn't switched off by itself: a later sync leaves it
        calls.clear()
        host.sync(setOf("a", "b"))
        assertEquals(emptyList<String>(), calls)
    }

    @Test fun watchFollowsTheState() {
        val state = MutableStateFlow(setOf("a"))
        val host = ModuleHost(scope, { it in state.value }, {})
        host.add(fake("a")); host.add(fake("b"))
        host.watch(scope, state)
        state.value = setOf("b")
        assertEquals(listOf("start a", "stop a", "start b"), calls)
    }

    @Test fun stopAllStopsWhatRuns() {
        val host = ModuleHost(scope, { it != "b" }, {})
        listOf("a", "b", "c").forEach { host.add(fake(it)) }
        calls.clear()
        host.stopAll()
        assertEquals(listOf("stop a", "stop c"), calls)
    }
}

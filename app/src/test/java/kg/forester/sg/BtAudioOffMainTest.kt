package kg.forester.sg

import kg.forester.sg.service.BtAudio
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Executors

/**
 * The Bluetooth music app's lookup (the launcher list and its labels, seconds on a busy unit: Z259PJUQ's ANR of
 * 2026-12-16) never on the caller's thread: BtAudio.lookOffMain, and every caller goes through it.
 */
class BtAudioOffMainTest {
    @Test fun theLookRunsOnTheGivenDispatcherNotTheCallers() = runBlocking {
        val main = Executors.newSingleThreadExecutor { Thread(it, "fake-main") }.asCoroutineDispatcher()
        val io = Executors.newSingleThreadExecutor { Thread(it, "fake-io") }.asCoroutineDispatcher()
        try {
            val (caller, looked) = withContext(main) {
                val c = Thread.currentThread().name.substringBefore(" @")
                c to BtAudio.lookOffMain(io) { Thread.currentThread().name.substringBefore(" @") }
            }
            assertEquals("fake-main", caller)
            assertEquals("fake-io", looked)
        } finally { main.close(); io.close() }
    }

    @Test fun byDefaultTheIoPool() = runBlocking {
        val main = Executors.newSingleThreadExecutor { Thread(it, "fake-main") }.asCoroutineDispatcher()
        try {
            val looked = withContext(main) { BtAudio.lookOffMain { Thread.currentThread().name.substringBefore(" @") } }
            assertNotEquals("fake-main", looked)
            assertTrue(looked, looked.startsWith("DefaultDispatcher-worker"))
        } finally { main.close() }
    }

    @Test fun everyCallerOfTheLookupGoesThroughIt() {
        val root = File("src/main/java/kg/forester/sg")
        val calls = root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "BtAudio.kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                if (Regex("""\bstockBt(Music|App)\(""").containsMatchIn(line) && !line.trimStart().startsWith("//")) "${f.name}:${i + 1}: ${line.trim()}" else null
            }
        }.toList()
        assertTrue("callers found: $calls", calls.size >= 2)
        for (c in calls) assertTrue(c, "lookOffMain {" in c)
    }
}

package kg.forester.sg.packs

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A pack being fetched: [done] of [total] bytes; [error] when the last try failed; [queued]: waiting behind another. */
data class PackJob(val id: String, val done: Long = 0, val total: Long = 0, val error: String? = null, val running: Boolean = true,
                   val queued: Boolean = false) {
    val percent: Int get() = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
}

/**
 * The app's packs: the catalog in the APK, what is installed, the queue that fetches them one at a time in the
 * process's own scope (the foreground service keeps the process, so a download goes on in the background).
 */
object PackManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Mutex()
    @Volatile private var catalog: PackCatalog? = null
    @Volatile private var installer: PackInstaller? = null
    private val _jobs = MutableStateFlow<Map<String, PackJob>>(emptyMap())
    /** The packs being fetched or that failed last time, by id. */
    val jobs: StateFlow<Map<String, PackJob>> = _jobs.asStateFlow()
    private val running = HashMap<String, Job>()
    private val stopped = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile private var busy = 0
    var log: (String) -> Unit = { kg.forester.sg.ssm.SsmTrace.log(it, keep = true) }
    /** Debug builds only (adb --es packsBase http://127.0.0.1:8765/): every pack from there, for the emulator's tests. */
    @Volatile var testBase: String? = null

    fun urls(ctx: Context, p: PackInfo): List<String> = testBase?.let { listOf(it + p.file) } ?: catalog(ctx).urls(p)

    fun catalog(ctx: Context): PackCatalog = catalog ?: synchronized(this) {
        catalog ?: runCatching { PackCatalog.parse(ctx.assets.open(PackCatalog.ASSET).bufferedReader().use { it.readText() }) }
            .getOrElse { log("packs: no catalog ($it)"); PackCatalog.EMPTY }.also { catalog = it }
    }

    fun installer(ctx: Context): PackInstaller = installer ?: synchronized(this) {
        installer ?: run {
            val app = ctx.applicationContext
            @Suppress("DEPRECATION") val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionCode }.getOrDefault(0)
            PackInstaller(app.filesDir, version, { log(it) }, free = { f -> runCatching { android.os.StatFs(f.path).availableBytes }.getOrDefault(f.usableSpace) })
                .also { installer = it }
        }
    }

    fun state(ctx: Context, id: String): PackInstaller.State =
        catalog(ctx)[id]?.let { installer(ctx).state(it) } ?: PackInstaller.State.MISSING

    /** Installed in any version, or built into this APK: nothing to fetch for it to work. */
    fun usable(ctx: Context, id: String): Boolean {
        val p = catalog(ctx)[id] ?: return true
        return installer(ctx).state(p) != PackInstaller.State.MISSING || PackFs.bundled(ctx, p)
    }

    fun bytes(ctx: Context, id: String): Long = catalog(ctx)[id]?.let { installer(ctx).bytes(it) } ?: 0L

    /** Fetch [id] (queued after the one running); [byUser] only for the log. A second call while it runs does nothing. */
    fun install(ctx: Context, id: String, byUser: Boolean, onDone: (Boolean) -> Unit = {}) {
        val p = catalog(ctx)[id] ?: return
        val app = ctx.applicationContext
        synchronized(running) {
            if (running[id]?.isActive == true) return
            stopped -= id
            _jobs.update { it + (id to PackJob(id, 0, p.size, queued = true)) }
            running[id] = scope.launch {
                val ok = queue.withLock {
                    busy++
                    try {
                        // stopped while it waited its turn: nothing to fetch (the job was taken off by cancel)
                        if (id in stopped) return@withLock false
                        // fetched meanwhile by the one before it in the queue (the speech model a start waited for)
                        if (!fetchDue(installer(app).state(p))) { _jobs.update { it - id }; return@withLock true }
                        _jobs.update { it + (id to PackJob(id, 0, p.size)) }
                        log("pack $id: fetching ${p.size} B" + if (byUser) " (by user)" else " (auto)")
                        installer(app).install(p, urls(app, p), { id in stopped }) { done, total ->
                            _jobs.update { it + (id to PackJob(id, done, if (total > 0) total else p.size)) }
                        }
                        _jobs.update { it - id }
                        PackFs.version.value++
                        true
                    } catch (e: Exception) {
                        log("pack $id: failed: $e")
                        _jobs.update { it + (id to PackJob(id, 0, p.size, kg.forester.sg.data.Failure.text(e), running = false)) }
                        false
                    } finally {
                        busy--
                    }
                }
                synchronized(running) { running.remove(id) }
                onDone(ok)
            }
        }
    }

    /** Pure: a queued fetch still has something to do when its turn comes; this version's copy is there already. */
    fun fetchDue(state: PackInstaller.State): Boolean = state != PackInstaller.State.INSTALLED

    /**
     * Fetch [id] now and wait for it, in the caller's coroutine but in the same queue as [install] (so never twice at
     * once): the voice assistant's speech model, which a start in progress waits for. Nothing is fetched when the pack
     * is there in any version, an older app's own copy included. [cancelled]: the caller gave up (the assistant was
     * switched off, the language changed). Throws [PackInstaller.Failed] with the driver's words and the cause.
     */
    suspend fun await(ctx: Context, id: String, cancelled: () -> Boolean = { false }, progress: (Long, Long) -> Unit = { _, _ -> }) {
        val app = ctx.applicationContext
        val p = catalog(app)[id] ?: throw PackInstaller.Failed("Не удалось скачать: пакета нет в каталоге")
        queue.withLock {
            if (installer(app).state(p) != PackInstaller.State.MISSING) return
            busy++
            stopped -= id
            _jobs.update { it + (id to PackJob(id, 0, p.size)) }
            try {
                log("pack $id: fetching ${p.size} B (waited for)")
                installer(app).install(p, urls(app, p), { cancelled() || id in stopped }) { done, total ->
                    _jobs.update { it + (id to PackJob(id, done, if (total > 0) total else p.size)) }
                    progress(done, if (total > 0) total else p.size)
                }
                _jobs.update { it - id }
                PackFs.version.value++
            } catch (e: Exception) {
                log("pack $id: failed: $e")
                _jobs.update { it + (id to PackJob(id, 0, p.size, kg.forester.sg.data.Failure.text(e), running = false)) }
                throw e
            } finally {
                busy--
            }
        }
    }

    fun cancel(id: String) {
        stopped += id
        synchronized(running) { running.remove(id) }
        _jobs.update { it - id }
    }

    /** Only by the driver, after a confirmation. */
    fun remove(ctx: Context, id: String) {
        val p = catalog(ctx)[id] ?: return
        cancel(id)
        scope.launch {
            queue.withLock { installer(ctx).remove(p) }
            PackFs.version.value++
        }
    }

    /** At the start and from Housekeeping: interrupted installs cleaned, never while one runs. */
    fun cleanup(ctx: Context) {
        if (busy > 0) return
        runCatching { installer(ctx).cleanup() }
    }
}

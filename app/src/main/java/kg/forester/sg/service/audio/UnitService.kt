package kg.forester.sg.service.audio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How far the talk with a service of the unit's firmware has come. The numbers of its calls mean nothing before [BOUND]. */
internal enum class UnitLink {
    UNTRIED,
    /** It is there and its interface is the one the numbers were read from. */
    BOUND,
    /** Not on this unit. */
    MISSING,
    /** It is there with another interface: never asked for anything. */
    DIFFERENT,
    /** It didn't come, or doesn't answer: tried again later. */
    SILENT,
}

internal fun unitLink(installed: Boolean, answered: Boolean, descriptor: String?, wanted: String): UnitLink = when {
    !installed -> UnitLink.MISSING
    !answered -> UnitLink.SILENT
    descriptor == wanted -> UnitLink.BOUND
    else -> UnitLink.DIFFERENT
}

/** Whether to bind now: never what is missing or different, nothing while a call hangs, what kept silent after a rest ([restMs] left). */
internal fun unitBinds(link: UnitLink, hangs: Boolean, restMs: Long): Boolean =
    !hangs && link != UnitLink.MISSING && link != UnitLink.DIFFERENT && restMs <= 0

/**
 * A bound service of the unit's own firmware, asked by transaction numbers. It runs on units nobody here can test, so:
 * the firmware's own app only, and only when it answers as [descriptor]; every call off the main thread, in runCatching
 * and with a time limit; a call that hangs holds its one thread and nothing more is asked until it is back; let go after
 * [IDLE_MS] without a question, and by [close]. (Topway's TwCommands does the same for its one service and stays as it is.)
 */
internal class UnitService(
    private val ctx: Context, private val tag: String, val pkg: String, private val cls: String,
    private val action: String, private val descriptor: String, private val onClosed: () -> Unit = {},
) {
    private val lock = Mutex()
    @Volatile private var binder: IBinder? = null
    private var conn: ServiceConnection? = null
    @Volatile private var hung: Deferred<*>? = null
    @Volatile private var restUntil = 0L
    @Volatile private var usedAt = 0L
    private var idle: Job? = null
    private var errors = 0
    private var told = 0

    @Volatile var link = UnitLink.UNTRIED
        private set

    /** Bound now: a question costs no bind. */
    val bound: Boolean get() = binder?.isBinderAlive == true

    /** Another app of that name is no part of the unit. */
    val installed: Boolean by lazy {
        runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0 }.getOrDefault(false)
    }

    private fun now() = SystemClock.elapsedRealtime()

    /** The answer to call [code], null when there is none (not there, another interface, an error, too late). */
    suspend fun <T : Any> ask(code: Int, write: (Parcel) -> Unit = {}, read: (Parcel) -> T?): T? = withContext(Dispatchers.IO) {
        val b = connected() ?: return@withContext null
        usedAt = now()
        limited(CALL_MS, "call $code") { transact(b, code, write, read) }
    }

    private suspend fun connected(): IBinder? = lock.withLock {
        binder?.takeIf { it.isBinderAlive } ?: if (unitBinds(link, hung?.isActive == true, restUntil - now())) bind() else null
    }

    private suspend fun bind(): IBinder? {
        unbind()
        if (!installed) { settle(UnitLink.MISSING, "not on this unit"); return null }
        val got = CompletableDeferred<IBinder?>()
        val c = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                // came after we gave up on it: not kept
                if (got.isCancelled) runCatching { ctx.unbindService(this) } else got.complete(service)
            }
            override fun onServiceDisconnected(name: ComponentName?) { binder = null }
            override fun onNullBinding(name: ComponentName?) { got.complete(null) }
        }
        var kept = false
        try {
            val began = limited(CALL_MS, "bind") {
                ctx.bindService(Intent(action).setComponent(ComponentName(pkg, cls)), c, Context.BIND_AUTO_CREATE)
            } == true
            // the answer comes over the main thread, busy while the app starts
            val b = if (began) withTimeoutOrNull(BIND_MS) { got.await() } else null
            val name = if (b == null) null else limited(CALL_MS, "descriptor") { b.interfaceDescriptor.orEmpty() }
            val l = unitLink(true, name != null, name, descriptor)
            settle(l, if (name != null) "answers as ${name.ifEmpty { "nothing" }}" else if (b != null) "doesn't say what it is" else if (began) "silent" else "not bound")
            if (b == null || l != UnitLink.BOUND) { restUntil = now() + REST_MS; return null }
            kept = true
            binder = b; conn = c; usedAt = now()
            letGoWhenIdle()
            return b
        } finally {
            if (!kept) { got.cancel(); runCatching { ctx.unbindService(c) } }
        }
    }

    private fun settle(l: UnitLink, how: String) {
        if (l == link) return
        link = l
        if (told++ >= 12) return
        val version = runCatching { ctx.packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull()
        SsmTrace.log("$tag: service $pkg ${version ?: "-"}: $how", keep = true)
    }

    /** [block] on a coroutine of its own: one that hangs is left behind and the caller goes on after [ms]. */
    private suspend fun <T : Any> limited(ms: Long, what: String, block: () -> T?): T? {
        if (hung?.isActive == true) return null
        val job = audioScope.async(Dispatchers.IO) { runCatching(block) }
        val r = withTimeoutOrNull(ms) { job.await() }
        if (r == null) {
            hung = job
            restUntil = now() + REST_MS
            SsmTrace.log("$tag: $what: no answer in $ms ms, nothing asked until it comes back", keep = true)
            return null
        }
        r.exceptionOrNull()?.let { if (errors < 10) { errors++; SsmTrace.log("$tag: $what: $it", keep = true) } }
        return r.getOrNull()
    }

    private fun <T : Any> transact(b: IBinder, code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T?): T? {
        val d = Parcel.obtain(); val r = Parcel.obtain()
        try {
            d.writeInterfaceToken(descriptor)
            write(d)
            if (!b.transact(code, d, r, 0)) return null
            r.readException()
            return read(r)
        } finally { d.recycle(); r.recycle() }
    }

    private fun letGoWhenIdle() {
        idle?.cancel()
        idle = audioScope.launch {
            while (now() - usedAt < IDLE_MS) delay(IDLE_MS / 4)
            letGo("not asked for a while")
        }
    }

    /** Lets the service go; the next question binds it again. */
    fun close() { audioScope.launch { letGo("no longer needed") } }

    private suspend fun letGo(why: String) {
        val had = lock.withLock { (conn != null).also { unbind() } }
        if (had && told < 12) SsmTrace.log("$tag: service let go, $why", keep = true)
        onClosed()
    }

    private fun unbind() {
        conn?.let { c -> runCatching { ctx.unbindService(c) } }
        conn = null
        binder = null
        // bound again it is looked at anew: its app may have been updated meanwhile
        if (link == UnitLink.BOUND) link = UnitLink.UNTRIED
    }

    private companion object {
        const val CALL_MS = 1000L
        const val BIND_MS = 4000L
        const val REST_MS = 30_000L
        const val IDLE_MS = 60_000L
    }
}

package kg.forester.sg.service.audio

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import kg.forester.sg.service.AudioWatch
import kg.forester.sg.service.BtAudio
import kg.forester.sg.service.MediaSessions
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The phone's music on the Topway units (TS7, TS10, TS18) whose Bluetooth is a module of its own: Android sees no phone
 * and no session, com.tw.bt plays it through the unit's processor. BK7Y68V2 pressed play nine times on 1.0-beta25 and
 * nothing happened. EXPERIMENTAL, never run on a unit by us. The names and numbers are those that open launchers for
 * these units use and agree on, each read from the unit's own apps: StradaOS, Centralis, litedash, Dashwheel,
 * CarLightLauncher, ts-theme (com.tw.service.xt 2022.02.17, the version these units carry):
 *  - com.tw.bt answers GET_ID3_INFO with SEND_ID3_INFO (musicTitle, musicArtist, musicProgress, musicDuration) and goes
 *    on sending it with each song and each second. It never says whether the phone plays: the seconds running do.
 *  - its session, where there is one, takes no commands. The unit's command service does: 23 play or pause, 24
 *    previous, 25 next, 22 opens the unit's own Bluetooth music. It is exported and asks for no permission.
 *  - the processor lets the phone through to the speakers with its source 8 only, taken as the radio takes 1 (TwLink).
 * Units of the family with the phone on Android's own Bluetooth go on as before ([twModule]).
 */
internal const val TW_BT = "com.tw.bt"
private const val TW_BT_SOURCE = 8
private const val TW_BT_OFF = 0x80 or TW_BT_SOURCE
private const val GET_ID3 = "com.unisound.intent.action.GET_ID3_INFO"
private const val SEND_ID3 = "com.unisound.intent.action.SEND_ID3_INFO"
private const val PHONE_ON = "com.android.bt.connected"
private const val PHONE_OFF = "com.android.bt.disconnected"
internal const val TW_OPEN_MUSIC = 22
internal const val TW_PLAY_PAUSE = 23
internal const val TW_PREV = 24
internal const val TW_NEXT = 25

/** The phone is on the unit's own module: its app is there, and Android has neither a session of its own nor a phone. */
internal fun twModule(installed: Boolean, sessionPkg: String?, androidPhone: Boolean): Boolean =
    installed && (sessionPkg == TW_BT || sessionPkg == null && !androidPhone)

/** What com.tw.bt told last. [atMs]: when, 0 never; [movedMs]: when the seconds were last seen running, 0 never; [newMs]: since when it is this song. */
internal data class TwTrack(
    val title: String = "", val artist: String = "", val posMs: Long = 0, val totalMs: Long = 0,
    val atMs: Long = 0, val movedMs: Long = 0, val newMs: Long = 0,
)

/** [was] after one SEND_ID3_INFO. Most phones give milliseconds, some seconds: no song is shorter than 20 s. */
internal fun twId3(was: TwTrack, title: String, artist: String, progress: Long, duration: Long, now: Long): TwTrack {
    val k = if (duration in 1 until 20_000) 1000L else 1L
    val pos = progress.coerceAtLeast(0) * k
    val same = was.atMs > 0 && title.trim() == was.title
    // the first word after a silence says where the song stands, not that it runs
    val runs = same && now - was.atMs < 5000 && pos > was.posMs
    return TwTrack(title.trim(), artist.trim(), pos, duration.coerceAtLeast(0) * k, now,
        movedMs = if (runs) now else if (same) was.movedMs else 0, newMs = if (same) was.newMs else now)
}

/** Whether the phone plays: the seconds ran a moment ago; null when the unit has told nothing at all. */
internal fun twPlays(t: TwTrack, now: Long): Boolean? = when {
    t.atMs == 0L -> null
    t.movedMs > 0 && now - t.movedMs < 3500 -> true
    // a song just begun: a second or two until its seconds show
    now - t.newMs < 1500 && t.title.isNotEmpty() -> null
    else -> false
}

/**
 * The unit has one command for play and pause: whether to send it for [want]. [plays]: what is known now; [last]: what
 * was asked last and how long ago ([sinceMs]): the same again within three seconds would undo it.
 */
internal fun twToggles(want: Boolean, plays: Boolean?, last: Boolean?, sinceMs: Long): Boolean = when {
    last != null && sinceMs < 3000 -> last != want
    plays != null -> plays != want
    else -> last != want
}

class TopwayBt(ctx: Context, private val radio: RadioBackend) : GenericBt(ctx) {
    private val commands = TwCommands(ctx)
    private val sourceLock = Mutex()
    @Volatile private var link: TwLink? = null
    @Volatile private var told = TwTrack()
    @Volatile private var asked: Boolean? = null
    @Volatile private var askedAt = 0L
    @Volatile private var id3At = 0L
    @Volatile private var onModule = false
    private var listening = false
    private var heard = 0

    private val installed: Boolean by lazy {
        runCatching { ctx.packageManager.getApplicationInfo(TW_BT, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0 }.getOrDefault(false)
    }

    private fun now() = SystemClock.elapsedRealtime()

    /** Binder calls: off the main thread. */
    private fun module(): Boolean {
        val yes = installed && twModule(true, BtAudio.controller(ctx)?.packageName, MediaSessions.a2dpConnected(ctx))
        if (yes != onModule) { onModule = yes; SsmTrace.log("bt: topway ${if (yes) "the unit's own module" else "Android's Bluetooth"}", keep = true) }
        return yes
    }

    override suspend fun enter(byUser: Boolean): BtRoute {
        val gone = left
        // Android's session comes in its own time: only without one is the phone looked for on the module
        BtAudio.awaitSession(ctx, 500)
        if (gone != left) return BtRoute.UNIT_MODULE
        if (!withContext(Dispatchers.IO) { module() }) return super.enter(byUser)
        withContext(Dispatchers.IO) { BtAudio.logPick(ctx); attach(); listen(); ask() }
        // a restored mode asks for nothing: the unit plays on what it was playing
        if (byUser) play(gone, look = true)
        return BtRoute.UNIT_MODULE
    }

    /**
     * The phone to the speakers and playing. [look]: Bluetooth was just picked, the phone may be playing already, and
     * the one command would pause it: its seconds are watched first. The play button is pressed on what the player shows.
     */
    private suspend fun play(gone: Int, look: Boolean) {
        val since = now()
        radio.off()
        val open = takeSource()
        if (gone != left) { if (open) release(); return }
        if (!open) { openStock("its source couldn't be taken"); return }
        if (look) {
            ask()
            withTimeoutOrNull(2500) {
                while (told.atMs < since) delay(100)
                val first = now()
                while (twPlays(told, now()) != true && now() - first < 1500) delay(100)
            }
        }
        if (gone != left) return
        if (!toggle(true)) openStock("its command service didn't answer")
    }

    /** False: the command was needed and couldn't be sent. */
    private suspend fun toggle(want: Boolean): Boolean {
        val plays = twPlays(told, now())
        val go = twToggles(want, plays, asked, now() - askedAt)
        SsmTrace.log("bt: topway ${if (want) "play" else "pause"}: plays=${plays ?: "not told"} ${if (go) "sent" else "nothing to send"}", keep = true)
        if (!go) return true
        if (!commands.send(TW_PLAY_PAUSE)) return false
        AudioWatch.act("bt topway ${if (want) "play" else "pause"}")
        asked = want; askedAt = now()
        ask()
        return true
    }

    override fun press(playing: Boolean) {
        audioScope.launch(Dispatchers.IO) {
            when {
                !module() -> super@TopwayBt.press(playing)
                playing -> toggle(false)
                else -> play(left, look = false)
            }
        }
    }

    override fun send(c: Transport) {
        audioScope.launch(Dispatchers.IO) {
            if (!module()) super@TopwayBt.send(c) else when (c) {
                Transport.PLAY -> toggle(true)
                Transport.PAUSE -> toggle(false)
                Transport.NEXT -> commands.send(TW_NEXT)
                Transport.PREV -> commands.send(TW_PREV)
            }
        }
    }

    /** The phone's sound to the speakers, as the unit's own app takes it when its music opens. */
    private suspend fun takeSource(): Boolean = withContext(Dispatchers.IO) {
        sourceLock.withLock {
            val had = link
            val l = had ?: run {
                if (!TwMark.due(ctx)) { SsmTrace.log("bt: topway: the last open didn't come back, not tried", keep = true); return@withLock false }
                TwLink.open(ctx, "bt", shortArrayOf(TW_SOURCE.toShort(), TW_ACTIVITY.toShort()), 5000, {}, ::onMessage)
            }
            link = l
            if (l == null) return@withLock false
            val all = listOf(l.write(TW_ACTIVITY, TW_BT_SOURCE), l.write(TW_SOURCE, TW_HOLD, TW_BT_SOURCE), l.write(TW_SOURCE_HI, TW_HOLD, TW_BT_SOURCE))
            SsmTrace.log("bt: topway source $TW_BT_SOURCE: ${all.joinToString("; ") { it.line }}", keep = true)
            all.any { !it.failed }
        }
    }

    /** What the processor says of its source: the first few go to the log, to learn whether it took ours. */
    private fun onMessage(m: android.os.Message) {
        if (heard >= 12) return
        heard++
        SsmTrace.log("bt: topway msg what=${m.what} arg1=${m.arg1} arg2=${m.arg2}", keep = true)
    }

    private suspend fun release() = sourceLock.withLock {
        val l = link ?: return@withLock
        link = null
        l.write(TW_ACTIVITY, TW_BT_OFF)
        l.write(TW_SOURCE_HI, TW_HOLD, TW_BT_OFF)
        l.close()
        SsmTrace.log("bt: topway source given back", keep = true)
    }

    /** Another source was picked: the phone paused (it would play on for nobody) and the speakers given back. */
    override fun leave() {
        super.leave()
        if (link == null) return
        TwLink.releasing = audioScope.launch(Dispatchers.IO) {
            if (playingNow()) toggle(false)
            release()
        }
    }

    /** The unit's own Bluetooth screen: there the music starts by the unit's own means. */
    private suspend fun openStock(why: String) {
        val service = commands.send(TW_OPEN_MUSIC)
        SsmTrace.log("bt: topway: $why, the unit's own Bluetooth music opened ${if (service) "by its service" else "as an app"}", keep = true)
        if (service) return
        val i = BtAudio.lookOffMain { BtAudio.stockBtApp(ctx) } ?: return
        runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { SsmTrace.log("bt: topway: the unit's Bluetooth didn't open: $it", keep = true) }
    }

    /** Asks com.tw.bt for the song; from then on it tells by itself until its process is started again. */
    private fun ask() {
        id3At = now()
        runCatching { ctx.sendBroadcast(Intent(GET_ID3).setPackage(TW_BT)) }
    }

    @Synchronized
    private fun listen() {
        if (listening) return
        listening = true
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    SEND_ID3 -> onId3(i.extras ?: return)
                    // the module is ready for the question a little later
                    PHONE_ON -> audioScope.launch { delay(1500); ask() }
                    PHONE_OFF -> { told = TwTrack(); asked = null }
                }
            }
        }
        val f = IntentFilter().apply { addAction(SEND_ID3); addAction(PHONE_ON); addAction(PHONE_OFF) }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) ctx.applicationContext.registerReceiver(r, f, Context.RECEIVER_EXPORTED)
            else ctx.applicationContext.registerReceiver(r, f)
        }.onFailure { SsmTrace.log("bt: topway: can't listen: $it", keep = true) }
    }

    private var id3Heard = 0

    @Suppress("DEPRECATION")
    private fun onId3(x: Bundle) {
        fun str(k: String) = x.get(k)?.toString().orEmpty()
        fun num(k: String) = (x.get(k) as? Number)?.toLong() ?: str(k).trim().toLongOrNull() ?: 0L
        val t = twId3(told, str("musicTitle"), str("musicArtist"), num("musicProgress"), num("musicDuration"), now())
        if (id3Heard < 5) {
            id3Heard++
            // the song only by its length: drivers send these logs
            SsmTrace.log("bt: topway song title(${t.title.length}) artist(${t.artist.length}) ${num("musicProgress")}/${num("musicDuration")}", keep = true)
        }
        told = t
    }

    override fun read(): BtTrack {
        if (!module()) return super.read()
        listen()
        val now = now()
        // its process may have been started again: asked once more while nothing comes
        if (now - told.atMs > 10_000 && now - id3At > 30_000) ask()
        val s = sessionTrack(ctx)
        val t = told
        return BtTrack(
            title = t.title.ifEmpty { s.title }, artist = if (t.title.isEmpty()) s.artist else t.artist, art = s.art,
            playing = playingNow(), posMs = if (t.atMs > 0) t.posMs else s.posMs, totalMs = if (t.atMs > 0) t.totalMs else s.totalMs,
            session = s.session, silentUnit = true,
        )
    }

    override val noPauseForVoice get() = onModule

    override fun playingNow(): Boolean {
        if (!onModule) return super.playingNow()
        // what was just asked shows at once; the seconds confirm it or not
        asked?.let { if (now() - askedAt < 3000) return it }
        return twPlays(told, now()) ?: (asked == true)
    }

    override fun resume() { if (onModule) send(Transport.PLAY) else super.resume() }
}

/** The unit's command service (com.tw.service.xt): every command here takes no arguments and answers with nothing. */
private class TwCommands(private val ctx: Context) {
    private val lock = Mutex()
    @Volatile private var binder: IBinder? = null
    private var conn: ServiceConnection? = null

    /** True when the service took [code]. */
    suspend fun send(code: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            val b = lock.withLock { binder?.takeIf { it.isBinderAlive } ?: bound() } ?: return@withContext false
            // on its own thread: a service that hangs holds that one and not the press
            val sent = audioScope.async(Dispatchers.IO) { runCatching { transact(b, code) } }
            val r = withTimeoutOrNull(1000) { sent.await() }
            val ok = r?.getOrNull() == true
            SsmTrace.log("bt: topway command $code: ${if (r == null) "no answer" else r.fold({ if (it) "taken" else "unknown to the service" }, { it.toString() })}", keep = true)
            ok
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SsmTrace.log("bt: topway command $code: $e", keep = true)
            false
        }
    }

    private fun transact(b: IBinder, code: Int): Boolean {
        val d = Parcel.obtain(); val r = Parcel.obtain()
        try {
            d.writeInterfaceToken(DESCRIPTOR)
            if (!b.transact(code, d, r, 0)) return false
            r.readException()
            return true
        } finally { d.recycle(); r.recycle() }
    }

    /** The firmware's own service only, and only when it answers as this interface: the numbers mean nothing elsewhere. */
    private suspend fun bound(): IBinder? {
        conn?.let { c -> runCatching { ctx.unbindService(c) } }
        conn = null; binder = null
        val info = runCatching { ctx.packageManager.getPackageInfo(PACKAGE, 0) }.getOrNull()
        if (info?.applicationInfo?.let { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 } != true) {
            SsmTrace.log("bt: topway: no command service on this unit", keep = true)
            return null
        }
        val got = CompletableDeferred<IBinder?>()
        val c = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) { got.complete(service) }
            override fun onServiceDisconnected(name: ComponentName?) { binder = null }
        }
        var kept = false
        try {
            val began = ctx.bindService(Intent(BIND).setComponent(ComponentName(PACKAGE, SERVICE)), c, Context.BIND_AUTO_CREATE)
            val b = if (began) withTimeoutOrNull(2000) { got.await() } else null
            val name = b?.interfaceDescriptor
            SsmTrace.log("bt: topway command service ${info.versionName}: ${if (!began) "not bound" else name ?: "silent"}", keep = true)
            if (name != DESCRIPTOR) return null
            kept = true
            binder = b; conn = c
            return b
        } finally {
            if (!kept) runCatching { ctx.unbindService(c) }
        }
    }

    private companion object {
        const val PACKAGE = "com.tw.service.xt"
        const val SERVICE = "com.tw.service.xt.CommandService"
        const val BIND = "com.tw.service.xt.CommandService.Bind"
        const val DESCRIPTOR = "com.tw.service.xt.aidl.ITWCommandAidl"
    }
}

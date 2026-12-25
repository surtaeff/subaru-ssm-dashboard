package kg.forester.sg.service

import android.content.Context
import android.media.AudioManager
import kg.forester.sg.data.Repo
import kg.forester.sg.service.audio.AudioPlatforms
import kg.forester.sg.service.audio.BtPhone
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * «Включать музыку при запуске»: when the unit comes on (a cold start or a wake from ACC sleep) the source picked in
 * Медиа goes on by itself: the own player where it stopped, Bluetooth from the phone, the radio, or the chosen player
 * app. Asked by Ruen16 and Михаил: each start was Медиа, play, back. Nothing is done when something already plays
 * (the unit's own resume, the phone's), and the tries stop after [GIVE_UP_MS]: a phone takes 10-30 s to connect.
 */
object MusicOnStart {
    private const val FIRST_MS = 5_000L
    private const val STEP_MS = 4_000L
    const val GIVE_UP_MS = 45_000L
    /**
     * A connected phone gets this many plays at most. Kubekov's unit (DFX7LT6J, beta12 log of 2026-11-20): the phone's
     * session was there from the second try on and stayed stopped through 10 plays, one every 4 s for the whole 45 s,
     * each of them able to start the phone's player long after the driver had moved on. While no phone is connected
     * yet the play goes on every 4 s as before (a phone takes 10-30 s to connect).
     */
    const val BT_PLAYS = 3
    /**
     * An online source (Яндекс Музыка, Зайцев, internet radio) waits for a network Android has checked, this long at
     * most: at ACC on the unit's modem or the phone's hotspot comes up 10-60 s later, and the play sent before it failed
     * (ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, UnknownHost in the logs of 2026-12, «nothing plays after 45 s» 13 times).
     * No longer than 30 s: with no network at all Яндекс Музыка plays its saved tracks, at 5 s up to 1.0-beta19, and a
     * longer silence at every start is worse for them than a slow network's failed start is for the others. The
     * [GIVE_UP_MS] watch counts from the play, after this wait (in [STEP_MS] steps: the play at 5 + 32 s at most).
     */
    const val NET_GIVE_UP_MS = 30_000L
    /**
     * Starts in a row whose online source saw no checked network at all, from the first look to the end of the watch:
     * the unit has none (no modem, no hotspot), and the wait was 30 s of silence before Яндекс Музыка's saved tracks at
     * every start (5 s up to 1.0-beta19). From this many on the play goes at once again; a checked network seen in any
     * start sets the count back to 0, so a unit whose network comes in time keeps the wait.
     */
    const val NO_NET_STARTS = 2
    private const val PREFS = "music_on_start"
    private const val NO_NET_KEY = "no_net_starts"
    private var job: Job? = null

    /**
     * [sends]: the play goes now. GIVE_UP gives up the wait, not the music: up to 1.0-beta19 the play always went, and a
     * network Android never marks checked can still carry it (its check blocked, a unit whose clock is still at 01-01
     * failing the https probe), as Яндекс Музыка plays its saved tracks with none at all. NO_NET: not waited for, this
     * unit has had no network in its last [NO_NET_STARTS] starts.
     */
    enum class NetStep(val sends: Boolean) { GO(true), WAIT(false), GIVE_UP(true), NO_NET(true) }

    /**
     * For a source that is [online] only: wait for a [validated] network, up to [NET_GIVE_UP_MS] of [waitedMs]; then the
     * play goes all the same (GIVE_UP: the wait is given up, not the music). No wait on a unit whose last [noNetStarts]
     * starts saw no network at all (see [NO_NET_STARTS]).
     */
    fun netStep(online: Boolean, validated: Boolean, waitedMs: Long, noNetStarts: Int = 0): NetStep = when {
        !online || validated -> NetStep.GO
        noNetStarts >= NO_NET_STARTS -> NetStep.NO_NET
        waitedMs >= NET_GIVE_UP_MS -> NetStep.GIVE_UP
        else -> NetStep.WAIT
    }

    /**
     * The count of starts with no network after one whose source was [online] ([online] false: another source, the count
     * as it was) and that saw a checked network or not ([netSeen]).
     */
    fun noNetAfter(count: Int, online: Boolean, netSeen: Boolean): Int = when {
        !online -> count
        netSeen -> 0
        else -> minOf(count + 1, 100)
    }

    /**
     * A start sent without the wait ([NetStep.NO_NET]) that plays before any checked network came: it goes on looking at
     * the network for as long as the wait would have been ([NET_GIVE_UP_MS]), playing. Ended at the play, such a start
     * never saw the hotspot that comes 10-60 s after ACC, and two starts with no network turned the wait off for good.
     */
    fun netWatchAfterPlay(noNetStarts: Int, online: Boolean, netSeen: Boolean): Boolean =
        online && !netSeen && noNetStarts >= NO_NET_STARTS

    /** The source plays from the internet. */
    fun online(what: String, internetRadio: Boolean): Boolean = what == "yandex" || what == "zaycev" || (what == "radio" && internetRadio)

    private fun internetRadio(ctx: Context) = ctx.getSharedPreferences("radio", Context.MODE_PRIVATE).getBoolean("internet", false)

    /** A network Android has checked reaches the internet. */
    private fun networkValidated(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        if (android.os.Build.VERSION.SDK_INT < 23) return@runCatching cm.activeNetworkInfo?.isConnected == true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return@runCatching false) ?: return@runCatching false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(true)

    /**
     * Whether try number [tries] (0 = the first) sends anything: the first always; Bluetooth again until the phone
     * has had [BT_PLAYS] plays ([toPhone]: the plays sent while it was connected, by its session or the unit's word).
     */
    fun sendDue(what: String, tries: Int, toPhone: Int): Boolean = tries == 0 || (what == "bt" && toPhone < BT_PLAYS)

    /** What sounds now, for a start: the source it was asked for, or something else. [said]: for the log. */
    enum class Heard(val said: String) {
        NOTHING("nothing"),
        /** Something plays; which app Android doesn't say. */
        SOMETHING("something plays"),
        /** The phone, by the word of the unit's own module. */
        PHONE("the phone"),
        /** Another app or the radio, while the phone is silent: not our success, and left alone all the same. */
        OTHER("another app or the radio, not the phone"),
    }

    /**
     * Up to beta27 «playing» was any sound of the unit: on 8N9TN2Y8's NWD unit (2026-12-25) it was said over a phone nobody
     * had reached. Where the unit tells of its [phone], that decides for the source "bt"; elsewhere [any] sound does.
     */
    fun heard(source: String, any: Boolean, phone: BtPhone?): Heard = when {
        source != "bt" || phone == null -> if (any) Heard.SOMETHING else Heard.NOTHING
        phone.playing -> Heard.PHONE
        any -> Heard.OTHER
        else -> Heard.NOTHING
    }

    /** What to do about a start, [playing] being whether anything plays already; null = nothing (off or playing). */
    fun plan(on: Boolean, playing: Boolean, source: String, musicApp: String): String? = when {
        !on || playing -> null
        source == "apps" && musicApp.isEmpty() -> null
        source in setOf("files", "bt", "radio", "apps", "yandex", "zaycev") -> source
        else -> null
    }

    fun start(ctx: Context, scope: CoroutineScope, why: String) {
        if (!Repo.settings.musicOnStart || !kg.forester.sg.addons.Addons.isOn(kg.forester.sg.addons.AddonCatalog.MEDIA)) return
        job?.cancel()
        val app = ctx.applicationContext
        job = scope.launch {
            delay(FIRST_MS)
            var waited = FIRST_MS
            var tries = 0
            var sent = 0
            var toPhone = 0
            var last = ""
            var netWaited = 0L
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val noNet = prefs.getInt(NO_NET_KEY, 0)
            // the source is an online one, and a checked network came in this start (looked at each step)
            var onlineSource = false
            var netSeen = false
            /** How this start went, for the next ones' wait (only a start watched to its end: not one a new start cancelled). */
            fun remember() = prefs.edit().putInt(NO_NET_KEY, noNetAfter(noNet, onlineSource, netSeen)).apply()
            while (waited <= GIVE_UP_MS) {
                val s = Repo.settings
                // before the play's check: a network that came just as the music began counts for this start
                val validated = networkValidated(app)
                if (validated) netSeen = true
                val phone = if (s.musicOnStart && s.mediaSource == "bt") runCatching { AudioPlatforms.current(app).bt.phoneNow() }.getOrNull() else null
                val sounds = heard(s.mediaSource, playingNow(app), phone)
                val what = plan(s.musicOnStart, sounds != Heard.NOTHING, s.mediaSource, s.musicApp)
                if (what == null) {
                    if (tries > 0) {
                        SsmTrace.log("music on start: playing: ${sounds.said}")
                        // sent without the wait: the network looked at as long as the wait would have been (see netWatchAfterPlay)
                        if (netWatchAfterPlay(noNet, onlineSource, netSeen)) {
                            var looked = waited - FIRST_MS
                            while (!netSeen && looked < NET_GIVE_UP_MS) {
                                delay(STEP_MS); looked += STEP_MS
                                if (networkValidated(app)) netSeen = true
                            }
                        }
                        remember()
                    }
                    return@launch
                }
                last = what
                onlineSource = online(what, internetRadio(app))
                // an online source before the network: not sent to fail, waited for (the 45 s count after it)
                if (tries == 0) {
                    val step = netStep(onlineSource, validated, netWaited, noNet)
                    if (!step.sends) {
                        if (netWaited == 0L) SsmTrace.log("music on start ($why): $what waits for the network")
                        delay(STEP_MS); netWaited += STEP_MS
                        continue
                    }
                    if (step == NetStep.GIVE_UP) SsmTrace.log("music on start: no checked network after ${NET_GIVE_UP_MS / 1000} s, $what sent anyway")
                    else if (step == NetStep.NO_NET) SsmTrace.log("music on start: no network in the last $noNet starts, $what sent without the wait")
                    else if (netWaited > 0) SsmTrace.log("music on start: the network after ${netWaited / 1000} s")
                }
                // Bluetooth asks again while the phone is still connecting, and a connected phone a few times; the others
                // go once (a second play would toggle back). After that it is only watched, up to GIVE_UP_MS
                if (sendDue(what, tries, toPhone)) {
                    val there = what == "bt" && (phone?.connected ?: runCatching { BtAudio.facts(app).session }.getOrDefault(false))
                    SsmTrace.log("music on start ($why): $what, try ${tries + 1}")
                    val went = runCatching { go(app, what) }.onFailure { SsmTrace.log("music on start: $it") }.getOrDefault(true)
                    // nothing sent (no phone yet, a call, the radio on): not one of the phone's few plays
                    if (went) { sent++; if (there) toPhone++ }
                }
                tries++
                delay(STEP_MS); waited += STEP_MS
            }
            SsmTrace.log("music on start: nothing plays after ${GIVE_UP_MS / 1000} s, $sent sent" + if (last == "bt") ", ${btWhy(app)}" else "")
            remember()
        }
    }

    private fun playingNow(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        // the tuner plays past Android's audio: being the unit's source counts too (FYT's app, NWD's source)
        return am.isMusicActive || Fyt.music.value.playing || Fyt.appId.value == 1 || LocalMusic.state.value.playing ||
            runCatching { AudioPlatforms.current(ctx).radio.playsNow == true }.getOrDefault(false)
    }

    /** What the phone's session, or the unit's own module, said at the end, for the log. */
    private suspend fun btWhy(ctx: Context): String = runCatching {
        AudioPlatforms.current(ctx).bt.phoneNow()?.let { return@runCatching "the unit's phone: connected ${it.connected}, heard ${it.playing}" }
        val f = BtAudio.facts(ctx)
        "bt session ${f.session}, playing ${f.playing}, heard ${f.heard}"
    }.getOrDefault("bt facts unavailable")

    /**
     * The own player (ExoPlayer) only on the main thread: the service's scope runs on a worker, and beta11 failed with
     * «Player is accessed on the wrong thread» on a Yandex start (BK7Y68V2, 2026-11-18).
     */
    private suspend fun onPlayer(block: suspend () -> Unit) = withContext(Dispatchers.Main) { block() }

    /** The folders are looked at here, on the worker (a stick still mounting after the wake); only the player on Main. */
    private suspend fun resumeFiles(ctx: Context) {
        val last = LocalMusic.lastFolder(ctx)
        onPlayer { LocalMusic.resume(ctx, last) }
    }

    /** False only when the source itself says that nothing was sent. */
    private suspend fun go(ctx: Context, what: String): Boolean {
        val audio = AudioPlatforms.current(ctx)
        when (what) {
            "files" -> resumeFiles(ctx)
            "yandex" -> onPlayer { kg.forester.sg.service.yandex.YaMusic.resume(ctx) }
            "zaycev" -> onPlayer { kg.forester.sg.service.zaycev.ZaycevMusic.resume(ctx) }
            "bt" -> return audio.bt.start()
            "radio" -> {
                val internet = internetRadio(ctx)
                // the internet station plays from the own player's queue (kept while the unit only slept)
                if (internet) resumeFiles(ctx) else audio.radio.on()
            }
            "apps" -> {
                val pkg = Repo.settings.musicApp
                if (pkg == "fyt") { if (!Fyt.music.value.playing) Fyt.playPause() }
                else MediaSessions.controllerOf(ctx, pkg)?.transportControls?.play()
                    // no session yet: the media key reaches the player the system last played through
                    ?: mediaPlayKey(ctx)
            }
        }
        return true
    }

    private fun mediaPlayKey(ctx: Context) {
        AudioWatch.act("media key play (music on start)")
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY))
        am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY))
    }
}

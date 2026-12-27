package kg.forester.sg.service.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import kg.forester.sg.service.AudioWatch
import kg.forester.sg.service.BtAudio
import kg.forester.sg.service.CallGuard
import kg.forester.sg.service.MediaSessions
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/*
 * The phone's music on NWD units, whose Bluetooth is a module of its own: Android sees no phone and no session, and up to
 * beta27 every button became a media key, which started whichever player had run last and never reached the phone
 * (8N9TN2Y8, 2026-12-25). EXPERIMENTAL, never run on a unit by us. The names and numbers are those that open projects for
 * these units agree on, each read from the unit's own apps: StradaOS (a driver confirmed the buttons), LauncherAndroid
 * (likewise), calm-launcher (its author's K2501), celta-launcher (a K2401), gdm-launcher, RoadOS, CarConnect; the sound's way
 * through the unit also CleanLauncher, litedash, radio-plus-open, ModernizeHU:
 *  - com.bt.bc03 is a service with the interface com.bt.BTFeature. 23 with a number steers the phone (0 is a toggle and
 *    sent last, after a reading that said "stopped"), 24 says whether it plays, 36 and 37 whether it is connected, 59 whether
 *    its sound is muted, 39 lets it be heard. Its neighbours switch Bluetooth off (2), hang up (5), delete a paired phone
 *    (32), reset the module (61): only the numbers below are ever used.
 *  - it tells the song by a broadcast, and tells it again when asked (60). It says no position: none is shown.
 *  - the speakers get the phone's music with the unit's source 0 ([NwdKernel]), the same as Android's.
 */
internal const val NWD_BT = "com.bt.bc03"
internal const val NWD_BT_CONTROL = 23
internal const val NWD_BT_PLAYS = 24
internal const val NWD_BT_A2DP = 36
internal const val NWD_BT_AVRCP = 37
internal const val NWD_BT_SET_MUTE = 39
internal const val NWD_BT_CALL = 52
internal const val NWD_BT_MUTED = 59
internal const val NWD_BT_ASK_SONG = 60
/** The numbers of [NWD_BT_CONTROL]. */
internal const val NWD_TOGGLE = 0
internal const val NWD_PAUSE = 1
internal const val NWD_NEXT = 2
internal const val NWD_PREV = 3
internal const val NWD_PLAY = 4
/** The bit of nwd_arm_volume_type that lets the phone's music through; clear after the ignition was off (calm-launcher). */
internal const val NWD_ARM_BT = 4
private const val NWD_APP_BT_MUSIC = 15
private const val NWD_MEDIA_PLAY = "com.nwd.ACTION_MEDIA_PLAY"
private const val NWD_A2DP_UNMUTE = "com.bt.ACTION_A2DP_UNMUTE"
/** The unit's own screen of the phone's music. */
private const val NWD_BT_PLAYER = "com.nwd.bt.music"

/** How often the module is asked whether the phone is connected; how long what was asked for is shown before the unit's word. */
private const val PHONE_MS = 5000L
private const val HOPE_MS = 2500L
private const val NOTE_MS = 4000L

private const val BT_SONG = "com.bt.ACTION_AVRCP_MUSIC_ID3"
private const val BT_PLAY = "com.bt.ACTION_BT_MUSIC_PLAY"
private const val BT_PAUSE = "com.bt.ACTION_BT_MUSIC_PAUSE"
private const val BT_A2DP_ON = "com.bt.ACTION_A2DP_ESTABLISHED"
private const val BT_A2DP_OFF = "com.bt.ACTION_A2DP_RELEASE"
private const val BT_AVRCP_ON = "com.bt.ACTION_AVRCP_ESTABLISHED"
private const val BT_AVRCP_OFF = "com.bt.ACTION_AVRCP_RELEASE"
private const val BT_CONNECTION = "com.bt.ACTION_BT_CONNECTION_CHANGE"
/** Calls: only for the log, to learn what the unit tells; whether one is on is asked of [CallGuard.unitCallOn]. */
private val BT_CALLS = listOf("com.bt.ACTION_BT_INCOMING_CALL", "com.bt.ACTION_BT_OUTGOING_CALL", "com.bt.ACTION_BT_BEGIN_CALL_ONLINE", "com.bt.ACTION_BT_END_CALL")

/** The phone is on the unit's own module: Android has neither a session of its own for it nor a phone. */
internal fun nwdModule(installed: Boolean, sessionPkg: String?, androidPhone: Boolean): Boolean =
    installed && (sessionPkg == NWD_BT || sessionPkg?.startsWith("com.nwd.") == true || sessionPkg == null && !androidPhone)

/** The module's and the unit's state at one moment; null: not told. */
internal data class NwdFacts(
    val a2dp: Boolean? = null, val avrcp: Boolean? = null, val playing: Boolean? = null, val muted: Boolean? = null,
    val source: Int? = null, val arm: Int? = null, val call: Boolean = false,
    /** Android's music stream carries sound: the phone's or anyone's. */
    val sounds: Boolean = false,
)

/** The phone plays and the speakers have it, as far as the unit tells. */
internal fun nwdHeard(f: NwdFacts): Boolean = f.playing == true && f.muted != true && (f.source == null || f.source == NWD_ANDROID)

/**
 * The phone's sound is held back on its way. The bit is believed only while nothing sounds: it is known from a K2501, and
 * on another board it may mean something else.
 */
internal fun nwdHeldBack(f: NwdFacts): Boolean = f.muted == true || f.arm != null && f.arm and NWD_ARM_BT == 0 && !f.sounds

/**
 * What the unit plays itself may be in the speakers: the radio or another source of its own, or the phone's music (its bit,
 * see [NWD_ARM_BT]). NWD's audio service takes the speakers from them for any sound of an app: on 8N9TN2Y8 (logs of
 * 2026-12-26 and 27) the phone's music was muted after five clicks of six and after the one phrase, and the radio's source
 * went from 4 to 0 within a second of a click. The driver heard it as the radio going off with every change of page.
 */
internal fun nwdOwnPlays(source: Int?, arm: Int?): Boolean =
    source != null && source != NWD_ANDROID || arm != null && arm and NWD_ARM_BT != 0

/** Who asks for the phone's music, which decides how far the tries go. */
internal enum class NwdWhy {
    /** The play button. */
    PRESS,
    /** Bluetooth was picked in Media or by voice. */
    PICK,
    /** «Включать музыку при запуске»: nobody is at the button, it repeats by itself. */
    START,
    /** It played before a phrase of ours and doesn't any more. */
    VOICE,
}

/** Why nothing is sent. */
internal enum class NwdNo(val said: String) {
    NO_SERVICE("this unit's Bluetooth can't be steered from here"),
    NOT_TOLD("the module doesn't answer"),
    CALL("a call is on"),
    NO_PHONE("no phone connected"),
    OTHER_SOURCE("the speakers have another source"),
}

/** The one rule for when nothing at all is sent; null: go on. */
internal fun nwdNo(link: UnitLink, f: NwdFacts, why: NwdWhy): NwdNo? = when {
    link == UnitLink.MISSING || link == UnitLink.DIFFERENT -> NwdNo.NO_SERVICE
    link != UnitLink.BOUND || f.a2dp == null || f.playing == null -> NwdNo.NOT_TOLD
    f.call -> NwdNo.CALL
    !f.a2dp -> NwdNo.NO_PHONE
    f.source == NWD_ANDROID -> null
    // the radio gives way to the driver's own press only; a source that isn't told is no reason to refuse that press
    (f.source == NWD_RADIO || f.source == null) && (why == NwdWhy.PRESS || why == NwdWhy.PICK) -> null
    else -> NwdNo.OTHER_SOURCE
}

/** Pause, next and previous: the same, and never while the radio has the speakers. */
internal fun nwdKeyNo(link: UnitLink, f: NwdFacts): NwdNo? =
    nwdNo(link, f, NwdWhy.PRESS) ?: NwdNo.OTHER_SOURCE.takeIf { f.source == NWD_RADIO }

internal enum class NwdStep {
    /** The speakers from the radio to Android's sound, which the phone's shares. */
    SOURCE_ANDROID,
    /** The unit told that the phone's music comes, as its own widget does. */
    MEDIA_PLAY,
    /** The module's own mute off; it is never put on here. */
    UNMUTE,
    /** The phone's play; it can't stop one that plays. */
    FORCE_PLAY,
    /** The number drivers confirmed, but a toggle: only right after a reading that said "stopped". */
    TOGGLE,
    /** The amplifier's mute that the radio leaves behind, taken off as the unit's own app does it. */
    APP_IN,
    /** The unit's own player: there the music starts by the unit's own means. */
    OPEN_PLAYER,
}

/** What to send for play when [nwdNo] has nothing against it, the least first; empty: it plays and is heard. */
internal fun nwdPlayPlan(f: NwdFacts): List<NwdStep> {
    val fromRadio = f.source == NWD_RADIO
    return listOfNotNull(
        NwdStep.SOURCE_ANDROID.takeIf { fromRadio },
        NwdStep.MEDIA_PLAY.takeIf { fromRadio || nwdHeldBack(f) },
        NwdStep.UNMUTE.takeIf { fromRadio || nwdHeldBack(f) },
        NwdStep.FORCE_PLAY.takeIf { fromRadio || f.playing != true },
    )
}

/**
 * What more to do when look number [tries] (1..3, 2.5 s apart) after the play still finds no music; [appIn]: [NwdStep.APP_IN] was
 * tried. Empty: it plays, or nothing more is worth trying.
 */
internal fun nwdRetry(f: NwdFacts, tries: Int, why: NwdWhy, appIn: Boolean): List<NwdStep> = when {
    why == NwdWhy.START || f.a2dp != true || f.call || f.playing == null || f.source != null && f.source != NWD_ANDROID -> emptyList()
    !f.playing -> when {
        tries <= 1 -> listOf(NwdStep.FORCE_PLAY)
        why != NwdWhy.PRESS -> emptyList()
        tries == 2 -> listOf(NwdStep.TOGGLE)
        else -> listOf(NwdStep.OPEN_PLAYER)
    }
    !nwdHeldBack(f) -> emptyList()
    !appIn && why != NwdWhy.VOICE -> listOf(NwdStep.APP_IN)
    why == NwdWhy.PRESS && appIn -> listOf(NwdStep.OPEN_PLAYER)
    else -> emptyList()
}

/**
 * Whether the button, pressed on what the player showed ([shown]), asks for music: also when the phone runs and nothing is
 * let through, where a pause would only stop the phone; not twice within 20 s, or it could never be paused.
 */
internal fun nwdPressPlays(shown: Boolean, f: NwdFacts, sinceWakeMs: Long): Boolean =
    !shown || f.playing == true && nwdHeldBack(f) && sinceWakeMs > 20_000

/** The number for [c]: the explicit one, never the toggle. */
internal fun nwdCode(c: Transport): Int = when (c) {
    Transport.PLAY -> NWD_PLAY
    Transport.PAUSE -> NWD_PAUSE
    Transport.NEXT -> NWD_NEXT
    Transport.PREV -> NWD_PREV
}

internal data class NwdSong(val title: String = "", val artist: String = "")

/** [was] after one song broadcast: "Not Provided" is no name; an iPhone sends "Title •…" after the title, the same song. */
internal fun nwdSong(was: NwdSong, title: String?, artist: String?): NwdSong {
    fun name(s: String?) = s.orEmpty().trim().takeUnless { it.equals("Not Provided", ignoreCase = true) }.orEmpty()
    val t = name(title)
    if (was.title.isNotEmpty() && t.startsWith(was.title + " •")) return was
    return NwdSong(t, name(artist))
}

/** The song is asked for again: while there is no title, every 10 s. */
internal fun nwdAskSong(titleBlank: Boolean, sinceMs: Long): Boolean = titleBlank && sinceMs >= 10_000

/** What the driver is told of a refused press; the other reasons are on the screen already. */
internal fun nwdNote(no: NwdNo): BtNote? = when (no) {
    NwdNo.CALL -> BtNote.CALL
    NwdNo.OTHER_SOURCE -> BtNote.OTHER_SOURCE
    else -> null
}

/** What the player shows. [hoped]: what was just asked for, until the unit has had time to say; [note]: why a press did nothing. */
internal fun nwdTrack(link: UnitLink, f: NwdFacts, song: NwdSong, hoped: Boolean?, note: BtNote? = null): BtTrack = BtTrack(
    title = song.title, artist = song.artist, playing = hoped ?: nwdHeard(f), silentUnit = true,
    phone = if (link == UnitLink.BOUND) f.a2dp else null,
    // bound and still without a word: its buttons do nothing now either
    noControl = link == UnitLink.MISSING || link == UnitLink.DIFFERENT || link == UnitLink.SILENT || link == UnitLink.BOUND && f.a2dp == null,
    note = note,
)

/** A song's word for the log, which drivers send: only that it is there and how long. */
internal fun nwdWord(s: String): String = if (s.isBlank()) "blank" else "present, ${s.length} chars"

class NwdBt(ctx: Context, private val radio: RadioBackend) : GenericBt(ctx) {
    private val service = UnitService(ctx, "bt: nwd", NWD_BT, "com.bt.bc03.BTService", "com.bt.ACTION_START_SERVICE", "com.bt.BTFeature") { unlisten() }
    @Volatile private var onModule: Boolean? = null
    @Volatile private var last = NwdFacts()
    @Volatile private var lastAt = 0L
    @Volatile private var a2dp: Boolean? = null
    @Volatile private var avrcp: Boolean? = null
    @Volatile private var phoneAt = 0L
    @Volatile private var song = NwdSong()
    @Volatile private var songAskedAt = 0L
    /** What was just asked of the phone and when: shown until the unit has had time to say. */
    @Volatile private var asked: Boolean? = null
    @Volatile private var askedAt = 0L
    @Volatile private var pressedAt = 0L
    /** Why the last press did nothing, and when. */
    @Volatile private var note: BtNote? = null
    @Volatile private var notedAt = 0L
    /** When the sound's way was last opened ([NwdStep.MEDIA_PLAY], [NwdStep.APP_IN]); 0 never. */
    @Volatile private var wokeAt = 0L
    /** The driver took this sound in this run: leaving it pauses the phone. */
    @Volatile private var picked = false
    /** The latest order: one still under way gives way to it. */
    private val runs = AtomicInteger()
    private var receiver: BroadcastReceiver? = null
    /** Something was told: looked at now and not at the next second. */
    private val news = Channel<Unit>(Channel.CONFLATED)

    /** The unit has the module at all (a system app); without it the phone is Android's, as on any unit. */
    private val installed: Boolean by lazy {
        runCatching { ctx.packageManager.getApplicationInfo(NWD_BT, 0).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 }.getOrDefault(false)
    }

    /**
     * The module says no phone, and Android's own Bluetooth can't be seen (no permission for it on Android 12+): the phone
     * may well be there, so the order goes the plain way, as before the module was known.
     */
    private fun maybeAndroids(no: NwdNo) = no == NwdNo.NO_PHONE && !MediaSessions.a2dpKnown(ctx)

    private fun now() = SystemClock.elapsedRealtime()
    private fun log(s: String) = SsmTrace.log("bt: nwd: $s", keep = true)

    /** Binder calls: off the main thread. */
    private fun module(): Boolean {
        val yes = installed && nwdModule(true, BtAudio.controller(ctx)?.packageName, MediaSessions.a2dpConnected(ctx))
        if (yes != onModule) { onModule = yes; log(if (yes) "the unit's own module" else "Android's Bluetooth") }
        return yes
    }

    private suspend fun flag(code: Int): Boolean? = service.ask(code) { if (it.dataAvail() < 4) null else it.readInt() != 0 }

    /** The state now. [full]: also whether the phone is connected, else that is asked every [PHONE_MS]. */
    private suspend fun look(full: Boolean): NwdFacts {
        if (full || phoneAt == 0L || now() - phoneAt >= PHONE_MS) {
            a2dp = flag(NWD_BT_A2DP); avrcp = flag(NWD_BT_AVRCP); phoneAt = now()
            if (a2dp == false) song = NwdSong()
        }
        val f = NwdFacts(a2dp, avrcp, flag(NWD_BT_PLAYS), flag(NWD_BT_MUTED), NwdKernel.source(ctx), NwdKernel.arm(ctx),
            BtAudio.callOn(ctx) || CallGuard.unitCallOn(ctx), NwdKernel.musicActive(ctx))
        if (service.bound) listen()
        last = f
        lastAt = now()
        firstWords(f)
        sourceSeen(f.source)
        return f
    }

    private fun NwdFacts.line() = "phone ${a2dp ?: "?"}/${avrcp ?: "?"} plays ${playing ?: "?"} muted ${muted ?: "?"} source ${source ?: "-"} " +
        "arm ${arm ?: "-"} music active $sounds${if (call) " in a call" else ""}"

    override val track: StateFlow<BtTrack> = flow {
        while (true) {
            val t = try { shown() } catch (e: CancellationException) { throw e } catch (e: Exception) { BtTrack(silentUnit = true, noControl = true) }
            emit(t)
            // a few broadcasts come in a row
            withTimeoutOrNull(1000) { news.receive(); delay(150) }
        }
    }.flowOn(Dispatchers.IO).stateIn(audioScope, SharingStarted.WhileSubscribed(), BtTrack())

    private suspend fun shown(): BtTrack {
        if (!module()) return read()
        val f = look(full = false)
        if (f.a2dp == true && nwdAskSong(song.title.isEmpty(), now() - songAskedAt)) askSong()
        return nwdTrack(service.link, f, song, asked?.takeIf { now() - askedAt < HOPE_MS }, note?.takeIf { now() - notedAt < NOTE_MS })
    }

    override suspend fun enter(byUser: Boolean): BtRoute {
        val gone = left
        // Android's session comes in its own time: only without one is the phone looked for on the module
        BtAudio.awaitSession(ctx, 500)
        if (gone != left) return BtRoute.UNIT_MODULE
        if (!withContext(Dispatchers.IO) { module() }) return super.enter(byUser)
        withContext(Dispatchers.IO) {
            BtAudio.logPick(ctx)
            attach()
            // a restored mode asks for nothing and changes nothing: the player's own looks tell what is on
            if (byUser && gone == left) { picked = true; play(NwdWhy.PICK) }
        }
        return BtRoute.UNIT_MODULE
    }

    override suspend fun start(): Boolean {
        BtAudio.awaitSession(ctx, 500)
        if (!withContext(Dispatchers.IO) { module() }) return super.start()
        return withContext(Dispatchers.IO) {
            BtAudio.logPick(ctx)
            attach()
            play(NwdWhy.START).also { if (it) picked = true }
        }
    }

    override suspend fun phoneNow(): BtPhone? = withContext(Dispatchers.IO) {
        if (!module()) null else look(full = true).let { f -> if (f.a2dp == null || f.playing == null) null else BtPhone(f.a2dp, nwdHeard(f)) }
    }

    /** True when something was sent. */
    private suspend fun play(why: NwdWhy): Boolean {
        val mine = runs.incrementAndGet()
        val gone = left
        fun stale() = mine != runs.get() || gone != left
        val screen = AudioWatch.screen
        val f = look(full = true)
        val no = nwdNo(service.link, f, why)
        if (no != null) {
            refuse("play", why, no, f)
            if (why != NwdWhy.START && maybeAndroids(no)) { super.send(Transport.PLAY); return true }
            if (why == NwdWhy.PRESS) noted(no)
            if (why == NwdWhy.PRESS && (no == NwdNo.NO_SERVICE || no == NwdNo.NOT_TOLD)) openPlayer(no.said)
            return false
        }
        if (stale()) return false
        val plan = nwdPlayPlan(f)
        log("play ($why): ${f.line()}: ${if (plan.isEmpty()) "plays, nothing to send" else plan.joinToString()}")
        if (plan.isEmpty()) return false
        if (!carry(plan, ::stale)) {
            log("the source stayed on the radio, nothing more sent")
            asked = null
            if (why == NwdWhy.PRESS) openPlayer("its source couldn't be changed")
            return false
        }
        if (!stale()) audioScope.launch(Dispatchers.IO) { follow(why, screen, NwdStep.UNMUTE in plan || NwdStep.SOURCE_ANDROID in plan, ::stale) }
        return true
    }

    /** Looks at what the play brought and goes on by [nwdRetry]. [opened]: we changed the source or took a mute off. */
    private suspend fun follow(why: NwdWhy, screen: String, opened: Boolean, stale: () -> Boolean) {
        var appIn = false
        for (tries in 1..3) {
            delay(500)
            log("0.5 s after: ${look(full = false).line()}")
            delay(2000)
            val f = look(full = true)
            log("2.5 s after: ${f.line()}${if (opened) ", the source or the mute was changed by us" else ""}")
            if (stale()) return
            val more = nwdRetry(f, tries, why, appIn)
            if (more.isEmpty()) return
            log("still no music ($why, look $tries): ${more.joinToString()}")
            if (NwdStep.OPEN_PLAYER in more) {
                asked = null
                // the driver may be on the map by now: no screen is thrown over it
                if (AudioWatch.screen == screen) openPlayer("the phone doesn't play") else log("the screen has changed, its player not opened")
                return
            }
            if (NwdStep.APP_IN in more) appIn = true
            carry(more, stale)
        }
    }

    /** False when the source couldn't be taken from the radio: nothing after that is sent. */
    private suspend fun carry(steps: List<NwdStep>, stale: () -> Boolean): Boolean {
        for (s in steps) {
            if (stale()) return true
            when (s) {
                NwdStep.SOURCE_ANDROID -> {
                    radio.off()
                    if (!NwdKernel.request(ctx, radio = false, why = "Bluetooth")) return false
                }
                NwdStep.MEDIA_PLAY -> {
                    wokeAt = now()
                    tell(Intent(NWD_MEDIA_PLAY).putExtra(NWD_EXTRA_APP, NWD_APP_BT_MUSIC))
                    delay(200)
                }
                NwdStep.UNMUTE -> {
                    val ok = service.ask(NWD_BT_SET_MUTE, { it.writeInt(0) }) { true } == true
                    log("mute off: ${if (ok) "taken" else "no answer"}")
                }
                NwdStep.FORCE_PLAY -> command(NWD_PLAY, true)
                NwdStep.TOGGLE -> command(NWD_TOGGLE, true)
                // the pair belongs together: the first alone leaves the amplifier silent
                NwdStep.APP_IN -> withContext(NonCancellable) {
                    wokeAt = now()
                    tell(Intent(NWD_APP_IN_OUT).putExtra(NWD_EXTRA_APP, NWD_APP_BT_MUSIC).putExtra("extra_app_operation", 1).putExtra("extra_app_event", 0))
                    delay(500)
                    tell(Intent(NWD_A2DP_UNMUTE))
                }
                NwdStep.OPEN_PLAYER -> {}
            }
        }
        return true
    }

    private fun tell(i: Intent) {
        runCatching { ctx.sendBroadcast(i.addFlags(Intent.FLAG_RECEIVER_FOREGROUND)) }
            .onSuccess { log("told ${i.action?.substringAfterLast('.')}") }.onFailure { log("${i.action}: $it") }
    }

    /** One number to the phone; [want]: what it should do then, null when that doesn't change. */
    private suspend fun command(n: Int, want: Boolean?) {
        AudioWatch.act("bt nwd command $n")
        if (want != null) { asked = want; askedAt = now() }
        val ok = service.ask(NWD_BT_CONTROL, { it.writeInt(n) }) { if (it.dataAvail() < 4) null else it.readInt() != 0 }
        log("command $n: ${when (ok) { true -> "taken"; false -> "refused"; null -> "no answer" }}")
        news.trySend(Unit)
    }

    private var refused = ""

    /** Once per reason: a start asks every few seconds, a screen's button is pressed again. */
    private fun refuse(what: String, why: NwdWhy, no: NwdNo, f: NwdFacts) {
        val s = "$what ($why) not sent, ${no.said}: ${f.line()}"
        if (s != refused) log(s)
        refused = s
    }

    private fun noted(no: NwdNo) {
        note = nwdNote(no)
        notedAt = now()
        news.trySend(Unit)
    }

    private suspend fun key(c: Transport) {
        val f = look(full = true)
        val no = nwdKeyNo(service.link, f)
        if (no != null) {
            refuse(c.name.lowercase(), NwdWhy.PRESS, no, f)
            if (maybeAndroids(no)) super.send(c) else noted(no)
            return
        }
        if (c == Transport.PAUSE) runs.incrementAndGet()
        command(nwdCode(c), if (c == Transport.PAUSE) false else null)
        delay(700)
        log("${c.name.lowercase()}: 0.7 s after: ${look(full = false).line()}")
        if (c != Transport.PAUSE) askSong()
    }

    override fun press(playing: Boolean) {
        audioScope.launch(Dispatchers.IO) {
            if (!module()) { super@NwdBt.press(playing); return@launch }
            // one tap felt twice
            if (now() - pressedAt < 300) return@launch
            pressedAt = now()
            picked = true
            val since = if (wokeAt == 0L) Long.MAX_VALUE else now() - wokeAt
            if (nwdPressPlays(playing, look(full = false), since)) play(NwdWhy.PRESS) else key(Transport.PAUSE)
        }
    }

    override fun send(c: Transport) {
        audioScope.launch(Dispatchers.IO) {
            when {
                !module() -> super@NwdBt.send(c)
                c == Transport.PLAY -> play(NwdWhy.PICK)
                else -> key(c)
            }
        }
    }

    /** Another source was picked: the phone would play on for nobody. The unit's source stays as it is, it is Android's too. */
    override fun leave() {
        super.leave()
        val was = picked
        picked = false
        asked = null
        if (!was || onModule != true || !service.bound) return
        NwdKernel.leaving = audioScope.launch(Dispatchers.IO) {
            val f = look(full = false)
            if (f.playing == true && nwdKeyNo(service.link, f) == null) command(NWD_PAUSE, null)
        }
    }

    private suspend fun openPlayer(why: String) {
        val i = runCatching { ctx.packageManager.getLaunchIntentForPackage(NWD_BT_PLAYER) }.getOrNull()
            ?: BtAudio.lookOffMain { BtAudio.stockBtApp(ctx) }
        val ok = i != null && runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        log("$why: the unit's own player ${if (ok) "opened" else if (i == null) "not found" else "didn't open"}")
    }

    // --- the song and what the module tells ------------------------------------------------------------

    private suspend fun askSong() {
        songAskedAt = now()
        service.ask(NWD_BT_ASK_SONG) { true }
    }

    @Synchronized
    private fun listen() {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { runCatching { told(i) } }
        }
        receiver = r
        val f = IntentFilter().apply {
            (listOf(BT_SONG, BT_PLAY, BT_PAUSE, BT_A2DP_ON, BT_A2DP_OFF, BT_AVRCP_ON, BT_AVRCP_OFF, BT_CONNECTION) + BT_CALLS).forEach { addAction(it) }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else ctx.registerReceiver(r, f)
        }.onFailure { log("can't listen: $it") }
        // the song that was on before we listened
        songAskedAt = 0L
    }

    @Synchronized
    private fun unlisten() {
        receiver?.let { r -> runCatching { ctx.unregisterReceiver(r) } }
        receiver = null
        // nobody tells of a change any more: read anew next time
        phoneAt = 0L
        song = NwdSong()
    }

    private var broadcasts = 0
    private var songs = 0

    private fun told(i: Intent) {
        val x = i.extras
        if (broadcasts < 20) {
            broadcasts++
            // the names only: the values are the driver's song, phone and contacts
            log("told ${i.action?.substringAfterLast('.')}: ${x?.keySet()?.sorted()?.joinToString().orEmpty().ifEmpty { "no extras" }}")
        }
        when (i.action) {
            BT_SONG -> {
                val s = nwdSong(song, x?.getString("extra_avrcp_id3_title"), x?.getString("extra_avrcp_id3_artist"))
                if (s != song && songs < 12) { songs++; log("song: title ${nwdWord(s.title)}; artist ${nwdWord(s.artist)}") }
                song = s
            }
            BT_A2DP_ON, BT_AVRCP_ON, BT_CONNECTION -> {
                phoneAt = 0L
                // the phone is ready for the question a little later
                audioScope.launch(Dispatchers.IO) { delay(1500); askSong() }
            }
            BT_A2DP_OFF, BT_AVRCP_OFF -> { phoneAt = 0L; song = NwdSong(); asked = null }
        }
        news.trySend(Unit)
    }

    // --- for the next log ------------------------------------------------------------------------------

    @Volatile private var wordsSaid = false

    /** Once a run: who the unit is and its first answers. */
    private suspend fun firstWords(f: NwdFacts) {
        if (wordsSaid || !service.bound) return
        wordsSaid = true
        fun version(p: String) = runCatching { ctx.packageManager.getPackageInfo(p, 0).versionName }.getOrNull() ?: "none"
        val call = service.ask(NWD_BT_CALL) { if (it.dataAvail() < 4) null else it.readInt() }
        log("first answers: $NWD_BT ${version(NWD_BT)}, $NWD_BT_PLAYER ${version(NWD_BT_PLAYER)}, $NWD_KERNEL ${version(NWD_KERNEL)}; " +
            "${f.line()}; call state $call; ${NwdKernel.state(ctx)}")
    }

    @Volatile private var sourceWas: Int? = null
    private var sources = 0

    private fun sourceSeen(s: Int?) {
        if (s == sourceWas) return
        val was = sourceWas
        sourceWas = s
        if (was != null && sources++ < 30) log("source $was -> ${s ?: "-"}; before: ${AudioWatch.recent()}")
    }

    // --- our own voice and clicks ----------------------------------------------------------------------

    /** A short pause wouldn't come back by itself: only ducking. */
    override val noPauseForVoice get() = onModule == true

    /** Its answers come over binder: [resume] is called off the main thread. */
    override val offMain get() = true

    override val yieldsToSounds get() = true

    override fun ownPlays() = nwdOwnPlays(NwdKernel.source(ctx), NwdKernel.arm(ctx))

    override fun playingNow(): Boolean {
        val fresh = { nwdHeard(last) && now() - lastAt < 3000 }
        if (Looper.myLooper() == Looper.getMainLooper()) return if (onModule == true) fresh() else super.playingNow()
        return runCatching {
            runBlocking {
                // on a coroutine of its own: a first bind that takes longer goes on for the next question
                val a = audioScope.async(Dispatchers.IO) { if (module()) nwdHeard(look(full = false)) else super@NwdBt.playingNow() }
                withTimeoutOrNull(700) { a.await() }
            }
        }.getOrNull() ?: fresh()
    }

    override fun resume() {
        audioScope.launch(Dispatchers.IO) { if (module()) play(NwdWhy.VOICE) else super@NwdBt.resume() }
    }

    private val watched = HashMap<String, Int>()

    /**
     * NWD's audio service is said to mute and pause the phone's music on any sound of an app that isn't the unit's
     * (calm-launcher). Whether ours do that: the state before and 2 s after the first few of each kind, only while it plays.
     */
    override fun ourSound(what: String) {
        if (onModule != true || !service.bound) return
        synchronized(watched) { if ((watched[what] ?: 0) >= 3) return }
        val before = last.takeIf { now() - lastAt < 1500 }
        audioScope.launch(Dispatchers.IO) {
            val was = before ?: look(full = false)
            if (was.playing != true) return@launch
            synchronized(watched) { val n = watched[what] ?: 0; if (n >= 3) return@launch; watched[what] = n + 1 }
            delay(2000)
            log("our $what: before: ${was.line()}; 2 s after: ${look(full = false).line()}")
        }
    }

    /** The app stops: the phone plays on as it does, the service and the receiver are let go. */
    fun stop() {
        runs.incrementAndGet()
        picked = false
        service.close()
    }
}

package kg.forester.sg.service.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Message
import kg.forester.sg.service.RadioState
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/*
 * Topway's TWUtil (TS7, TS10, TS18 and others), EXPERIMENTAL and never run on a unit by us. The numbers are those that
 * open radio apps and launchers for these units use and agree on: Radio-MST768 (dipcore), CarRadio (ivvlev), litedash
 * (TS18 among its users' units), Dashwheel (read from a TS10's com.tw.radio), car-launcher (rriley, checked on a T13):
 *  - the tuner speaks on 1025: arg1 is the field (1 the band, 2 the frequency with the station's name in obj, 4 the
 *    preset), arg2 its value. 1026 is the list of its presets, not what plays; 1028 brings the RDS name in obj.
 *  - it speaks only when something changes, or when asked: (1025, 255). Up to 1.0-beta24 we waited for a frequency on
 *    1026 and never asked, so a unit whose TWUtil opened still ended in «Радио магнитолы не ответило».
 *  - (1025, 1, 0) seeks up and (1025, 1, 1) down; (1025, 5, band) picks the band; (1026, 255, f) tunes.
 *  - never (1025, 0, …) or (1025, 3, …): the autoscan, it writes over the driver's presets.
 * The channels are opened only when the driver picks the radio (a crash in the open leaves the mark of [TwMark]), kept
 * while it plays and closed again by [TopwayRadio.off]. [caps] stays empty until the tuner has told its frequency: a
 * unit that says nothing gets its own radio app instead ([StockRadio]), with [TopwayRadio.lastTry] in the log.
 */
internal const val TW_TUNER = 1025
internal const val TW_PRESETS = 1026
internal const val TW_RDS = 1028
internal const val TW_SOURCE = 769
private const val TW_SOURCE_HI = 40465
/** Which of the unit's apps is on, as the stock ones tell it when they open (1 the radio) and close (with 0x80). */
private const val TW_ACTIVITY = 40448
private const val TW_ASK = 255
private const val TW_HOLD = 192
private const val TW_RADIO = 1
private const val TW_RADIO_OFF = 0x80 or TW_RADIO
private const val TW_CLASS = "android.tw.john.TWUtil"
/** Only what is read here: a long list has taken apps down in there. */
private val TW_LISTENED = intArrayOf(TW_SOURCE, TW_TUNER, TW_PRESETS, TW_RDS, TW_ACTIVITY).map { it.toShort() }.toShortArray()
/** Some units bring the tuner's messages only to a handler of this name, as litedash found. */
private const val TW_TAG = "radio"
private const val TW_ASKS = 3
private const val TW_ASK_MS = 1000L

/** A frequency of the tuner's: as [tsNormFreq], and FM2 of its Eastern European region, 65..74 MHz. */
internal fun twFreq(raw: Int): Int? = tsNormFreq(raw) ?: raw.takeIf { it in 6500..7400 }

/** The app's band for the tuner's 0 FM1, 1 FM2, 2 AM. */
internal fun twBand(b: Int): Int? = when (b) { 0 -> 65536; 1 -> 65537; 2 -> 0; else -> null }

/** The tuner's band for the app's [b] (see [RadioBackend.band]); -1 goes on from [now] to the next one. */
internal fun twBandCode(b: Int, now: Int): Int = when (b) {
    -1 -> when (now) { 65536 -> 1; 65537 -> 2; else -> 0 }
    65537, 65538 -> 1
    0, 1, -2 -> 2
    else -> 0
}

/** [was] after one message of the tuner's; null when it says nothing of the band, the frequency or the name. */
internal fun twState(was: RadioState, what: Int, arg1: Int, arg2: Int, text: String?): RadioState? {
    val name = text?.trim().orEmpty()
    return when {
        what == TW_TUNER && arg1 == 1 -> twBand(arg2)?.let { was.copy(band = it) }
        what == TW_TUNER && arg1 == 2 -> twFreq(arg2)?.let { f ->
            // the band may come after the frequency, which tells FM from AM by itself
            val band = if (f >= 6500) (if (was.isFm) was.band else 65536) else 0
            // another station: the name of the last one goes, its own may come along
            was.copy(freq = f, band = band, name = if (f == was.freq) name.ifEmpty { was.name } else name)
        }
        what == TW_RDS && name.isNotEmpty() -> was.copy(name = name)
        else -> null
    }
}

/** [TW_SOURCE] says the radio is what the unit plays: 1, and 0x0A on some units. */
internal fun twRadioPlays(arg1: Int) = arg1 == TW_RADIO || arg1 == 0x0A

class TopwayRadio(private val ctx: Context) : RadioBackend {
    private val capsState = MutableStateFlow(emptySet<RadioCap>())
    override val capsFlow: StateFlow<Set<RadioCap>> = capsState.asStateFlow()
    override val tryable = true
    private val st = MutableStateFlow(RadioState())
    override val state: StateFlow<RadioState> = st.asStateFlow()
    private val running = MutableStateFlow(false)
    override val active: StateFlow<Boolean> = running.asStateFlow()

    @Volatile private var tw: Any? = null
    private var seen = 0
    private var seenPresets = 0
    /** Counts the valid frequency reports; a state seen before a command can't confirm it. */
    private val reports = AtomicInteger()
    private val opening = AtomicBoolean(false)
    @Volatile private var first = CompletableDeferred<Unit>()

    /** What the last [on] called, what came back and what the tuner said, for the log. */
    private val tried = ArrayList<String>()
    override val lastTry: String get() = synchronized(tried) { tried.joinToString("; ") }
    private fun said(s: String) = synchronized(tried) { if (tried.size < 40) tried += s; Unit }

    private fun why(e: Throwable) = ((e as? InvocationTargetException)?.targetException ?: e).toString()

    private fun write(what: Int, a: Int, b: Int? = null) {
        val t = tw ?: return
        val call = if (b == null) "$what,$a" else "$what,$a,$b"
        val int = Int::class.javaPrimitiveType
        runCatching {
            if (b == null) t.javaClass.getMethod("write", int, int).invoke(t, what, a)
            else t.javaClass.getMethod("write", int, int, int).invoke(t, what, a, b)
        }.onSuccess { if (!first.isCompleted) said("write $call: $it") }
            .onFailure { said("write $call: ${why(it)}"); SsmTrace.log("topway: write $call failed: ${why(it)}", keep = true) }
    }

    /** A message of the unit: the first few go to the log, so the format can be learned from a real unit. */
    private fun onMessage(m: Message) {
        if (tw == null) return
        val text = m.obj as? String
        note(m.what, m.arg1, m.arg2, text)
        if (m.what == TW_SOURCE) { if (capsState.value.isNotEmpty()) running.value = twRadioPlays(m.arg1); return }
        val next = twState(st.value, m.what, m.arg1, m.arg2, text) ?: return
        st.value = next
        if (m.what == TW_TUNER && m.arg1 == 2) {
            reports.incrementAndGet()
            first.complete(Unit)
        }
    }

    private fun note(what: Int, arg1: Int, arg2: Int, text: String?) {
        // up to 18 presets come at once: a few of them are enough
        if (what == TW_PRESETS && ++seenPresets > 3) return
        if (seen >= 24) return
        seen++
        // the text only by its length: RDS may carry the song, and drivers send these logs
        val line = "msg what=$what arg1=$arg1 arg2=$arg2" + if (text.isNullOrBlank()) "" else " text(${text.trim().length})"
        said(line)
        SsmTrace.log("topway: $line", keep = true)
    }

    /** The radio made the unit's source, as the stock radio does when it opens. */
    private fun takeSource() {
        write(TW_ACTIVITY, TW_RADIO)
        write(TW_SOURCE, TW_HOLD, 1)
        write(TW_SOURCE_HI, TW_HOLD, 1)
    }

    /** Opens the channels (they fail while the stock radio holds them), takes the source and asks for the frequency. */
    override suspend fun on() {
        if (tw != null) { withContext(Dispatchers.IO) { takeSource() }; running.value = true; return }
        if (!opening.compareAndSet(false, true)) return
        synchronized(tried) { tried.clear() }
        seen = 0; seenPresets = 0
        var ours = false
        try {
            if (!TwMark.due(ctx)) {
                said("the last open didn't come back, not tried")
                SsmTrace.log("topway: the last open didn't come back, not tried", keep = true)
                return
            }
            first = CompletableDeferred()
            withContext(Dispatchers.IO) { tw = openWithin(5000) }
            if (tw == null) return
            withContext(Dispatchers.IO) { takeSource() }
            // it answers only when asked, and the first question may come while the source is still changing
            var asks = 0
            while (asks < TW_ASKS && !first.isCompleted) {
                asks++
                withContext(Dispatchers.IO) { write(TW_TUNER, TW_ASK); write(TW_RDS, TW_ASK) }
                withTimeoutOrNull(TW_ASK_MS) { first.await() }
            }
            if (!first.isCompleted) {
                SsmTrace.log("topway: no frequency after $asks questions, radio left alone", keep = true)
                return
            }
            ours = true
            capsState.value = setOf(RadioCap.TUNE, RadioCap.SEEK, RadioCap.BAND)
            running.value = true
            SsmTrace.log("topway: radio on at ${st.value.freq}, band ${st.value.band}, question $asks", keep = true)
        } finally {
            // nothing heard, or the driver left the screen meanwhile: half open, the next try would take it for ours
            if (!ours && tw != null) withContext(NonCancellable) { off() }
            opening.set(false)
        }
    }

    /** The open on its own thread with a limit; the mark stays if it doesn't come back, so a hang isn't repeated. */
    private suspend fun openWithin(limitMs: Long): Any? {
        val done = CompletableDeferred<Any?>()
        TwMark.begin(ctx)
        val t = Thread({
            var util: Any? = null
            try {
                val cls = Class.forName(TW_CLASS)
                util = cls.getConstructor(Int::class.javaPrimitiveType).newInstance(1)
                val code = cls.getMethod("open", ShortArray::class.java).invoke(util, TW_LISTENED) as? Int
                said("open: $code")
                if (code != 0) {
                    SsmTrace.log("topway: open answered $code, radio left alone", keep = true)
                    util = null
                } else {
                    val h = object : Handler(Looper.getMainLooper()) { override fun handleMessage(msg: Message) { onMessage(msg) } }
                    cls.getMethod("start").invoke(util)
                    cls.getMethod("addHandler", String::class.java, Handler::class.java).invoke(util, TW_TAG, h)
                }
            } catch (e: Throwable) {
                said("open: ${why(e)}")
                SsmTrace.log("topway: open failed: ${why(e)}", keep = true)
                util?.let { close(it) }
                util = null
            }
            TwMark.end(ctx)
            // nobody waits any more: what was opened is closed here
            if (!done.complete(util)) util?.let { close(it) }
        }, "tw-open")
        t.isDaemon = true
        t.start()
        var got: Any? = null
        try {
            got = withTimeoutOrNull(limitMs) { done.await() }
        } finally {
            if (got == null) {
                if (done.complete(null)) said("open: nothing in $limitMs ms")
                // it came back in this very moment
                else withContext(NonCancellable) { done.await() }?.let { close(it) }
            }
        }
        return got
    }

    private fun close(util: Any) {
        runCatching { util.javaClass.getMethod("removeHandler", String::class.java).invoke(util, TW_TAG) }
        runCatching { util.javaClass.getMethod("stop").invoke(util) }
        runCatching { util.javaClass.getMethod("close").invoke(util) }
    }

    /** Source off, handler removed, channels closed: the stock radio can have them again. */
    override suspend fun off() {
        val t = tw ?: return
        withContext(Dispatchers.IO) {
            write(TW_ACTIVITY, TW_RADIO_OFF)
            write(TW_SOURCE, TW_HOLD, 0)
            write(TW_SOURCE_HI, TW_HOLD, TW_RADIO_OFF)
            tw = null
            close(t)
        }
        running.value = false
        capsState.value = emptySet()
        st.value = RadioState()
    }

    override suspend fun tune(f: Int): Boolean {
        if (tw == null) return false
        // FM2 of the Eastern European region is 65..74 MHz: a station above 87.5 is on FM1
        if (f >= 8750 && st.value.freq in 6500..7400) { withContext(Dispatchers.IO) { write(TW_TUNER, 5, 0) }; delay(400) }
        val tol = tuneTolerance(f)
        val before = reports.get()
        withContext(Dispatchers.IO) { write(TW_PRESETS, TW_ASK, f) }
        // only a report of the unit that came after the command counts
        return withTimeoutOrNull(2500) {
            var waited = 0
            while (!readBackConfirms(f, st.value.freq.takeIf { it > 0 }, tol, before, reports.get())) {
                // already on that station nothing changes, and it says nothing by itself
                if (waited == 600) withContext(Dispatchers.IO) { write(TW_TUNER, TW_ASK) }
                delay(100)
                waited += 100
            }
            true
        } == true
    }

    override fun seek(up: Boolean) { audioScope.launch(Dispatchers.IO) { write(TW_TUNER, 1, if (up) 0 else 1) } }
    override fun band(b: Int) { audioScope.launch(Dispatchers.IO) { write(TW_TUNER, 5, twBandCode(b, st.value.band)) } }
}

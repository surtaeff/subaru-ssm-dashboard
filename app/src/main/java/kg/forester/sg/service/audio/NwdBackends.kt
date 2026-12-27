package kg.forester.sg.service.audio

import android.content.Context
import android.content.Intent
import kg.forester.sg.service.AudioWatch
import kg.forester.sg.service.RadioState
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The tuner of NWD's firmware, a service of its own ("RadioFeature"). EXPERIMENTAL, never run on a unit by us. The numbers
 * are those that radio-plus-open, litedash (read from the apps of a K2401), calm-launcher (its author's K2501),
 * gdm-launcher and CleanLauncher agree on. Only three of its calls are made: the frequency now, the kind of tuner, and the
 * search for the next station. Never 6 (rescans and overwrites the driver's presets), 20 (stores the frequency) or 24
 * (registering for its news may start the tuner). Tuning to a given frequency is left out: the sources differ on it.
 */
internal const val NWD_TUNER = "com.nwd.radio.service"
internal const val NWD_RADIO_FREQ = 2
internal const val NWD_RADIO_SEARCH = 4
internal const val NWD_RADIO_TYPE = 29
/** The tuner plays through Android's sound (Allwinner's), so it has to be told that the radio comes and goes; 0 is the unit's processor's own. */
internal const val NWD_TUNER_ARM = 2
private const val NWD_APP_RADIO = 8
/** So spelled in the firmware. */
private const val NWD_EXIT_RADIO = "com.nwd.android.ACTION_EXIT_ARM_FM_RAIDO"

/**
 * What the tuner says as the screen's state: [band] 0..2 FM1..3, 3..5 AM1..3, 6..8 the low FM; [freq] in 10 kHz units for
 * FM, in kHz for AM. Null when it isn't a frequency: then nothing it says is believed.
 */
internal fun nwdRadioState(band: Int, freq: Int, ps: String?): RadioState? {
    val fm = band in 0..2 || band in 6..8
    if (if (fm) freq !in 6500..10800 else band !in 3..5 || freq !in 144..1710) return null
    return RadioState(band = if (fm) 65536 + band % 3 else (band - 3).coerceAtMost(1), freq = freq, name = ps.orEmpty().filter { it >= ' ' }.trim())
}

/** What a press for the radio does by the unit's source: nothing in an unknown state or over AUX and the camera. */
internal enum class NwdRadioStep { SWITCH, THERE, REFUSE }

internal fun nwdRadioStep(source: Int?): NwdRadioStep = when (source) {
    NWD_RADIO -> NwdRadioStep.THERE
    NWD_ANDROID -> NwdRadioStep.SWITCH
    else -> NwdRadioStep.REFUSE
}

/**
 * The radio goes back on after a sound of ours: only from Android's source, where NWD puts the unit for that sound, and not
 * when the driver has meanwhile switched off the radio that was [ours] ([opened] no more) or turned on the phone's music
 * ([arm]).
 */
internal fun nwdRadioBack(source: Int?, arm: Int?, ours: Boolean, opened: Boolean): Boolean =
    nwdRadioStep(source) == NwdRadioStep.SWITCH && (opened || !ours) && (arm == null || arm and NWD_ARM_BT == 0)

/**
 * NWD's radio: its source, the frequency shown, and the search for the next station. [caps] stay empty until the driver
 * has pressed FM and the tuner has told a frequency, so opening the screen changes nothing on the unit.
 */
class NwdRadio(private val ctx: Context) : RadioBackend {
    private val tuner = UnitService(ctx, "radio: nwd", NWD_TUNER, "com.nwd.radio.service.RadioService",
        "com.nwd.radio.service.ACTION_RADIO_SERVICE", "com.nwd.radio.service.RadioFeature")
    private val capsState = MutableStateFlow(emptySet<RadioCap>())
    override val capsFlow = capsState.asStateFlow()
    override val tryable: Boolean get() = tuner.installed
    private val heard = MutableStateFlow(RadioState())
    override val state: StateFlow<RadioState> = heard.asStateFlow()
    private val source = MutableStateFlow(false)
    override val active: StateFlow<Boolean> = source.asStateFlow()
    @Volatile override var lastTry: String = ""
        private set
    override val playsNow: Boolean? get() = NwdKernel.source(ctx)?.let { it == NWD_RADIO }

    private val lock = Mutex()
    /** [on] was asked for and [off] not yet. */
    @Volatile private var opened = false
    @Volatile private var kind: Int? = null
    private var watch: Job? = null
    @Volatile private var seeking = false

    override suspend fun on() = withContext(Dispatchers.IO) {
        // the phone paused first, as when the driver pressed FM by hand: that order is known to work
        withTimeoutOrNull(1500) { NwdKernel.leaving?.join() }
        lock.withLock { open() }
    }

    private suspend fun open() {
        lastTry = ""
        val was = NwdKernel.source(ctx)
        val step = nwdRadioStep(was)
        when (step) {
            NwdRadioStep.REFUSE -> { lastTry = "source ${was ?: "not told"}, neither Android nor the radio: nothing asked"; return }
            NwdRadioStep.SWITCH -> if (!NwdKernel.request(ctx, radio = true, why = "radio")) {
                lastTry = "source $NWD_RADIO asked for or refused, the unit is on ${NwdKernel.source(ctx) ?: "-"}"
                return
            }
            NwdRadioStep.THERE -> {}
        }
        opened = true
        source.value = true
        // only now: starting the tuner's service is said to take the sound by itself
        val first = capsState.value.isEmpty()
        if (first) kind = tuner.ask(NWD_RADIO_TYPE) { if (it.dataAvail() < 4) null else it.readInt() }
        if (kind == NWD_TUNER_ARM && (first || step == NwdRadioStep.SWITCH))
            tell(Intent(NWD_APP_IN_OUT).putExtra(NWD_EXTRA_APP, NWD_APP_RADIO).putExtra("extra_app_operation", 1).putExtra("extra_app_event", 0))
        if (first) {
            var r: RadioState? = null
            for (i in 0 until 4) { r = frequency(); if (r != null) break; delay(400) }
            SsmTrace.log("radio: nwd: tuner ${tuner.link}, kind ${kind ?: "not told"}, frequency ${r?.freqText ?: "not told"}; ${NwdKernel.state(ctx)}", keep = true)
            if (r == null) { lastTry = "source $NWD_RADIO taken, tuner ${tuner.link}, kind ${kind ?: "not told"}, no frequency"; return }
            heard.value = r
            capsState.value = setOf(RadioCap.SEEK)
        }
        if (watch?.isActive != true) watch = audioScope.launch(Dispatchers.IO) { follow() }
    }

    /** The frequency and the source while the radio is ours: each second on the screen, seldom behind it. */
    private suspend fun follow() {
        var silent = 0
        while (audioScope.isActive && opened) {
            delay(if (heard.subscriptionCount.value > 0) 1000 else 5000)
            if (!opened) return
            val on = NwdKernel.source(ctx) == NWD_RADIO
            source.value = on
            // another source: the tuner is left alone
            if (!on) continue
            val r = frequency()
            if (r != null) { heard.value = r; silent = 0 } else if (++silent == 5) {
                SsmTrace.log("radio: nwd: the tuner went silent", keep = true)
                // no old frequency shown for the one now
                heard.value = RadioState()
            }
        }
    }

    /** Answer: 1 there is one, the band (a byte), the station's name, the frequency. */
    private suspend fun frequency(): RadioState? = tuner.ask(NWD_RADIO_FREQ) { p ->
        if (p.dataAvail() < 12 || p.readInt() != 1) null
        else {
            val band = p.readByte().toInt()
            val ps = p.readString()
            if (p.dataAvail() < 4) null else nwdRadioState(band, p.readInt(), ps)
        }
    }

    private fun tell(i: Intent) {
        runCatching { ctx.sendBroadcast(i.setPackage(NWD_TUNER).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)) }
            .onFailure { SsmTrace.log("radio: nwd: $it", keep = true) }
    }

    /** The speakers back to Android's sound, only when the radio was taken here. */
    override suspend fun off() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!opened) return@withLock
            opened = false
            watch?.cancel()
            watch = null
            capsState.value = emptySet()
            if (NwdKernel.source(ctx) == NWD_RADIO) NwdKernel.request(ctx, radio = false, why = "radio off")
            if (kind == NWD_TUNER_ARM) tell(Intent(NWD_EXIT_RADIO))
            source.value = false
            tuner.close()
        }
    }

    override suspend fun back(ours: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!nwdRadioBack(NwdKernel.source(ctx), NwdKernel.arm(ctx), ours, opened)) return@withLock
            // the unit's own radio app had it: its tuner is running, only the source is asked for
            if (opened) open() else NwdKernel.request(ctx, radio = true, why = "radio back after our sound")
        }
        Unit
    }

    override suspend fun tune(f: Int) = false

    /** The next station with a signal. Refused when the radio isn't what plays: the search would run unheard. */
    override fun seek(up: Boolean) {
        if (seeking) return
        seeking = true
        audioScope.launch(Dispatchers.IO) {
            try {
                if (!opened || NwdKernel.source(ctx) != NWD_RADIO) { SsmTrace.log("radio: nwd: no search, the radio isn't the source", keep = true); return@launch }
                AudioWatch.act("nwd radio search")
                val ok = tuner.ask(NWD_RADIO_SEARCH, { it.writeInt(if (up) 1 else 0) }) { true } == true
                SsmTrace.log("radio: nwd: search ${if (up) "up" else "down"} from ${heard.value.freqText}: ${if (ok) "taken" else "no answer"}", keep = true)
                delay(400)
                frequency()?.let { heard.value = it }
            } finally {
                seeking = false
            }
        }
    }

    override fun band(b: Int) {}

    /** The app stops: the service let go, the unit's source left as the driver hears it. */
    fun stop() {
        opened = false
        capsState.value = emptySet()
        tuner.close()
    }
}

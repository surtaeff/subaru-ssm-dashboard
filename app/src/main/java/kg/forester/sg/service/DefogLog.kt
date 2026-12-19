package kg.forester.sg.service

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * «Запись лога кнопкой обогрева заднего стекла»: the driver starts a CSV log with the rear defogger button and stops it
 * with the same button, hands on the wheel (a pull is easier to catch than to find in an hour of log). RomRaider's
 * standard switch «Rear Defogger Switch» (S20) is bit 5 of the ECU byte 0x64; the other seven bits of that byte are
 * read too, they cost nothing (one address), and with all eight a byte of 0xFF (what some ECUs give there) is told
 * from a real press. Read only while the option is on (EngineGuard picks the roles then).
 */
object DefogLog {
    /** The switches of byte 0x64 by bit (RomRaider S18…S25); the defogger is [BIT]. */
    val SWITCHES = mapOf(7 to "S18", 6 to "S19", 5 to "S20", 4 to "S21", 3 to "S22", 2 to "S23", 1 to "S24", 0 to "S25")
    const val BIT = 5
    const val ALERT_ID = "defogLog"

    /** [available]: the ECU lists the switch and it is read; [on]: the button now (null: not known); [recording]: a press started a log. */
    data class State(val available: Boolean = false, val on: Boolean? = null, val recording: Boolean = false)

    val state = MutableStateFlow(State())
    private val trigger = Trigger()

    /**
     * The defogger from the bits of byte 0x64 read ([bits] by bit, null where a switch isn't read): null with no
     * defogger bit, or when all eight are read and all are set (0xFF is no switch state; with fewer known this can't be told).
     */
    fun defogOf(bits: Map<Int, Float?>): Boolean? {
        val known = bits.filterValues { it != null && !it.isNaN() }
        val d = known[BIT] ?: return null
        if (known.size == 8 && known.values.all { it!! >= 0.5f }) return null
        return d >= 0.5f
    }

    /**
     * One sample: [enabled] the option, [listed] the ECU has the switch (the guard reads it), [bits] as for [defogOf].
     * A press starts the log and a release stops it, each said in a short line (a voice cue: the driver doesn't look
     * away from the road to see it took).
     */
    @Synchronized
    fun feed(enabled: Boolean, listed: Boolean, bits: Map<Int, Float?>) {
        if (!enabled) { if (state.value != State()) { trigger.reset(); state.value = State() }; return }
        val available = listed
        val on = defogOf(bits)
        var recording = state.value.recording
        when (trigger.feed(on)) {
            Trigger.Event.START -> {
                recording = true
                Alerts.raise(ALERT_ID, "Запись лога началась", Alerts.Level.INFO, cooldownMs = 0)
            }
            Trigger.Event.STOP -> {
                if (recording) Alerts.raise(ALERT_ID, "Запись лога остановлена", Alerts.Level.INFO, cooldownMs = 0)
                recording = false
            }
            null -> {}
        }
        if (!available) recording = false
        val s = State(available, trigger.on, recording)
        if (s != state.value) state.value = s
    }

    /** The ECU went dark (key off, a long gap): the button is read anew, a log it started has ended with the engine. */
    @Synchronized
    fun reset() {
        trigger.reset()
        if (state.value.on != null || state.value.recording) state.value = state.value.copy(on = null, recording = false)
    }

    /**
     * Whether the CSV log is wanted now: with the option on only between a press and its release, else as «Писать лог»
     * says. An ECU without the switch (or another link) logs as before: the option must not leave the driver with no log.
     */
    /** After the start's date in the name of the button's file: «2026-05-01_18-30-00_обогрев.csv». */
    const val FILE_SUFFIX = "_обогрев"

    /** Which files run: [auto], the usual log, and [defog], the button's file of its own. */
    data class Files(val auto: Boolean, val defog: Boolean)

    /**
     * The button no longer replaces the usual log (uxfix #19): «Писать лог при работе двигателя» goes on by its own
     * switch, and a press of the defogger writes a separate file next to it, from the press to the release.
     */
    fun files(enabled: Boolean, logEnabled: Boolean, recording: Boolean = state.value.recording, available: Boolean = state.value.available): Files =
        Files(auto = logEnabled, defog = enabled && available && recording)

    /**
     * The edges of a switch read many times a second. The first reading is where it stands, no edge: a defogger left on
     * from the last drive starts nothing. A change counts once it holds [hold] readings, so one bad byte doesn't start
     * or cut a file; an unreadable sample (null) changes nothing.
     */
    class Trigger(private val hold: Int = 2) {
        enum class Event { START, STOP }

        var on: Boolean? = null
            private set
        private var pending: Boolean? = null
        private var count = 0

        fun feed(sample: Boolean?): Event? {
            if (sample == null) return null
            val was = on ?: run { on = sample; return null }
            if (sample == was) { pending = null; count = 0; return null }
            if (pending == sample) count++ else { pending = sample; count = 1 }
            if (count < hold) return null
            on = sample; pending = null; count = 0
            return if (sample) Event.START else Event.STOP
        }

        fun reset() { on = null; pending = null; count = 0 }
    }
}

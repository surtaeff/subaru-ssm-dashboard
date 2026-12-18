package kg.forester.sg.service

import kotlin.math.abs

/**
 * What is tried, in turn, when the engine unit goes mute on a live K-line in the middle of polling
 * (KLineTransport.ecuMute), cheapest first, without leaving the connection: no logger closed, no definitions parsed
 * again, no poll list built anew (until 1.0-beta19 every mute did all that and cost about 6 s).
 *
 * - [Step.RESEND]: a short quiet pause, then one short read.
 * - [Step.INIT]: one init request, the light SSM hello.
 * - [Step.LINE_LOW]: the K-line held low 2.5 s, then the init: the only thing the A41009 Legacy BP (ROMs 2F04207006,
 *   2F04207406) answered after a mute. In its logs no mute ever ended by itself after the third missed request.
 *
 * Each ROM keeps a tally for the run of the service: a step that has failed [GIVE_UP] times and never worked is left
 * out from then on, so an ECU like that one goes straight to the line held low, and one that comes back with less
 * keeps the cheaper steps.
 *
 * The gap before each request was not made to grow: the A41009 logs went mute about once per 100-170 requests whether
 * the gap was 2-8 ms (1.0-beta6, a mute every 52 s on 23-address reads) or 55 ms (1.0-beta19, every 8-35 s reading by
 * 8, three times the requests). Fewer, longer requests are what helps (see SsmClient's whole-request tries).
 */
internal class MuteLadder {
    enum class Step(val title: String) {
        RESEND("pause + short read"),
        INIT("init"),
        LINE_LOW("line low 2.5 s + init"),
    }

    private class Tally {
        val tries = IntArray(Step.values().size)
        val wins = IntArray(Step.values().size)
    }

    private val tallies = java.util.concurrent.ConcurrentHashMap<String, Tally>()

    /** The steps to try for [rom] now, in order. The line held low is always among them. */
    fun steps(rom: String): List<Step> {
        val t = tallies[rom] ?: return Step.values().toList()
        return Step.values().filter { it == Step.LINE_LOW || t.wins[it.ordinal] > 0 || t.tries[it.ordinal] < GIVE_UP }
    }

    /** [step] was tried on [rom]: [ok] when the ECU answered it. */
    fun done(rom: String, step: Step, ok: Boolean) {
        val t = tallies.getOrPut(rom) { Tally() }
        t.tries[step.ordinal]++
        if (ok) t.wins[step.ordinal]++
    }

    /**
     * One mute's steps in the order tried and how each went. Counted only when one of them brought the ECU back: when
     * none did, the silence was most likely the key turned off on a unit that says nothing about ACC (a cable on the
     * battery's pin 16 echoes on with the ECU gone), and two of those took the cheap steps away from every real mute of
     * the drive after them.
     */
    fun episode(rom: String, tried: List<Pair<Step, Boolean>>) {
        if (tried.none { it.second }) return
        for ((step, ok) in tried) done(rom, step, ok)
    }

    companion object {
        const val GIVE_UP = 2
        /** The quiet line before the short read of [Step.RESEND]. */
        const val PAUSE_MS = 300L
        const val LINE_LOW_MS = 2500L
    }
}

/**
 * What the head unit says about the car's power. Its firmware may broadcast ACC off (FYT and others, see WakeWatch),
 * and some units turn the screen off with the key. With the ignition off a KKL cable powered from the socket's pin 16
 * (battery) keeps echoing our requests with the ECU gone: on the wire that is the ECU's mute (V88XSF67, FTDI, beta19:
 * «unit: ACCOFF», then the line held low, DTR/RTS cycled, SSM1 probes for five minutes). Told apart here.
 *
 * Times on [clock] (elapsed, not the wall clock: a head unit sets its clock from GPS while running).
 */
class UnitPower(private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    @Volatile private var accOffMs = 0L
    @Volatile private var screenOffMs = 0L

    @Synchronized fun accOff() { accOffMs = clock() }
    @Synchronized fun accOn() { accOffMs = 0L }
    @Synchronized fun screenOff() { screenOffMs = clock() }
    @Synchronized fun screenOn() { screenOffMs = 0L }

    /**
     * The ECU answered (an init, or any sample while polling): the ignition is on, so an ACC off or a screen off from
     * [ANSWER_AFTER_MS] or more before it was not the key. Forgotten: a unit may send ACC off and never ACC on, or send
     * it while driving, and kept it made every mute later in the drive «the ignition» (no recovery, an init every 5 s
     * for good). One that came just before is kept: that answer may have been on its way already.
     */
    @Synchronized fun ecuAnswered() {
        val now = clock()
        if (accOffMs != 0L && now - accOffMs >= ANSWER_AFTER_MS) accOffMs = 0L
        if (screenOffMs != 0L && now - screenOffMs >= ANSWER_AFTER_MS) screenOffMs = 0L
    }

    /** The unit has said ACC off and nothing since said otherwise. */
    val accIsOff: Boolean get() = accOffMs != 0L

    /**
     * The ignition is off by what the unit said: ACC off, or the screen going off within [SCREEN_NEAR_MS] of the moment
     * the ECU fell silent ([silentForMs] ago). A screen turned off while driving does not count: the ECU went on
     * answering then, and its mute minutes later is far from it. The screen only for [SCREEN_KEY_MS]: a real mute that
     * happened to come next to it (an A41009 goes mute every minute or two) then gets its line held low after all.
     */
    fun keyOff(silentForMs: Long): Boolean {
        if (accOffMs != 0L) return true
        val screen = screenOffMs
        if (screen == 0L) return false
        val now = clock()
        return abs(now - silentForMs - screen) <= SCREEN_NEAR_MS && now - screen <= SCREEN_KEY_MS
    }

    companion object {
        const val SCREEN_NEAR_MS = 15_000L
        const val SCREEN_KEY_MS = 120_000L
        /** An ECU answer this long after the ACC off or the screen off proves the ignition on (see [ecuAnswered]). */
        const val ANSWER_AFTER_MS = 2_000L
        /** The one the service and WakeWatch share. */
        val state = UnitPower()
    }
}

/**
 * «Бережное подключение» (Настройки → Машина и адаптер): on a car known to answer SSM2 (an ECU init seen through this
 * app, Settings.lastRomId), the connection checks no other protocol: no SSM1 probes, no ELM327 question at 38400 baud
 * on a cable known as a KKL, no DTR/RTS combinations once this cable has answered on its levels (Settings.kklLines).
 * Those bytes and line levels reached other units on the K-line: DCCD and ABS went into their diagnostic mode and Check
 * Engine came on with some VAG 409.1 KKL cables.
 */
object GentleConnect {
    fun on(setting: Boolean, lastRomId: String): Boolean = setting && lastRomId.isNotEmpty()

    /**
     * Whether gentle mode ([on]) still holds the search back in a session whose cable has gone [echolessRounds] silent
     * rounds in a row without its own requests coming back. It holds while the cable is heard on a live K-line (where
     * the other units are). With no echo the cable is not on the line as it is set: other DTR/RTS levels (another cable
     * on the same chip, whose levels were kept), an SSM1 car (its own pins, no echo) or no KKL at all (an ELM327 on the
     * same USB chip) — or the ignition off, when nothing on the line listens. Then the search of before goes on, or a
     * car or cable changed under a known one is never found.
     */
    fun holds(on: Boolean, echolessRounds: Int): Boolean = on && echolessRounds < ECHOLESS_ROUNDS

    /** Silent rounds without an echo after which gentle mode stops holding the search back (about 40 s on a KKL). */
    const val ECHOLESS_ROUNDS = 2
}

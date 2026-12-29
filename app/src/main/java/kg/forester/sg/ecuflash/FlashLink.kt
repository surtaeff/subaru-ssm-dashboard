package kg.forester.sg.ecuflash

import java.io.IOException

/** Time, so that the tests need not wait for it. */
interface FlashClock {
    fun now(): Long
    fun sleep(ms: Long)

    object Real : FlashClock {
        override fun now() = System.nanoTime() / 1_000_000
        override fun sleep(ms: Long) = Thread.sleep(ms)
    }
}

/** The K-line as bytes. */
interface KWire {
    fun baud(b: Int)
    fun write(b: ByteArray)
    /** The next byte, or -1 if none came in [timeoutMs]. */
    fun read(timeoutMs: Long): Int
    /** Drops what has come so far. */
    fun drain()
}

/** The CAN bus as the frames to and from the engine's ECU. */
interface CanWire {
    /** Eight bytes to 7E0. False: nobody on the bus took the frame. */
    fun send(frame: ByteArray): Boolean
    /** The next eight bytes from 7E8, or null if none came in [timeoutMs]. */
    fun receive(timeoutMs: Long): ByteArray?
    fun drain()
}

/** What went over the line, for the journal: a ROM's own bytes never. */
object FlashLog {
    @Volatile var to: (String) -> Unit = {}
    fun say(text: String) = to(text)
    fun hex(b: ByteArray, most: Int = 16): String = b.take(most).joinToString(" ") { "%02X".format(it) } + if (b.size > most) " … (${b.size})" else ""
}

/** What was being asked when it went wrong. */
enum class FlashStep(val words: String) {
    IDENTIFY("запрос номера блока"), WAKE("начало сеанса"), SEED("запрос доступа"), KEY("ответ на запрос доступа"), MODE("режим программирования"),
    LOAD("загрузка программы в память блока"), RUN("запуск программы в блоке"), KERNEL("команда программе в блоке"),
}

/** [message]: in words for the driver. */
open class FlashTrouble(message: String) : IOException(message)
class EcuSilent(val step: FlashStep) : FlashTrouble("блок не ответил (${step.words})")
open class EcuRefused(val step: FlashStep, val code: Int, words: String? = null) : FlashTrouble(words ?: "блок отказал (${step.words}, код %02X)".format(code))
/**
 * A K-line ECU takes no program: it does so only while a signal comes to a pin of its own, from the green connectors for all
 * that is known. Only the ignition gets it out of this state.
 */
class EcuShut(step: FlashStep, code: Int) : EcuRefused(step, code, "блок не пускает программу (код %02X). Соедините зелёные разъёмы тестового режима, выключите зажигание на 10 секунд, включите и повторите".format(code))
/** The program in the ECU's RAM refused a command; [code]: its own, or a sum it found instead of the one given. */
class KernelRefused(val cmd: Int, val code: ByteArray) : FlashTrouble("программа в блоке отказала (команда %02X, код %s)".format(cmd, code.joinToString("") { "%02X".format(it) }))

/** The program in the ECU answered before and does not any more, or the cable is gone. */
class EcuLost : FlashTrouble("блок перестал отвечать: проверьте кабель и зажигание")
class FlashStopped : FlashTrouble("вы нажали «Остановить», поэтому работа прервана. В блоке ничего не изменилось")

/** What the ECU says about itself while its own ROM runs. [rpm] and [volts]: null when it did not say. */
class EcuSays(val id: String, val rpm: Int?, val volts: Double?)

/** The way to the ECU: into it with its own ROM running, and then with the program put into its RAM. */
interface FlashLink {
    /** The name of the program already running in the ECU's RAM; null: none answers. */
    fun kernel(): String?
    fun identify(): EcuSays
    /** Gets in, loads [kernel] and starts it: its name. */
    fun start(family: EcuFamily, kernel: ByteArray, progress: (Float) -> Unit = {}): String
    /** The same with an ECU that has no whole ROM and may wait in its bootloader. */
    fun revive(family: EcuFamily, kernel: ByteArray, progress: (Float) -> Unit = {}): String = start(family, kernel, progress)
    /** One command to the running program and its answer's data. Asked once: what may be repeated is for [Kernel] to know. */
    fun ask(cmd: Int, data: ByteArray = ByteArray(0), timeoutMs: Long): ByteArray
    /**
     * After a silence: makes sure that nothing is left of a command cut off on the way. The program would take the
     * beginning of the next one for its rest, an address to erase with it. False: nobody answers any more.
     */
    fun unjam(): Boolean
}

/** One of the ways a cable can go to an ECU. */
interface FlashWay {
    val can: Boolean
    fun open(): FlashLink
    fun close()
    /** The voltage at the diagnostic socket, where the cable measures it. */
    fun volts(): Double? = null
}

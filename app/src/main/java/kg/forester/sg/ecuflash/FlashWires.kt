package kg.forester.sg.ecuflash

import com.hoho.android.usbserial.driver.FtdiSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import kg.forester.sg.ssm.OpenPort2
import kg.forester.sg.ssm.OpenPortError
import kg.forester.sg.ssm.OpenPortSilent
import kg.forester.sg.ssm.PortReader
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** An ordinary KKL cable or an OpenPort 1.3: the K-line is the serial port itself. [lines]: DTR and RTS as the ECU answered on them. */
class SerialWay(private val port: UsbSerialPort, private val lines: Pair<Boolean, Boolean>) : FlashWay {
    override val can = false
    private var reading: PortReader.Attachment? = null

    override fun open(): FlashLink {
        close()
        val got = LinkedBlockingQueue<Byte>()
        var failed: Exception? = null
        (port as? FtdiSerialDriver.FtdiSerialPort)?.let { runCatching { it.latencyTimer = 1 } }
        reading = PortReader.of(port).attach({ data -> data.forEach(got::offer) }) { failed = it }
        return KLineFlashLink(object : KWire {
            override fun baud(b: Int) {
                port.setParameters(b, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                runCatching { port.dtr = lines.first }
                runCatching { port.rts = lines.second }
            }
            override fun write(b: ByteArray) { failed?.let { throw IOException(it) }; port.write(b, 2000) }
            override fun read(timeoutMs: Long): Int {
                failed?.let { throw IOException(it) }
                return got.poll(timeoutMs, TimeUnit.MILLISECONDS)?.let { it.toInt() and 0xFF } ?: -1
            }
            override fun drain() = got.clear()
        })
    }

    override fun close() { reading?.detach(); reading = null }
}

/**
 * Sends by [cmd]; false: the adapter says that nobody took it, or its reply was lost. Neither ends a write that has begun: the
 * ECU's silence then shows whether the bytes got there, and what follows a silence is known. A cable that is gone still throws.
 */
private fun OpenPort2.sent(cmd: String, bytes: ByteArray, timeoutMs: Long): Boolean = try { command(cmd, bytes, timeoutMs, logged = false); true }
    catch (e: OpenPortError) { if (e.code != OpenPort2.ERR_TIMEOUT) throw e; false }
    catch (e: OpenPortSilent) { FlashLog.say("the OpenPort's reply is lost"); false }

/** The OpenPort 2.0 on the K-line. */
class Op2KWay(private val op2: OpenPort2) : FlashWay {
    override val can = false
    private var on = false
    override fun volts(): Double? = op2.volts()

    override fun open(): FlashLink {
        close()
        val got = LinkedBlockingQueue<Byte>()
        op2.onFrame = { proto, _, data -> if (proto == OpenPort2.ISO9141) data.forEach(got::offer) }
        op2.command("ato${OpenPort2.ISO9141} 512 4800 0") // 512: the sums are ours
        on = true
        // P1_MAX, P3_MIN, P4_MIN, our own bytes not sent back, no parity, eight bits
        listOf(7 to 1, 10 to 0, 12 to 0, 3 to 0, 22 to 0, 32 to 0).forEach { (p, v) -> runCatching { op2.command("ats${OpenPort2.ISO9141} $p $v") } }
        op2.command("atf${OpenPort2.ISO9141} 1 1 1", byteArrayOf(0, 0))
        return KLineFlashLink(object : KWire {
            // 1: DATA_RATE
            override fun baud(b: Int) { val set = "ats${OpenPort2.ISO9141} 1 $b"; try { op2.command(set) } catch (_: OpenPortSilent) { op2.command(set) } }
            override fun write(b: ByteArray) { op2.sent("att${OpenPort2.ISO9141} ${b.size} 0 2000000", b, 2500) }
            override fun read(timeoutMs: Long): Int {
                op2.ioError?.let { throw IOException(it) }
                return got.poll(timeoutMs, TimeUnit.MILLISECONDS)?.let { it.toInt() and 0xFF } ?: -1
            }
            override fun drain() = got.clear()
        })
    }

    override fun close() {
        if (!on) return
        on = false
        op2.onFrame = null
        runCatching { op2.command("atc${OpenPort2.ISO9141}") }
    }
}

/** The OpenPort 2.0 on CAN, 500 kbit/s, only the engine's answers let through. */
class Op2CanWay(private val op2: OpenPort2) : FlashWay {
    override val can = true
    private var on = false
    override fun volts(): Double? = op2.volts()

    override fun open(): FlashLink {
        close()
        val got = LinkedBlockingQueue<ByteArray>()
        op2.onFrame = { proto, _, d ->
            if (proto == OpenPort2.CAN && d.size > 4 && d[2] == 0x07.toByte() && d[3] == 0xE8.toByte()) got.offer(d.copyOfRange(4, d.size).copyOf(8))
        }
        op2.command("ato${OpenPort2.CAN} 0 500000 0")
        on = true
        op2.command("atf${OpenPort2.CAN} 1 4 4", byteArrayOf(0, 0, 0x07, 0xFF.toByte(), 0, 0, 0x07, 0xE8.toByte()))
        return CanFlashLink(object : CanWire {
            override fun send(frame: ByteArray): Boolean = op2.sent("att${OpenPort2.CAN} 12 0 100000", byteArrayOf(0, 0, 0x07, 0xE0.toByte()) + frame, 1500)
            override fun receive(timeoutMs: Long): ByteArray? {
                op2.ioError?.let { throw IOException(it) }
                return got.poll(timeoutMs, TimeUnit.MILLISECONDS)
            }
            override fun drain() = got.clear()
        })
    }

    override fun close() {
        if (!on) return
        on = false
        op2.onFrame = null
        runCatching { op2.command("atc${OpenPort2.CAN}") }
    }
}

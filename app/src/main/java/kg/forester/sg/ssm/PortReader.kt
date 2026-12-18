package kg.forester.sg.ssm

import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.util.SerialInputOutputManager
import java.util.IdentityHashMap

/**
 * The one reader of an open USB serial port, shared by everything that talks over the port in turn: the SSM2
 * transport of each session, the K-line OBD try, the SSM1 probe and session, an ELM327 behind the chip.
 *
 * Why one: usb-serial's read with no timeout queues the port's single UsbRequest and parks in requestWait(). A second
 * reader on the same port queues that same request again; Android keeps one global reference per request, the first
 * reader to wake deletes it and the other one gets it back already deleted, and the runtime aborts the app
 * («JNI ERROR: accessed deleted Global» in UsbDeviceConnection.requestWait: CH340 units DMHB8RKL and NTKFT86J).
 * A reader told to stop does not leave at once either: stop() only asks, the thread stays in requestWait until a byte
 * comes. An FTDI sends a status packet every 16 ms, so its old reader left quickly; a CH340 sends nothing on an idle
 * line, so the reader of the session before stayed parked while the next one started its own.
 *
 * So each open port gets one reader, made on first use and kept until the port is closed ([release], after
 * UsbSerialPort.close() has cancelled the parked request); the users only swap the sink its bytes go to.
 */
class PortReader internal constructor(private val pump: Pump) {

    /** The reading thread under it: usb-serial's reader on a real port, a fake in the tests. */
    interface Pump {
        fun start(onData: (ByteArray) -> Unit, onError: (Exception) -> Unit)
        /** Asks the thread to end; it does at its next wake-up (a byte, or the port's close cancelling the request). */
        fun stop()
        /** Waits up to [ms] for the thread to end: true once it has (or never ran). */
        fun join(ms: Long): Boolean
    }

    /** Given back by [attach]: takes the user off again, unless another one has attached since. */
    fun interface Attachment { fun detach() }

    private class User(val onData: (ByteArray) -> Unit, val onError: (Exception) -> Unit)

    @Volatile private var user: User? = null
    @Volatile private var released = false

    /** What stopped the reader, if anything did. */
    @Volatile var error: Exception? = null
        private set

    /** Bytes read while nobody was attached (between two users of the port): dropped. */
    @Volatile var dropped = 0L
        private set

    /** False once the reader stopped on an error or was released: the port needs a new one. */
    val alive: Boolean get() = error == null && !released

    private fun deliver(data: ByteArray) {
        val u = user
        if (u != null) u.onData(data) else dropped += data.size
    }

    private fun failed(e: Exception) {
        error = e
        user?.onError?.invoke(e)
    }

    /**
     * [onData] gets what the port reads from now on, in place of whoever had it before; [onError] the reader's failure
     * (at once if it has failed already).
     */
    fun attach(onData: (ByteArray) -> Unit, onError: (Exception) -> Unit): Attachment {
        val u = User(onData, onError)
        user = u
        error?.let(onError)
        return Attachment { if (user === u) user = null }
    }

    companion object {
        private val readers = IdentityHashMap<UsbSerialPort, PortReader>()

        /** How the reading thread is made: usb-serial's on a real port; the tests put a fake here. */
        @Volatile internal var pumps: (UsbSerialPort) -> Pump = { SiomPump(it) }

        /**
         * The port's reader, started on first use. One that stopped on an error is replaced: its thread has left the
         * request already (the error is what woke it), so the new one is still the only reader.
         */
        fun of(port: UsbSerialPort): PortReader = synchronized(readers) {
            readers[port]?.takeIf { it.alive }?.let { return it }
            val r = PortReader(pumps(port))
            readers[port] = r
            r.pump.start(r::deliver, r::failed)
            r
        }

        /** Readers started and not released yet (the tests check nothing is left behind). */
        internal val count: Int get() = synchronized(readers) { readers.size }

        /**
         * After UsbSerialPort.close() (it cancels the parked request, so the thread wakes): stops the port's reader and
         * waits up to [waitMs] for its thread to end. False if it still runs then. Not on the main thread.
         */
        fun release(port: UsbSerialPort, waitMs: Long = 500): Boolean {
            val r = synchronized(readers) { readers.remove(port) } ?: return true
            r.released = true
            r.user = null
            r.pump.stop()
            return r.pump.join(waitMs)
        }
    }
}

/** usb-serial's reader, run on a thread of our own so that [join] can tell when it has left the port. */
private class SiomPump(private val port: UsbSerialPort) : PortReader.Pump {
    private var io: SerialInputOutputManager? = null
    private var thread: Thread? = null

    override fun start(onData: (ByteArray) -> Unit, onError: (Exception) -> Unit) {
        val m = SerialInputOutputManager(port, object : SerialInputOutputManager.Listener {
            override fun onNewData(data: ByteArray) = onData(data)
            override fun onRunError(e: Exception) = onError(e)
        })
        // no timeout: a timed read goes through bulkTransfer and loses what arrives between two of them; the parked
        // request hands each USB packet over as it comes (the fast poll's frames every few ms)
        m.readTimeout = 0
        io = m
        thread = Thread(m, "PortReader").apply { isDaemon = true; start() }
    }

    override fun stop() { runCatching { io?.stop() } }

    override fun join(ms: Long): Boolean {
        val t = thread ?: return true
        t.join(ms)
        return !t.isAlive
    }
}

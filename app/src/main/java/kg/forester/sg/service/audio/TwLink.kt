package kg.forester.sg.service.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Message
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.reflect.InvocationTargetException

/** One opening of Topway's TWUtil: the channels asked for and a handler for what comes on them, until [close]. */
internal class TwLink private constructor(private val util: Any, private val tag: String) {
    /** A write as told for the log; [failed] ones are in it already. */
    class Written(val line: String, val failed: Boolean)

    fun write(what: Int, a: Int, b: Int? = null): Written {
        val call = if (b == null) "$what,$a" else "$what,$a,$b"
        val int = Int::class.javaPrimitiveType
        return runCatching {
            if (b == null) util.javaClass.getMethod("write", int, int).invoke(util, what, a)
            else util.javaClass.getMethod("write", int, int, int).invoke(util, what, a, b)
        }.fold({ Written("write $call: $it", false) }, {
            SsmTrace.log("topway: write $call failed: ${why(it)}", keep = true)
            Written("write $call: ${why(it)}", true)
        })
    }

    fun close() = close(util, tag)

    companion object {
        /** The Bluetooth giving the source back ([TopwayBt.leave]); the radio waits for it before taking the source. */
        @Volatile var releasing: Job? = null

        private fun why(e: Throwable) = ((e as? InvocationTargetException)?.targetException ?: e).toString()

        private fun close(util: Any, tag: String) {
            runCatching { util.javaClass.getMethod("removeHandler", String::class.java).invoke(util, tag) }
            runCatching { util.javaClass.getMethod("stop").invoke(util) }
            runCatching { util.javaClass.getMethod("close").invoke(util) }
        }

        /** The open on its own thread with a limit; the mark stays if it doesn't come back, so a hang isn't repeated. */
        suspend fun open(ctx: Context, tag: String, channels: ShortArray, limitMs: Long, said: (String) -> Unit, onMessage: (Message) -> Unit): TwLink? {
            val done = CompletableDeferred<Any?>()
            TwMark.begin(ctx)
            val t = Thread({
                var util: Any? = null
                try {
                    val cls = Class.forName(TW_CLASS)
                    util = cls.getConstructor(Int::class.javaPrimitiveType).newInstance(1)
                    val code = cls.getMethod("open", ShortArray::class.java).invoke(util, channels) as? Int
                    said("open: $code")
                    if (code != 0) {
                        SsmTrace.log("topway: open answered $code, $tag left alone", keep = true)
                        util = null
                    } else {
                        val h = object : Handler(Looper.getMainLooper()) { override fun handleMessage(msg: Message) { onMessage(msg) } }
                        cls.getMethod("start").invoke(util)
                        cls.getMethod("addHandler", String::class.java, Handler::class.java).invoke(util, tag, h)
                    }
                } catch (e: Throwable) {
                    said("open: ${why(e)}")
                    SsmTrace.log("topway: open failed: ${why(e)}", keep = true)
                    util?.let { close(it, tag) }
                    util = null
                }
                TwMark.end(ctx)
                // nobody waits any more: what was opened is closed here
                if (!done.complete(util)) util?.let { close(it, tag) }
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
                    else withContext(NonCancellable) { done.await() }?.let { close(it, tag) }
                }
            }
            return got?.let { TwLink(it, tag) }
        }
    }
}

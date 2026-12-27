package kg.forester.sg.service

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.HandlerThread
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** How loud the buttons' click is, in dB of full scale: both well under loud music (it used to play at full scale). */
enum class TapLevel(val id: String, val title: String, val db: Int) {
    QUIET("quiet", "Тихий", -24), NORMAL("normal", "Обычный", -12);

    val gain: Float get() = 10f.pow(db / 20f)

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

/** The click itself: a short soft tick worked out here, its peak at full scale so that [TapLevel] says how loud it comes out. */
object TapTick {
    const val RATE = 44_100
    const val MS = 15

    fun pcm(): ShortArray {
        val n = RATE * MS / 1000
        val raw = DoubleArray(n) { i ->
            val t = i.toDouble() / RATE
            // up in 1 ms and down to nothing by the end: no step at either edge, which is what makes a click harsh
            val edge = min(1.0, t / 0.001) * (1 - i.toDouble() / (n - 1))
            edge * exp(-t / 0.003) * (sin(2 * PI * 1400 * t) + 0.3 * sin(2 * PI * 2900 * t))
        }
        val peak = raw.maxOf { abs(it) }
        return ShortArray(n) { (raw[it] / peak * Short.MAX_VALUE).roundToInt().toShort() }
    }

    /** [pcm] as a mono 16-bit WAV file, for SoundPool. */
    fun wav(pcm: ShortArray = pcm()): ByteArray {
        val data = pcm.size * 2
        val b = java.nio.ByteBuffer.allocate(44 + data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        pcm.forEach { b.putShort(it) }
        return b.array()
    }
}

/**
 * What a button's tap does to the sound, apart from Android. [tap] costs the tapping thread one flag and one post;
 * the play and stop calls run on the thread [post] goes to, since on older units SoundPool.play builds its audio track
 * on the spot. A new tap stops the one before, so taps restart the click rather than stack, and there is no more than
 * one click per [GAP_MS]. [now] in ms.
 */
class TapPlayer(
    private val out: Out, private val post: (Runnable) -> Unit, on: Boolean, startLevel: TapLevel = TapLevel.NORMAL,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    interface Out {
        /** The stream started, 0 when it could not start. */
        fun play(gain: Float): Int
        fun stop(stream: Int)
    }

    @Volatile var enabled = on
    @Volatile var level = startLevel
    @Volatile var ready = false
    private var last: Long? = null
    private var stream = 0

    private val once = Runnable {
        if (ready) {
            if (stream != 0) out.stop(stream)
            stream = out.play(level.gain)
        }
    }

    fun tap() {
        if (!enabled) return
        val t = now()
        last?.let { if (t - it < GAP_MS) return }
        last = t
        post(once)
    }

    /** A level just picked, heard at once: the tap on its button has clicked in the old one. */
    fun preview() {
        if (enabled) post(once)
    }

    companion object { const val GAP_MS = 80L }
}

/**
 * The buttons' click: one SoundPool with one stream, loaded once off the main thread. It asks for no audio focus and
 * plays as sonification, so music is neither paused nor ducked.
 */
object TapSound {
    @Volatile private var player: TapPlayer? = null

    fun init(ctx: Context, on: Boolean, level: TapLevel) {
        if (player != null) return
        val handler = Handler(HandlerThread("tap-sound").apply { start() }.looper)
        var pool: SoundPool? = null
        var id = 0
        var logged = 0
        var silent = false
        val p = TapPlayer(object : TapPlayer.Out {
            override fun play(gain: Float): Int {
                val unit = kg.forester.sg.service.audio.AudioPlatforms.known()?.bt as? kg.forester.sg.service.audio.BtVoicePath
                // a unit that gives up its radio or the phone's music for any sound of an app: a silent button is the lesser loss
                if (unit?.yieldsToSounds == true && runCatching { unit.ownPlays() }.getOrDefault(false)) {
                    if (!silent) { silent = true; kg.forester.sg.ssm.SsmTrace.log("tap: no clicks while the unit's own source plays", keep = true) }
                    return 0
                }
                // the first clicks of a run in a sent log: a unit source ("fyt: source …") changing right after one
                // would say the head unit reacts to any Android sound, focus or not
                if (logged < 3) { logged++; kg.forester.sg.ssm.SsmTrace.log("tap: click, no focus (unit source ${Fyt.appId.value})", keep = true) }
                AudioWatch.act("tap click")
                val stream = pool?.play(id, gain, gain, 1, 0, 1f) ?: 0
                // only the log: on NWD units any sound of ours may stop the phone's music
                if (stream != 0) runCatching { unit?.ourSound("click") }
                return stream
            }
            override fun stop(stream: Int) { pool?.stop(stream) }
        }, { handler.post(it) }, on, level)
        player = p
        handler.post {
            // a unit whose audio can't do this just has silent buttons
            runCatching {
                val tick = File(ctx.applicationContext.cacheDir, "tap-tick.wav").apply { writeBytes(TapTick.wav()) }
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                pool = SoundPool.Builder().setMaxStreams(1).setAudioAttributes(attrs).build().apply {
                    setOnLoadCompleteListener { _, _, status -> p.ready = status == 0 }
                    id = load(tick.path, 1)
                }
            }
        }
    }

    fun setEnabled(on: Boolean) { player?.enabled = on }

    fun setLevel(level: TapLevel) { player?.level = level }

    fun tap() { player?.tap() }

    fun preview() { player?.preview() }
}

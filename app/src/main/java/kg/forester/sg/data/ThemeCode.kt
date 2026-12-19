package kg.forester.sg.data

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * A theme as a code to send: «CPT1:» + base64url(1 byte of flags + raw DEFLATE of [ThemeSpec.format]) + «.» + base64url of
 * the CRC32's low 24 bits, the same make as a preset's «CPP1:» code ([PresetCodec]), so the same QR, clipboard hint and
 * messengers carry it. A picture never travels in a code: only in a .cptheme file ([file]), as a preset's does.
 */
object ThemeCode {
    const val PREFIX = "CPT1:"
    const val MAX_CODE = 4096
    const val MAX_JSON = 16 * 1024
    const val FILE_EXT = "cptheme"

    sealed interface Decoded {
        data class Ok(val theme: ThemeSpec) : Decoded
        /** No «CPT1:» in the text. */
        object NoCode : Decoded
        /** Cut short, changed, or not a theme. */
        object Damaged : Decoded
    }

    /** The code of [t], with its pictures left at home ([ThemeSpec.portable]). */
    fun encode(t: ThemeSpec): String = pack(t.portable().format())

    fun pack(json: String): String {
        val d = Deflater(9, true)
        d.setInput(json.toByteArray(Charsets.UTF_8))
        d.finish()
        val out = ByteArrayOutputStream()
        out.write(0)
        val buf = ByteArray(1024)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        val payload = out.toByteArray()
        return PREFIX + Base64Url.encode(payload) + "." + Base64Url.encode(crc(payload))
    }

    private fun crc(b: ByteArray): ByteArray {
        val c = CRC32().apply { update(b) }.value
        return byteArrayOf((c shr 16).toByte(), (c shr 8).toByte(), c.toByte())
    }

    /** True when [text] holds a theme's code rather than a preset's, wherever in it. */
    fun isTheme(text: String): Boolean = text.contains(PREFIX)

    /** The code's body and check anywhere in [text], broken over lines or quoted; empty when cut or mixed with other text. */
    private fun extract(text: String): Pair<String, String>? {
        val at = text.indexOf(PREFIX)
        if (at < 0) return null
        val body = StringBuilder()
        var i = at + PREFIX.length
        while (i < text.length && text[i] != '.') {
            val c = text[i]
            if (Base64Url.isDigit(c)) body.append(c) else if (!c.isWhitespace()) return "" to ""
            if (body.length > MAX_CODE) return "" to ""
            i++
        }
        if (i >= text.length) return "" to ""
        i++
        val check = StringBuilder()
        while (i < text.length && check.length < 4) {
            val c = text[i]
            if (Base64Url.isDigit(c)) check.append(c) else if (!c.isWhitespace()) break
            i++
        }
        return body.toString() to check.toString()
    }

    /**
     * Back from a code. A theme from a later version still comes in: what this one doesn't know is left out. It comes with a
     * new id (it is a copy of someone's theme here) and as from outside ([ThemeSpec.fromOutside]).
     */
    fun decode(text: String, newId: String = ThemeSpec.newId()): Decoded {
        val (body, check) = extract(text) ?: return Decoded.NoCode
        if (body.isEmpty() || body.length > MAX_CODE || check.length != 4) return Decoded.Damaged
        val payload = Base64Url.decode(body) ?: return Decoded.Damaged
        val sum = Base64Url.decode(check) ?: return Decoded.Damaged
        if (payload.isEmpty() || !sum.contentEquals(crc(payload))) return Decoded.Damaged
        val json = inflate(payload, 1) ?: return Decoded.Damaged
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return Decoded.Damaged
        if (o.has("id")) o.put("id", newId)
        val t = ThemeSpec.fromJson(o) ?: return Decoded.Damaged
        return Decoded.Ok(t.fromOutside())
    }

    private fun inflate(b: ByteArray, from: Int): String? {
        val inf = Inflater(true)
        return try {
            inf.setInput(b.copyOfRange(from, b.size) + 0)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) return null
                out.write(buf, 0, n)
                if (out.size() > MAX_JSON) return null
            }
            out.toString("UTF-8")
        } catch (_: Exception) {
            null
        } finally {
            inf.end()
        }
    }

    /** The message sent with a code: a line a person reads, then the code. */
    fun message(t: ThemeSpec): String = "Тема CarPulse «${t.name}»:\n" + encode(t)

    /**
     * A .cptheme file: the message, and the picture of the theme's first screen with one ([picture], the file's bytes) the
     * way a .cpreset carries its own ([PresetFile]). That picture's look is marked so the receiver puts it back on.
     */
    fun file(t: ThemeSpec, picture: ByteArray?): String {
        val withPicture = picture != null && t.files.isNotEmpty()
        val shared = if (withPicture) {
            val first = t.files.first()
            t.copy(looks = t.looks.mapValues { (_, l) -> if (l.file == first) l.copy(bg = PICTURE_IN_FILE) else l.portable() })
        } else t.portable()
        return PresetFile.write("Тема CarPulse «${t.name}»:\n" + pack(shared.format()), if (withPicture) picture else null)
    }

    /** What a .cptheme brought: the theme, and the picture its marked looks are to use once saved here. */
    class FromFile(val theme: ThemeSpec, val picture: ByteArray?, val pictureDamaged: Boolean)

    /** Reads a .cptheme; null when there is no theme in it. The looks marked for the picture stay marked: see [withPicture]. */
    fun readFile(text: String, newId: String = ThemeSpec.newId()): FromFile? {
        val parts = PresetFile.read(text)
        val code = parts.text
        if (extract(code) == null) return null
        val (body, check) = extract(code)!!
        if (body.isEmpty() || check.length != 4) return null
        val payload = Base64Url.decode(body) ?: return null
        val sum = Base64Url.decode(check) ?: return null
        if (payload.isEmpty() || !sum.contentEquals(crc(payload))) return null
        val o = inflate(payload, 1)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        if (o.has("id")) o.put("id", newId)
        val t = ThemeSpec.fromJson(o) ?: return null
        // the marker passes BoardLook.parse as «u» would not: it is read before, from the raw looks
        val marked = o.optJSONObject("looks")?.let { l -> l.keys().asSequence().filter { l.optString(it).contains("bg=$PICTURE_IN_FILE") }.toSet() }.orEmpty()
        val looks = t.looks.mapValues { (k, l) -> if (k in marked) l.copy(bg = PICTURE_IN_FILE) else l.fromOutside() }
        return FromFile(t.copy(looks = looks), parts.image, parts.damaged)
    }

    /** The marked looks pointed at [file], the picture saved here; the others as from outside. Without a file: left behind. */
    fun withPicture(t: ThemeSpec, file: String?): ThemeSpec = t.copy(looks = t.looks.mapValues { (_, l) ->
        if (l.bg == PICTURE_IN_FILE) (if (file != null) l.copy(bg = BoardLook.FILE + file) else l.copy(bg = BoardLook.OWN_ELSEWHERE)) else l
    })

    /** A look's background that is the picture in the same file. */
    const val PICTURE_IN_FILE = "p"
}

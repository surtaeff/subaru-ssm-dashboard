package kg.forester.sg.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kg.forester.sg.ssm.SsmTrace
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.TimeZone

/**
 * Station names and logos for the radio: there is no open list of FM frequencies by city for the CIS, so the
 * logos come from radio-browser.info (an open, community-kept catalogue of stations) by the station's name in
 * the car's country, and the driver tells once which station sits on a frequency (it is remembered per country).
 * Lists and pictures are cached in the app's files, so a known station shows its logo without the internet.
 */
object RadioLogos {
    /** [url] is the stream (internet radio), [id] radio-browser's station uuid; both empty for an FM name. */
    data class Station(val name: String, val logo: String, val url: String = "", val id: String = "", val tags: String = "") {
        fun json(): JSONObject = JSONObject().put("n", name).put("l", logo).put("u", url).put("i", id).put("t", tags)

        companion object {
            fun of(o: JSONObject) = Station(o.getString("n"), o.optString("l"), o.optString("u"), o.optString("i"), o.optString("t"))
        }
    }

    /** The CIS countries offered in the station picker. */
    val COUNTRIES = linkedMapOf(
        "RU" to "Россия", "KZ" to "Казахстан", "KG" to "Кыргызстан", "BY" to "Беларусь", "UZ" to "Узбекистан",
        "TJ" to "Таджикистан", "AM" to "Армения", "AZ" to "Азербайджан", "GE" to "Грузия", "MD" to "Молдова", "UA" to "Украина",
    )

    private val ZONES = mapOf(
        "Asia/Bishkek" to "KG", "Europe/Minsk" to "BY", "Asia/Tashkent" to "UZ", "Asia/Samarkand" to "UZ", "Asia/Dushanbe" to "TJ",
        "Asia/Yerevan" to "AM", "Asia/Baku" to "AZ", "Asia/Tbilisi" to "GE", "Europe/Chisinau" to "MD", "Europe/Kiev" to "UA",
        "Europe/Kyiv" to "UA", "Asia/Ashgabat" to "TM", "Asia/Almaty" to "KZ", "Asia/Aqtobe" to "KZ", "Asia/Aqtau" to "KZ",
        "Asia/Atyrau" to "KZ", "Asia/Qyzylorda" to "KZ", "Asia/Oral" to "KZ", "Asia/Qostanay" to "KZ",
    )

    /** The driver's choice, else the mobile network's country, else the time zone (head units often run in English). */
    fun country(ctx: Context): String {
        prefs(ctx).getString("country", null)?.let { return it }
        val net = runCatching {
            (ctx.getSystemService(Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager).networkCountryIso.uppercase()
        }.getOrNull()
        if (!net.isNullOrBlank() && net in COUNTRIES) return net
        val tz = TimeZone.getDefault().id
        ZONES[tz]?.let { return it }
        val loc = java.util.Locale.getDefault().country.uppercase()
        return if (loc in COUNTRIES) loc else "RU"
    }

    fun setCountry(ctx: Context, cc: String) { prefs(ctx).edit().putString("country", cc).apply() }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("radio", Context.MODE_PRIVATE)

    // --- which station sits on a frequency -----------------------------------------------------------------

    /** The station the driver put on [freqText] ("101.70") in [cc]. */
    fun named(ctx: Context, cc: String, freqText: String): Station? =
        prefs(ctx).getString("st:$cc:$freqText", null)?.let { s ->
            runCatching { JSONObject(s).let { Station(it.getString("n"), it.optString("l")) } }.getOrNull()
        }

    fun setNamed(ctx: Context, cc: String, freqText: String, st: Station?) {
        val e = prefs(ctx).edit()
        if (st == null) e.remove("st:$cc:$freqText") else e.putString("st:$cc:$freqText", JSONObject().put("n", st.name).put("l", st.logo).toString())
        e.apply()
    }

    /** Every frequency named in [cc], for the marks on the scale: "101.70" → station. */
    fun allNamed(ctx: Context, cc: String): Map<String, Station> = prefs(ctx).all.mapNotNull { (k, v) ->
        if (!k.startsWith("st:$cc:") || v !is String) return@mapNotNull null
        runCatching { k.removePrefix("st:$cc:") to JSONObject(v).let { Station(it.getString("n"), it.optString("l")) } }.getOrNull()
    }.toMap()

    // --- the catalogue -------------------------------------------------------------------------------------

    /**
     * The catalogue's servers. de1 and fi1 are those it lists itself (/json/servers, looked at 2026-12-25; fi1 had no DNS
     * record in November and is back). at1 is not in that list but answers, and stands with another hosting company than
     * those two, so it is the second one: a network that cuts one company's servers off may let the other's through.
     * all.api is the round-robin name of whatever is current, for the day the others change. de1 and fi1 answer plain http too.
     */
    private val SERVERS = listOf("de1", "at1", "fi1", "all").map { "$it.api.radio-browser.info" }
    /** The server that answered last: asked first. */
    @Volatile private var good: String? = null

    /** No new server is asked after this long: the driver waits before the panel. */
    private const val BUDGET_MS = 20_000L

    /** The server was reached, its answer didn't come or broke off after [got] bytes. */
    internal class CutOff(val got: Int, cause: Throwable) : java.io.IOException("answer cut off after $got bytes", cause)

    /** Something else answered in the catalogue's place: a Wi-Fi login page, a provider's notice. */
    internal class NotCatalogue(size: Int) : java.io.IOException("not the catalogue's answer, $size chars")

    /**
     * Opens [url] following redirects, http → https ones too (HttpURLConnection stops at those). [alone]: on a connection of
     * its own, not one kept from the request before.
     */
    private fun open(url: String, alone: Boolean = false): HttpURLConnection {
        var u = url
        repeat(5) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", "CarPulse/0.9 (github.com/surtaeff/subaru-ssm-dashboard)")
            if (alone) c.setRequestProperty("Connection", "close")
            c.connectTimeout = 6000; c.readTimeout = 8000
            c.instanceFollowRedirects = false
            c.connect()
            val code = try { c.responseCode } catch (e: java.io.IOException) { c.disconnect(); throw CutOff(0, e) }
            if (code !in 300..399) return c
            u = URL(URL(u), c.getHeaderField("Location") ?: return c).toString()
            c.disconnect()
        }
        error("too many redirects")
    }

    /** The catalogue's answer whole; how much of it came is in the failure ([CutOff]). */
    private fun text(url: String): String {
        val c = open(url, alone = true)
        try {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            c.inputStream.use { s ->
                while (true) {
                    val n = try { s.read(buf) } catch (e: java.io.IOException) { throw CutOff(out.size(), e) }
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
            return out.toString("UTF-8").also { if (!looksRight(it)) throw NotCatalogue(it.length) }
        } finally {
            c.disconnect()
        }
    }

    /** JSON, or the m3u of the short list. */
    internal fun looksRight(text: String): Boolean = text.trimStart { it.isWhitespace() || it == '\uFEFF' }.let {
        it.startsWith("[") || it.startsWith("{") || it.startsWith("#EXTM3U")
    }

    /**
     * The catalogue failed: [message] is what the panel shows (Russian, see [failureText]), the log has the rest. [cut]: a
     * server was reached and the answer broke off, a short one may get through.
     */
    class CatalogueFailure(message: String, val cut: Boolean = false) : Exception(message)

    /** The answer was no catalogue: a Wi-Fi login page in its place, a cut-off download. */
    private const val UNREADABLE = "Каталог станций прислал непонятный ответ. Проверьте интернет и нажмите Повторить"

    /** What Android says of the network: none at all, one it has checked reaches the internet, anything else. */
    internal enum class Net { NONE, UNKNOWN, WORKS }

    private fun net(ctx: Context?): Net {
        if (ctx == null) return Net.UNKNOWN
        return runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            when {
                caps == null -> Net.NONE
                caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> Net.WORKS
                else -> Net.UNKNOWN
            }
        }.getOrDefault(Net.UNKNOWN)
    }

    /**
     * [path] from the first server that answers. When none does over https, and https failed on the connection's
     * security or the unit is older than Android 7.1 (hvte62's Android 6 unit still had «Не удалось открыть каталог
     * станций» on beta14, with the Let's Encrypt roots added), the same servers over plain http: the catalogue is
     * public, and a station's stream is checked by playing it anyway. Why each try failed goes to the log in one line,
     * and the panel gets the reason in words ([failureText]).
     */
    private fun fetch(ctx: Context?, path: String): Result<String> {
        val why = ArrayList<String>()
        val errors = ArrayList<Throwable>()
        fun ask(scheme: String): String? {
            val t0 = android.os.SystemClock.elapsedRealtime()
            var cut = 0
            for (host in SERVERS.sortedByDescending { it == good }) {
                // two servers reached and both answers broken off: it is the way there, not the server
                if (cut >= 2 || android.os.SystemClock.elapsedRealtime() - t0 > BUDGET_MS) break
                try {
                    return text("$scheme://$host$path").also { good = host }
                } catch (e: Exception) {
                    errors += e
                    if (e is CutOff) cut++
                    why += (if (scheme == "http") "http " else "") + "${host.substringBefore('.')} ${reason(e)}"
                }
            }
            return null
        }
        ask("https")?.let { return Result.success(it) }
        // an answer that came in part came through https all right: http would break off the same way
        if (errors.none { it is CutOff && it.got > 0 } && plainHttpDue(android.os.Build.VERSION.SDK_INT, errors)) {
            val https = why.joinToString("; ")
            ask("http")?.let {
                SsmTrace.log("radio: catalogue over http from ${good?.substringBefore('.')}, https failed: $https", keep = true)
                return Result.success(it)
            }
        }
        val network = net(ctx)
        SsmTrace.log("radio: catalogue failed ${path.substringBefore('?')} (sdk ${android.os.Build.VERSION.SDK_INT}, network ${network.name.lowercase()}): ${why.joinToString("; ")}", keep = true)
        return Result.failure(CatalogueFailure(failureText(errors, network), cut = errors.any { it is CutOff }))
    }

    private fun chainOf(e: Throwable) = generateSequence(e) { it.cause }.take(8).toList()

    private fun tlsTrouble(e: Throwable) = chainOf(e).any { it is javax.net.ssl.SSLException || it is java.security.cert.CertificateException ||
        it is java.security.GeneralSecurityException }

    /** Plain http after https: on an old Android (no current roots of its own), or when https failed on its security. */
    internal fun plainHttpDue(sdk: Int, errors: List<Throwable>): Boolean = errors.isNotEmpty() && (sdk < 25 || errors.any(::tlsTrouble))

    /** The connection was dropped by someone on the way: in the middle of a TLS handshake that is an SSLException too. */
    private fun dropped(e: Throwable) = chainOf(e).any { c ->
        c.message.orEmpty().lowercase().let { "reset" in it || "closed by peer" in it || "unexpected end of stream" in it || "broken pipe" in it }
    }

    /** What the panel says when no server gave the catalogue, by the most telling of the failures; [net]: see [Net]. */
    internal fun failureText(errors: List<Throwable>, net: Net = Net.UNKNOWN): String {
        val all = errors.flatMap(::chainOf)
        return when {
            all.any { it is java.security.cert.CertificateExpiredException || it is java.security.cert.CertificateNotYetValidException } ->
                "Каталог станций не открылся: сертификат сервера не подходит к дате на магнитоле. Проверьте дату и время"
            errors.any { it is NotCatalogue } -> UNREADABLE
            errors.any { it is CutOff && it.got > 0 || dropped(it) } ->
                "Каталог станций не открылся: связь с radio-browser.info обрывается. Попробуйте другую сеть, например раздачу с телефона"
            errors.any(::tlsTrouble) -> "Каталог станций не открылся: магнитола не приняла защищённое соединение с сервером radio-browser.info. Проверьте дату и время"
            net == Net.NONE && all.isNotEmpty() -> "Магнитола не в сети, каталог станций не открыть. Включите Wi-Fi или раздачу с телефона"
            net == Net.WORKS && errors.any(::unreachable) -> "Интернет есть, но каталог станций radio-browser.info не отвечает. Попробуйте позже или через другую сеть"
            all.isNotEmpty() && errors.all { e -> chainOf(e).any { it is java.net.UnknownHostException } } ->
                "Каталог станций не открылся: сервер radio-browser.info не находится. Проверьте интернет"
            all.any { it is java.net.SocketTimeoutException } -> "Каталог станций не открылся: сервер radio-browser.info не отвечает"
            all.any { it is java.net.ConnectException || it is java.net.NoRouteToHostException } -> "Каталог станций не открылся: нет связи с сервером radio-browser.info"
            all.any { it is java.io.FileNotFoundException || it.message.orEmpty().contains("HTTP") } -> "Каталог станций не открылся: сервер ответил ошибкой, попробуйте позже"
            else -> "Не удалось открыть каталог станций"
        }
    }

    /** No answer of any kind: the name isn't found, nobody there, silence. */
    private fun unreachable(e: Throwable) = chainOf(e).any { it is java.net.UnknownHostException || it is java.net.SocketTimeoutException ||
        it is java.net.ConnectException || it is java.net.NoRouteToHostException }

    /**
     * "SSLHandshakeException: … ← CertPathValidatorException: Trust anchor for certification path not found."
     * For the exchange log only: the panel shows Failure.text, never this.
     */
    internal fun reason(e: Throwable): String = generateSequence(e) { it.cause }.take(3)
        .joinToString(" ← ") { c -> c.javaClass.simpleName + ": " + c.message.orEmpty().take(90) }

    private fun get(path: String): String? = fetch(null, path).getOrNull()

    /**
     * What the panel shows: the stations, and when the catalogue could not be read, why (else "nothing found" is true);
     * stations with an [error] are the list of an earlier day. [short]: only the first [SHORT], without logos.
     */
    class Loaded(val stations: List<Station>, val error: Throwable? = null, val short: Boolean = false)

    /** A logo that is the station's own picture, not a catalogue site's generic icon. */
    private fun goodLogo(url: String) = url.startsWith("http") && !url.contains("radiomap.eu/2015/images/icon") && !url.endsWith("favicon.ico")

    private fun key(name: String) = name.lowercase().replace(Regex("[^a-zа-яё0-9]"), "")

    private fun tidy(name: String) = name.replace(Regex("\\s*\\(.*?\\)\\s*$"), "")

    /** [needLogo]: only stations with a real logo (for naming FM stations); streams are kept without one too. */
    private fun parse(text: String, needLogo: Boolean = true): List<Station> {
        val a = JSONArray(text)
        val out = LinkedHashMap<String, Station>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val name = o.optString("name").trim()
            val logo = o.optString("favicon").trim().takeIf(::goodLogo).orEmpty()
            if (name.isEmpty() || (needLogo && logo.isEmpty())) continue
            // one entry per station (the catalogue has a stream per city and quality)
            val k = key(name).take(14)
            if (k.isNotEmpty() && k !in out) out[k] = Station(
                tidy(name), logo,
                o.optString("url_resolved").ifEmpty { o.optString("url") }, o.optString("stationuuid"), o.optString("tags").take(60),
            )
        }
        return out.values.toList()
    }

    /** The catalogue's m3u ("#RADIOBROWSERUUID:…", "#EXTINF:1,<name>", the stream): the same stations, no logos or tags. */
    internal fun m3uStations(text: String): List<Station> {
        val out = LinkedHashMap<String, Station>()
        var id = ""
        var name = ""
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            when {
                l.startsWith("#RADIOBROWSERUUID:") -> id = l.substringAfter(':')
                l.startsWith("#EXTINF:") -> name = l.substringAfter(',', "").trim()
                l.startsWith("http") -> {
                    val k = key(name).take(14)
                    if (k.isNotEmpty() && k !in out) out[k] = Station(tidy(name), "", l, id)
                    id = ""; name = ""
                }
            }
        }
        return out.values.toList()
    }

    private const val DAY_MS = 86_400_000L
    private const val ORDER = "order=votes&reverse=true&hidebroken=true"

    /**
     * The country's 300 stations are 350 KB of JSON (the servers don't compress), and some mobile networks in Russia stop a
     * connection to a foreign hosting company after some 16 KB: the server is reached and the list never ends. Then this
     * many from the m3u, 6 KB, on a connection of its own.
     */
    private const val SHORT = 40
    /** How long a short list, and the knowledge that long answers don't get through, are good for. */
    private const val SHORT_MS = 30 * 60_000L
    @Volatile private var cutAt = 0L
    private fun cutLately() = cutAt != 0L && android.os.SystemClock.elapsedRealtime() - cutAt < SHORT_MS

    /** [what]: the request after "stations/", up to its ? or &. */
    private fun whole(ctx: Context, what: String, limit: Int): Result<String> =
        fetch(ctx, "/json/stations/$what$ORDER&limit=$limit").onFailure { if ((it as? CatalogueFailure)?.cut == true) cutAt = android.os.SystemClock.elapsedRealtime() }

    private fun short(ctx: Context, what: String): List<Station>? =
        fetch(ctx, "/m3u/stations/$what$ORDER&limit=$SHORT").getOrNull()?.let(::m3uStations)?.takeIf { it.isNotEmpty() }
            ?.also { SsmTrace.log("radio: short list of ${it.size} instead of the whole one", keep = true) }

    private fun ofCountry(cc: String) = "bycountrycodeexact/$cc?"
    private fun wholeFile(ctx: Context, cc: String) = File(ctx.filesDir, "radio/popular_$cc.json")
    private fun shortFile(ctx: Context, cc: String) = File(ctx.filesDir, "radio/short_$cc.json")
    private fun fresh(f: File, ms: Long) = f.exists() && System.currentTimeMillis() - f.lastModified() < ms

    /** Through a second file: the ignition going off in the middle left half a list in place of the good one. */
    private fun save(f: File, text: String) {
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
        }.onFailure { SsmTrace.log("radio: list not saved: $it", keep = true) }
    }

    private fun savedWhole(ctx: Context, cc: String, needLogo: Boolean = false): List<Station>? =
        wholeFile(ctx, cc).takeIf { it.exists() }?.let { f -> runCatching { parse(f.readText(), needLogo) }.getOrNull() }

    private fun savedShort(ctx: Context, cc: String): List<Station>? = shortFile(ctx, cc).takeIf { it.exists() }?.let { f ->
        runCatching { JSONArray(f.readText()).let { a -> List(a.length()) { Station.of(a.getJSONObject(it)) } } }.getOrNull()
    }

    /** The list of [cc] kept from before, for the panel while the catalogue is asked; null when there is none. Blocking. */
    fun kept(ctx: Context, cc: String): List<Station>? = savedWhole(ctx, cc) ?: savedShort(ctx, cc)

    /** The country's most listened stations with a logo, cached for a week. Blocking. */
    fun popular(ctx: Context, cc: String): List<Station> {
        if (fresh(wholeFile(ctx, cc), 7 * DAY_MS)) savedWhole(ctx, cc, needLogo = true)?.let { return it }
        val text = if (cutLately()) null else whole(ctx, ofCountry(cc), 300).getOrNull()
        // read before it is kept: an answer that isn't the catalogue's took the good list's place and the app down with it
        val list = text?.let { runCatching { parse(it) }.getOrNull() } ?: return savedWhole(ctx, cc, needLogo = true).orEmpty()
        save(wholeFile(ctx, cc), text)
        return list
    }

    /** "101.70" → the ways a name may carry it: "101.7", "101,7", "101.70". */
    private fun freqForms(freqText: String): List<String> {
        val short = freqText.trimEnd('0').trimEnd('.')
        return listOf(freqText, short, short.replace('.', ',')).distinct()
    }

    private fun hasFreq(name: String, freqText: String) = freqForms(freqText).any { f ->
        Regex("(^|[^0-9.,])" + Regex.escape(f) + "($|[^0-9])").containsMatchIn(name)
    }

    /** A station of [cc] whose catalogue name carries the frequency ("Русское радио Минск 98.9 FM"). Blocking. */
    fun byFrequency(ctx: Context, cc: String, freqText: String): Station? =
        popular(ctx, cc).firstOrNull { hasFreq(it.name, freqText) }

    /** [list] with the stations naming [freqText] first. */
    fun withFreqFirst(list: List<Station>, freqText: String): List<Station> = list.sortedBy { if (hasFreq(it.name, freqText)) 0 else 1 }

    /** Internet radio of [cc]: the most listened streams, cached for a day. Blocking. */
    fun streams(ctx: Context, cc: String): Loaded {
        val old = savedWhole(ctx, cc)
        if (old != null && fresh(wholeFile(ctx, cc), DAY_MS)) return Loaded(old)
        if (old == null && fresh(shortFile(ctx, cc), SHORT_MS)) savedShort(ctx, cc)?.let { return Loaded(it, short = true) }
        val text = whole(ctx, ofCountry(cc), 300).getOrElse { e ->
            // the list of an earlier day, if there is one, is better than a short one
            if (old == null && (e as? CatalogueFailure)?.cut == true) short(ctx, ofCountry(cc))?.let { l ->
                save(shortFile(ctx, cc), JSONArray(l.map { it.json() }).toString())
                return Loaded(l, short = true)
            }
            return Loaded(kept(ctx, cc).orEmpty(), e)
        }
        // not the catalogue's JSON: not cached, and said as a failure
        val list = runCatching { parse(text, needLogo = false) }.getOrElse { e ->
            SsmTrace.log("radio: catalogue answer unreadable: ${reason(e)}", keep = true)
            return Loaded(kept(ctx, cc).orEmpty(), CatalogueFailure(UNREADABLE))
        }
        save(wholeFile(ctx, cc), text)
        return Loaded(list)
    }

    /** Streams by name, anywhere. Blocking. */
    fun search(ctx: Context, query: String): Loaded {
        val what = "search?name=${URLEncoder.encode(query, "UTF-8")}&"
        // long answers broke off a moment ago: straight to the short one, the driver is typing
        val cut = cutLately()
        if (cut) short(ctx, what)?.let { return Loaded(it, short = true) }
        val text = whole(ctx, what, 60).getOrElse { e ->
            if (!cut && (e as? CatalogueFailure)?.cut == true) short(ctx, what)?.let { return Loaded(it, short = true) }
            return Loaded(emptyList(), e)
        }
        return runCatching { Loaded(parse(text, needLogo = false)) }.getOrElse { Loaded(emptyList(), CatalogueFailure(UNREADABLE)) }
    }

    /** Tells the catalogue a station was played, as it asks apps to (it ranks stations by it). Blocking. */
    fun clicked(id: String) { if (id.isNotEmpty()) get("/json/url/$id") }

    // --- favourite internet stations -----------------------------------------------------------------------

    fun favourites(ctx: Context): List<Station> = runCatching {
        val a = JSONArray(prefs(ctx).getString("inetFavs", "[]"))
        List(a.length()) { Station.of(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun isFavourite(ctx: Context, st: Station) = favourites(ctx).any { it.url == st.url }

    fun setFavourite(ctx: Context, st: Station, on: Boolean) {
        val l = favourites(ctx).filter { it.url != st.url } + if (on) listOf(st) else emptyList()
        prefs(ctx).edit().putString("inetFavs", JSONArray(l.map { it.json() }).toString()).apply()
    }

    /** A station of [cc] by its name (from the tuner's RDS or a preset), or null. Blocking. */
    fun find(ctx: Context, cc: String, name: String): Station? {
        if (name.isBlank()) return null
        popular(ctx, cc).firstOrNull { key(it.name) == key(name) }?.let { return it }
        // in the country first; a network station (Europa Plus in Bishkek) is often listed under another one
        for (where in listOf("&countrycode=$cc", "")) {
            val text = get("/json/stations/search?name=${URLEncoder.encode(name, "UTF-8")}$where&order=votes&reverse=true&limit=10&hidebroken=true")
                ?: continue
            runCatching { parse(text).firstOrNull() }.getOrNull()?.let { return it }
        }
        return null
    }

    /** The logo picture, from the cache or downloaded once. Blocking. */
    fun bitmap(ctx: Context, url: String): Bitmap? {
        if (url.isBlank()) return null
        val f = File(ctx.filesDir, "radio/logo_${url.hashCode().toUInt().toString(16)}")
        if (!f.exists()) runCatching {
            val bytes = open(url).inputStream.use { it.readBytes() }
            if (bytes.size in 200..2_000_000) { f.parentFile?.mkdirs(); f.writeBytes(bytes) }
        }
        return runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull()
    }
}

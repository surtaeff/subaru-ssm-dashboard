package kg.forester.sg.service

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow

/** The next manoeuvre as a navigator shows it in its notification: "300 м", "Поверните направо на ул. Ленина", an arrow. */
data class NavHint(
    val pkg: String,
    val title: String,
    val text: String,
    val sub: String,
    val icon: Bitmap?,
    /** The street of the manoeuvre, when its words name one (see NavText); also inside [text]. */
    val street: String = "",
)

/**
 * Turn hints for the «Приборка с картой» card, read from the navigators' own notifications while they guide
 * (Google Maps, 2GIS and others print the distance, the street and an arrow there). Yandex Maps and Navigator put
 * nothing in the notification's text: it is all in their own layout (titleView with the distance, descriptionView,
 * the arrow in primaryIcon, the time left and of arrival), which is inflated here and read by the names of its
 * views. Another app's map cannot be shown inside this one, its notification can be read: that is the
 * [MediaListener]'s permission, the one the media controls already ask for. Only notifications of navigation apps
 * are looked at; the log gets only which views a layout has, not their words.
 */
object NavGuidance {
    val hint = MutableStateFlow<NavHint?>(null)
    private var key: String? = null

    private val NavApps = setOf(
        "ru.yandex.yandexnavi", "ru.yandex.yandexmaps", "com.google.android.apps.maps", "ru.dublgis.dgismobile",
        "com.waze", "net.osmand.plus", "net.osmand", "com.sygic.aura", "cityguide.probki.net", "app.organicmaps",
        "com.here.app.maps", "com.mapswithme.maps.pro",
    )

    /** A navigator's layout and pictures take long on a weak unit: off the main thread, one after the other. */
    private val worker by lazy { android.os.Handler(android.os.HandlerThread("nav hints").apply { start() }.looper) }

    fun onWorker(block: () -> Unit) { worker.post { runCatching(block) } }

    fun posted(ctx: Context, sbn: StatusBarNotification) = onWorker { read(ctx, sbn) }

    private fun read(ctx: Context, sbn: StatusBarNotification) = runCatching {
        val n = sbn.notification ?: return@runCatching
        if (sbn.packageName !in NavApps && n.category != Notification.CATEGORY_NAVIGATION) return@runCatching
        // guidance runs as an ongoing notification; reviews, offers and traffic news are not
        if (n.flags and Notification.FLAG_ONGOING_EVENT == 0) { diag(sbn.packageName, "not ongoing, skipped"); return@runCatching }
        val ex = n.extras
        fun str(k: String) = ex.getCharSequence(k)?.toString()?.trim().orEmpty()
        // every text the standard templates show: a navigator may print its turn in the big text or the lines only
        var f = kg.forester.sg.data.NavText.Fields(
            title = str(Notification.EXTRA_TITLE).ifEmpty { str(Notification.EXTRA_TITLE_BIG) },
            text = str(Notification.EXTRA_TEXT),
            big = str(Notification.EXTRA_BIG_TEXT),
            sub = str(Notification.EXTRA_SUB_TEXT),
            info = str(Notification.EXTRA_INFO_TEXT),
            summary = str(Notification.EXTRA_SUMMARY_TEXT),
            lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.mapNotNull { it?.toString()?.trim() }.orEmpty(),
        )
        var icon = n.getLargeIcon()?.loadDrawable(ctx)?.let(::bitmapOf)
        val app = kg.forester.sg.data.NavFace.appName(sbn.packageName)
        // nothing in the texts: the navigator's own layout (Yandex)
        if (!f.digits(app) && kg.forester.sg.data.NavText.parts(f, app) == null) fromViews(ctx, sbn.packageName, n)?.let { v ->
            f = kg.forester.sg.data.NavText.Fields(title = v.title, text = v.text, sub = v.sub); icon = v.icon ?: icon
        }
        // the distance, the words, the street and the arrival wherever this navigator puts them (see NavText); one
        // it cannot read but with digits in its title or text goes as before: title the distance, text the words
        val p = kg.forester.sg.data.NavText.parts(f, app)
        if (p == null && !f.digits(app, all = false)) {
            if (sbn.key == key) clear()
            // the fields it has, and which carry digits, for the next look at this navigator: never their words
            if (lastViews.isEmpty()) lastViews = shape(f, n)
            diag(sbn.packageName, "no manoeuvre in it")
            return@runCatching
        }
        key = sbn.key
        if (hint.value == null) diag(sbn.packageName, "manoeuvre read" + if (p == null) " (as before: title, text)" else "", force = true)
        hint.value = if (p == null) NavHint(sbn.packageName, f.title, f.text, f.sub, icon)
            // no distance in it («Вы на месте»): none shown rather than a street's number where the distance goes
            else NavHint(sbn.packageName, p.distance, p.instruction, p.eta.ifEmpty { f.sub }, icon, p.street)
    }

    /**
     * What a notification with no manoeuvre in it is made of, for the log: «title(4) text(17) big(17#) style BigText,
     * 2 actions» (# a field with digits). 2GIS's guidance notification has not been seen yet; its shape is how to read it.
     */
    internal fun shape(f: kg.forester.sg.data.NavText.Fields, n: Notification?): String {
        fun one(name: String, s: String) = if (s.isEmpty()) null else "$name(${s.length}${if (s.any { it.isDigit() }) "#" else ""})"
        val parts = listOfNotNull(one("title", f.title), one("text", f.text), one("big", f.big), one("sub", f.sub),
            one("info", f.info), one("summary", f.summary), f.lines.takeIf { it.isNotEmpty() }?.let { l ->
                "lines(${l.size}${if (l.any { s -> s.any { it.isDigit() } }) "#" else ""})" })
        val style = n?.extras?.getString(Notification.EXTRA_TEMPLATE)?.substringAfterLast('$')?.removeSuffix("Style")
        val actions = n?.actions?.size ?: 0
        return (parts.ifEmpty { listOf("no text") } + listOfNotNull(style?.let { "style $it" }, "$actions actions".takeIf { actions > 0 },
            n?.category?.let { "category $it" })).joinToString(" ")
    }

    private class Views(val title: String, val text: String, val sub: String, val icon: Bitmap?)

    /**
     * The texts and the arrow of a notification drawn in the navigator's own layout: inflated as the shade would,
     * its views read by their resource names (Yandex: titleView "350 м", descriptionView the street, primaryIcon the
     * arrow, remainingDistanceView / remainingTimeView / timeOfArrivalView). Another layout: its texts in order.
     */
    private fun fromViews(ctx: Context, pkg: String, n: Notification): Views? {
        @Suppress("DEPRECATION")
        val rv = n.bigContentView ?: n.contentView ?: n.headsUpContentView ?: return null
        val root = runCatching { rv.apply(ctx, null) }.onFailure { lastViews = "layout failed: $it" }.getOrNull() ?: return null
        val res = runCatching { ctx.packageManager.getResourcesForApplication(pkg) }.getOrNull()
        val texts = LinkedHashMap<String, String>()
        var arrow: Bitmap? = null
        var anyIcon: Bitmap? = null
        fun walk(v: android.view.View) {
            if (v.visibility != android.view.View.VISIBLE) return
            val name = if (v.id > 0 && res != null) runCatching { res.getResourceEntryName(v.id) }.getOrDefault("") else ""
            when (v) {
                is android.view.ViewGroup -> for (i in 0 until v.childCount) walk(v.getChildAt(i))
                is android.widget.TextView -> v.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { texts[name.ifEmpty { "t${texts.size}" }] = it }
                is android.widget.ImageView -> v.drawable?.takeIf { it.intrinsicWidth > 0 }?.let { d ->
                    if (arrow == null && (name.startsWith("primaryIcon") || "maneuver" in name.lowercase())) arrow = bitmapOf(d)
                    // not the app's own little icon in the header
                    else if (anyIcon == null && "title" !in name.lowercase() && "app" !in name.lowercase()) anyIcon = bitmapOf(d)
                }
            }
        }
        walk(root)
        // for the log: which views it has and which carry digits, never their words (streets, places)
        lastViews = texts.entries.joinToString(" ") { (k, v) -> if (v.any { it.isDigit() }) "$k#" else k } + if (arrow != null) " +arrow" else ""
        if (texts.isEmpty()) return null
        val title = texts["titleView"] ?: texts.values.firstOrNull { t -> t.any { it.isDigit() } } ?: texts.values.first()
        val text = texts["descriptionView"] ?: texts.values.firstOrNull { it != title }.orEmpty()
        val sub = listOfNotNull(texts["remainingDistanceView"], texts["remainingTimeView"], texts["timeOfArrivalView"]).joinToString(" · ")
        return Views(title, text, sub, arrow ?: anyIcon)
    }

    /** The views of the last navigator layout read, for [diag]. */
    private var lastViews = ""
    private var diagMs = 0L

    /**
     * One line in the exchange log at most every minute (or [force]d): what became of a navigator's notification,
     * so a driver whose turns don't show can send the log. Views marked # had digits in them.
     */
    private fun diag(pkg: String, what: String, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - diagMs < 60_000) return
        diagMs = now
        kg.forester.sg.ssm.SsmTrace.log("nav hint: $pkg $what" + lastViews.takeIf { it.isNotEmpty() }?.let { " [$it]" }.orEmpty())
        lastViews = ""
    }

    fun removed(sbn: StatusBarNotification) = onWorker {
        if (sbn.key == key) clear()
    }

    /**
     * The listener lost its notification access (the driver took it back in the Android settings mid-route, or the
     * system unbound it): no removal comes for the guidance notification any more, and its last turn stayed on the
     * dashboard for good. After any read still queued, so that one can't bring it back.
     */
    fun disconnected() = onWorker(::forget)

    /** The hint and the notification it came from, forgotten (see [disconnected]). */
    internal fun forget() = clear()

    private fun clear() {
        key = null
        hint.value = null
    }

    private fun bitmapOf(d: android.graphics.drawable.Drawable): Bitmap {
        val side = 128
        val b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, side, side)
        d.draw(android.graphics.Canvas(b))
        return b
    }
}

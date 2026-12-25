package kg.forester.sg.service.audio

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import kg.forester.sg.service.BtAudio
import kg.forester.sg.ssm.SsmTrace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An app with a launcher entry, as far as the choice of the radio needs it. [system]: the firmware's own. */
internal data class LauncherApp(val pkg: String, val cls: String, val system: Boolean)

/** The stock radios of the known families, then the FM apps Android builds bring. */
private val RADIO_APPS = listOf(
    "com.tw.radio", "com.syu.radio", "com.microntek.radio", "com.nwd.radio", "com.ts.radio", "com.spd.radio", "com.hcn.autoradio",
    "com.android.fmradio", "com.caf.fmradio", "com.sprd.fmradio", "com.mediatek.fmradio",
)
/** NavRadio+, a tuner app drivers install on these units: only when the unit's own isn't there. */
private const val NAV_RADIO = "com.navimods.radio"

/**
 * The head unit's own radio among [apps]: a known package, else a firmware app with "radio" in its package name, else
 * one whose [label] says radio. An app the driver installed is not taken by its name: it is internet radio.
 */
internal fun pickRadio(apps: List<LauncherApp>, own: String, label: (LauncherApp) -> String): LauncherApp? {
    val others = apps.filter { it.pkg != own }
    RADIO_APPS.firstNotNullOfOrNull { p -> others.firstOrNull { it.pkg == p } }?.let { return it }
    val stock = others.filter { it.system }
    return stock.firstOrNull { "radio" in it.pkg.lowercase() }
        ?: stock.firstOrNull { a -> label(a).trim().lowercase().let { "радио" in it || "radio" in it || "收音" in it || it == "fm" } }
        ?: others.firstOrNull { it.pkg == NAV_RADIO }
}

/** For the log, which drivers send: of the firmware's packages (name to version) the head-unit families' and the radio-like ones. */
internal fun radioPackages(system: List<Pair<String, String>>): String = system
    .filter { (p, _) -> FAMILY_PREFIXES.any { p.startsWith(it) } || "radio" in p.lowercase() || "tuner" in p.lowercase() || ".fm" in p.lowercase() }
    .sortedBy { it.first }.joinToString(",") { (p, v) -> if (v.isBlank()) p else "$p $v" }

/**
 * The unit's own radio app, opened when its tuner can't be driven from here: the driver asked for the radio and gets it
 * there. One line in the log carries what the next fix needs: the platform, the unit's radio packages, what was tried.
 */
object StockRadio {
    private fun system(i: ApplicationInfo?) = i != null && i.flags and ApplicationInfo.FLAG_SYSTEM != 0

    /** The launcher list and its labels take seconds on a busy unit: never on the main thread. */
    private fun find(ctx: Context): LauncherApp? {
        val seen = BtAudio.launchable(ctx)
        val apps = seen.map { LauncherApp(it.activityInfo.packageName, it.activityInfo.name, system(it.activityInfo.applicationInfo)) }
        return pickRadio(apps, ctx.packageName) { a ->
            seen.firstOrNull { it.activityInfo.packageName == a.pkg && it.activityInfo.name == a.cls }
                ?.let { r -> runCatching { r.loadLabel(ctx.packageManager).toString() }.getOrNull() }.orEmpty()
        }
    }

    private fun packages(ctx: Context): String = runCatching {
        radioPackages(ctx.packageManager.getInstalledPackages(0).filter { system(it.applicationInfo) }.map { it.packageName to it.versionName.orEmpty() })
    }.getOrElse { "not told: $it" }

    /** Opens the unit's radio app after [radio] didn't answer; false when there is none or it doesn't open. */
    suspend fun openInstead(ctx: Context, radio: RadioBackend): Boolean {
        val app = withContext(Dispatchers.IO) {
            val found = runCatching { find(ctx) }.getOrNull()
            SsmTrace.log("radio: the unit's tuner didn't answer: platform=${AudioPlatforms.current(ctx).id} sdk=${Build.VERSION.SDK_INT} build=${Build.DISPLAY} " +
                "packages=${packages(ctx)} app=${found?.let { it.pkg + "/" + it.cls } ?: "none"} tried: ${radio.lastTry.ifBlank { "nothing" }}", keep = true)
            found
        } ?: return false
        return launch(ctx, app)
    }

    /** The unit's radio app, by the driver's own button. */
    suspend fun open(ctx: Context): Boolean {
        val app = withContext(Dispatchers.IO) { runCatching { find(ctx) }.getOrNull() }
        SsmTrace.log("radio: the unit's own radio app: ${app?.let { it.pkg + "/" + it.cls } ?: "none"}", keep = true)
        return app != null && launch(ctx, app)
    }

    private fun launch(ctx: Context, app: LauncherApp): Boolean =
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(app.pkg, app.cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { SsmTrace.log("radio: ${app.pkg} didn't open: $it", keep = true) }.isSuccess
}

package kg.forester.sg.packs

import android.content.Context
import kg.forester.sg.data.ScreenModel
import kg.forester.sg.data.Updater
import java.security.MessageDigest

/**
 * The colour screens' firmware as packs (one small file per board, about 0.5 MB): fetched once by the flasher's own
 * step, or by itself when a board is chosen, and from then on read from the unit, so flashing needs no internet. An
 * image goes onto a board only when its SHA-256 is the one in the catalog the APK carries, read again at every flash.
 */
object UsbFirmware {
    /**
     * Why an image can or can't be flashed. OUTDATED: the copy an older app version fetched (its mark holds another
     * sha): whole, but not the image this version's screens speak to, so it is not flashed either, and fetched anew.
     */
    enum class Status { READY, MISSING, DAMAGED, OUTDATED }

    const val GROUP = "usbscreen_fw"

    fun packId(model: ScreenModel, pre3: Boolean = false): String = "usbfw_" + model.id + if (pre3) "_pre3" else ""

    /** The images a board needs: a P4 has one for each chip generation. */
    fun packIds(model: ScreenModel): List<String> = listOfNotNull(packId(model), if (model.twoRevs) packId(model, true) else null)

    fun sha256(b: ByteArray): String = Updater.hex(MessageDigest.getInstance("SHA-256").digest(b))

    /**
     * Pure, for the test: nothing there, there and as the catalog says, or there but not that. [outdated]: the
     * installer counts the copy as an older version's (its mark's sha is not the catalog's).
     */
    fun status(bytes: ByteArray?, sha: String, outdated: Boolean = false): Status = when {
        bytes == null -> Status.MISSING
        sha.isNotEmpty() && sha256(bytes).equals(sha, ignoreCase = true) -> Status.READY
        outdated -> Status.OUTDATED
        else -> Status.DAMAGED
    }

    /** The image as it is on the unit (the downloaded copy, or the APK's own in a -PbundlePacks build), checked or not. */
    private fun read(ctx: Context, p: PackInfo): ByteArray? =
        PackFs.locate(ctx, p.id)?.let { path -> runCatching { PackFs.open(ctx, path).use { it.readBytes() } }.getOrNull() }

    fun check(ctx: Context, model: ScreenModel, pre3: Boolean = false): Status {
        val p = PackManager.catalog(ctx)[packId(model, pre3)] ?: return Status.MISSING
        return status(read(ctx, p), p.sha256, PackManager.installer(ctx).state(p) == PackInstaller.State.OUTDATED)
    }

    /** The image for [model], only when its SHA-256 is the catalog's: what the flasher writes and «Сохранить .bin» saves. */
    fun verified(ctx: Context, model: ScreenModel, pre3: Boolean = false): ByteArray? {
        val p = PackManager.catalog(ctx)[packId(model, pre3)] ?: return null
        return read(ctx, p)?.takeIf { status(it, p.sha256) == Status.READY }
    }

    /** The driver asked: a damaged copy goes first, then whatever is not ready is fetched (an older one is swapped). */
    fun fetch(ctx: Context, model: ScreenModel) {
        packIds(model).forEach { id ->
            val pre3 = id.endsWith("_pre3")
            if (check(ctx, model, pre3) == Status.DAMAGED) PackManager.catalog(ctx)[id]?.let { PackManager.installer(ctx).remove(it) }
            if (check(ctx, model, pre3) != Status.READY) PackManager.install(ctx, id, byUser = true)
        }
    }
}

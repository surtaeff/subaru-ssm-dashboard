package kg.forester.sg.addons

import android.content.Context
import android.content.Intent
import kg.forester.sg.data.Relays
import kg.forester.sg.data.Repo
import kg.forester.sg.data.SensorBox
import kg.forester.sg.service.LocalMusic
import kg.forester.sg.service.Motion
import kg.forester.sg.service.PlayerService
import kg.forester.sg.service.Speech
import kg.forester.sg.service.Tpms
import kg.forester.sg.service.Voice
import kotlinx.coroutines.CoroutineScope

/** The service's add-ons: what each starts and what its stop undoes (spec 6.1). EcuService adds them in its old order. */
object AddonRuntimes {
    /** The accelerometer, 50 readings a second. */
    fun motion(ctx: Context) = AddonRuntime.of(AddonCatalog.MOTION, { Motion.start(ctx) }, { Motion.stop() })

    /** The tyre sensors' Bluetooth scan (only with the TPMS switch on, as before). */
    fun tpms(ctx: Context) = AddonRuntime.of(AddonCatalog.TPMS, { Tpms.start(ctx) }, { Tpms.stop(ctx) })

    /** The wake word (only with the assistant switched on in «Звук и голос», as before). */
    fun voice(ctx: Context) = AddonRuntime.of(AddonCatalog.VOICE_ASSISTANT, { Voice.start(ctx) }, { Voice.stop(wait = false) })

    /**
     * The natural voices: loaded only for a phrase anyway; off, the one in memory goes at once and the alerts take the
     * head unit's voice. Switched on again, the chosen voice is got ready (the service's own start does that already).
     */
    fun voiceAlerts(ctx: Context): AddonRuntime {
        var first = true
        return AddonRuntime.of(
            AddonCatalog.VOICE_ALERTS,
            { if (!first && Repo.settings.voiceAlerts) Speech.prepare(ctx); first = false },
            { Speech.unloadNow(); if (Repo.settings.voiceAlerts) Speech.prepare(ctx) },
        )
    }

    /** The media: nothing in the background of its own (the screen and the mini-player start it); off, the player goes. */
    fun media(ctx: Context) = AddonRuntime.of(AddonCatalog.MEDIA, {}) {
        runCatching { ctx.stopService(Intent(ctx, PlayerService::class.java)) }
        if (LocalMusic.playerOrNull() != null) LocalMusic.release()
        kg.forester.sg.service.audio.AudioPlatforms.letGo()
    }

    /** The films: TorrServer, if one is running, goes with its 60–150 MB. */
    fun video(ctx: Context) = AddonRuntime.of(AddonCatalog.VIDEO, {}) { kg.forester.sg.torrent.TorrentCatalog.shutdown() }

    /**
     * The box loop and the outputs' engine. Off, the box hears nothing more and after 3 s its outputs go to their own
     * «no link» state, as with the cable out; the values on the screens go.
     */
    fun sensorBox(start: (CoroutineScope) -> Unit) = AddonRuntime.of(AddonCatalog.SENSORBOX, start) {
        SensorBox.readings.value = emptyMap()
        SensorBox.info.value = null
        Relays.status.value = emptyMap()
    }

    fun screen(start: (CoroutineScope) -> Unit) = AddonRuntime.of(AddonCatalog.USB_SCREEN, start) {
        kg.forester.sg.data.UsbScreen.status.value = ""
    }

    fun wideband(start: (CoroutineScope) -> Unit) = AddonRuntime.of(AddonCatalog.WIDEBAND, start)
}

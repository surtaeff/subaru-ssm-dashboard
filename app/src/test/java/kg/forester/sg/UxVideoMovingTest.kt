package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.InstallKind
import kg.forester.sg.ui.VideoMoving
import kg.forester.sg.video.VideoDriving
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** wip/uxfix #15: «Останавливать видео на ходу». */
class UxVideoMovingTest {
    private val ui = File("src/main/java/kg/forester/sg/ui")

    @Test fun onForNewInstallsOffForUpdatedOnes() {
        assertTrue(VideoMoving.defaultOn(InstallKind.NEW))
        assertFalse("an updated install keeps playing on the move, as before", VideoMoving.defaultOn(InstallKind.EXISTING))
        val repo = File("src/main/java/kg/forester/sg/data/Repo.kt").readText()
        // once set by the person, that is what counts
        assertTrue(repo.contains("if (p.contains(\"videoStopMoving\")) p.getBoolean(\"videoStopMoving\", false)"))
        assertTrue(repo.contains("VideoMoving.defaultOn(kg.forester.sg.addons.Addons.state.value.kind)"))
    }

    @Test fun holdsOnlyWhenOnMovingAndPlaying() {
        assertTrue(VideoMoving.hold(on = true, moving = true, playWhenReady = true))
        assertFalse(VideoMoving.hold(on = false, moving = true, playWhenReady = true))
        assertFalse(VideoMoving.hold(on = true, moving = false, playWhenReady = true))
        assertFalse(VideoMoving.hold(on = true, moving = true, playWhenReady = false))
    }

    @Test fun aboveFiveKmh() {
        // the shared hysteresis: moving from 5 km/h, stopped below 2
        assertFalse(VideoDriving.moving(false, 4.9f))
        assertTrue(VideoDriving.moving(false, 5f))
        assertTrue(VideoDriving.moving(true, 2.5f))
        assertFalse(VideoDriving.moving(true, 1.9f))
    }

    @Test fun everyPlayerOfVideoHasIt() {
        val player = File(ui, "VideoPlayer.kt").readText()
        assertEquals("ts.kg/oc.kg and Rutube/YouTube", 2, Regex("StopVideoOnTheMove\\(player\\)").findAll(player).count())
        assertTrue(File(ui, "TorrentUi.kt").readText().contains("StopVideoOnTheMove(player)"))
        // it waits for «Продолжить» once stopped, no start by itself at a red light
        val overlay = File(ui, "VideoMoving.kt").readText()
        assertTrue(overlay.contains("Chip(\"Продолжить\", true, { held = false; player.play() }"))
        assertEquals(1, Regex("player\\.play\\(\\)").findAll(overlay).count())
    }

    @Test fun theDescriptionSaysWhatHappensOnTheMove() {
        val v = AddonCatalog.list.first { it.id == AddonCatalog.VIDEO }
        assertFalse(v.description, v.description.contains("на стоянке"))
        assertTrue(v.description.contains("«Останавливать видео на ходу»"))
        assertEquals("Функции → Останавливать видео на ходу", v.settings.first())
        val f = File(ui, "LogSettingsScreens.kt").readText()
        assertTrue(f.contains("SwitchRow(\"Останавливать видео на ходу\""))
    }
}

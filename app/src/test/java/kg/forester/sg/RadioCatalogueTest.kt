package kg.forester.sg

import kg.forester.sg.data.Failure
import kg.forester.sg.service.RadioLogos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

/** The internet radio's catalogue: what is said when it doesn't open, and the short list for a network that cuts long answers off. */
class RadioCatalogueTest {
    private val dns = UnknownHostException("de1.api.radio-browser.info")
    private val silent = SocketTimeoutException("connect timed out")

    @Test fun noNetworkIsToldApartFromASilentCatalogue() {
        val offline = RadioLogos.failureText(listOf(dns, dns), RadioLogos.Net.NONE)
        assertTrue(offline, offline.startsWith("Магнитола не в сети"))
        val works = RadioLogos.failureText(listOf(dns, silent), RadioLogos.Net.WORKS)
        assertTrue(works, works.startsWith("Интернет есть"))
        // Android can't tell: only what the tries said
        assertTrue(RadioLogos.failureText(listOf(dns, dns)).contains("не находится"))
        assertTrue(RadioLogos.failureText(listOf(dns, silent)).contains("не отвечает"))
    }

    // the clock and the certificate are the driver's to put right, whatever the network says
    @Test fun aWrongDateIsSaidFirst() {
        val expired = SSLHandshakeException("x").apply { initCause(java.security.cert.CertificateExpiredException("y")) }
        RadioLogos.Net.values().forEach { assertTrue(it.name, RadioLogos.failureText(listOf(silent, expired), it).contains("дате")) }
    }

    @Test fun anAnswerThatBreaksOffIsNotACertificate() {
        val cut = RadioLogos.CutOff(16_384, SocketTimeoutException("Read timed out"))
        assertTrue(RadioLogos.failureText(listOf(cut, cut), RadioLogos.Net.WORKS).contains("обрывается"))
        val reset = SSLException("Read error", java.net.SocketException("Connection reset by peer"))
        assertTrue(RadioLogos.failureText(listOf(reset)).contains("обрывается"))
        // the log says how much came
        assertTrue(RadioLogos.reason(cut), RadioLogos.reason(cut).contains("after 16384 bytes"))
    }

    @Test fun aLoginPageIsNotTheCatalogue() {
        assertTrue(RadioLogos.looksRight("""[{"name":"Радио"}]"""))
        assertTrue(RadioLogos.looksRight("\uFEFF\n {\"ok\":true}"))
        assertTrue(RadioLogos.looksRight("#EXTM3U\n"))
        assertFalse(RadioLogos.looksRight("<!DOCTYPE html><html>"))
        assertFalse(RadioLogos.looksRight(""))
        assertTrue(RadioLogos.failureText(listOf(RadioLogos.NotCatalogue(120)), RadioLogos.Net.WORKS).contains("непонятный ответ"))
    }

    // what the panel shows is the reason itself: Failure.text keeps a text the app wrote
    @Test fun thePanelShowsTheReason() {
        val text = RadioLogos.failureText(listOf(dns), RadioLogos.Net.NONE)
        assertEquals(text, Failure.text(RadioLogos.CatalogueFailure(text), "Не удалось открыть каталог станций"))
    }

    @Test fun theShortListReadsTheCataloguesM3u() {
        val list = RadioLogos.m3uStations("""
            #EXTM3U
            #RADIOBROWSERUUID:b6fa9d93-97bf-48b0-8624-e8f84b817823
            #EXTINF:1,Anon.FM
            https://icecast.anon.fm/radio

            #RADIOBROWSERUUID:29a68b7f-f573-4b19-b3ba-cdbb0979e348
            #EXTINF:1,Вести FM (Москва)
            https://icecast-vgtrk.cdnvideo.ru/vestifm_aac_32kbps

            #RADIOBROWSERUUID:9614aa8d-0601-11e8-ae97-52543be04c81
            #EXTINF:1,ВЕСТИ FM Москва
            http://icecast.vgtrk.cdnvideo.ru/vestifm_mp3_192kbps

            #EXTINF:1,Радио, просто радио
            http://example.org/radio
        """.trimIndent())
        assertEquals(listOf("Anon.FM", "Вести FM", "Радио, просто радио"), list.map { it.name })
        assertEquals("https://icecast.anon.fm/radio", list[0].url)
        assertEquals("b6fa9d93-97bf-48b0-8624-e8f84b817823", list[0].id)
        // the last one has no id of its own, and doesn't get the one before's
        assertEquals("", list[2].id)
        assertTrue(RadioLogos.m3uStations("#EXTM3U\n").isEmpty())
    }
}

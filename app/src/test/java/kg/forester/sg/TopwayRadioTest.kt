package kg.forester.sg

import kg.forester.sg.service.RadioState
import kg.forester.sg.service.audio.LauncherApp
import kg.forester.sg.service.audio.TW_PRESETS
import kg.forester.sg.service.audio.TW_RDS
import kg.forester.sg.service.audio.TW_SOURCE
import kg.forester.sg.service.audio.TW_TUNER
import kg.forester.sg.service.audio.pickRadio
import kg.forester.sg.service.audio.radioPackages
import kg.forester.sg.service.audio.twBand
import kg.forester.sg.service.audio.twBandCode
import kg.forester.sg.service.audio.twFreq
import kg.forester.sg.service.audio.twRadioPlays
import kg.forester.sg.service.audio.twState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Topway's tuner messages (TS10, TS18) and the unit's own radio app, opened when the tuner keeps silent. */
class TopwayRadioTest {
    private val none = RadioState()

    @Test fun theFrequencyComesOnTheTunersChannelFieldTwo() {
        val s = twState(none, TW_TUNER, 2, 10170, "Europa ")!!
        assertEquals(10170, s.freq)
        assertEquals("Europa", s.name)
        assertTrue(s.isFm)
        assertEquals("101.70", s.freqText)
    }

    // up to beta24 a preset of the list was taken for what plays, and the real report was not read at all
    @Test fun aPresetOfTheListIsNotWhatPlays() {
        assertNull(twState(none, TW_PRESETS, 0, 10170, null))
        assertNull(twState(none, TW_PRESETS, 2, 9800, "Radio"))
        assertNull(twState(none, TW_SOURCE, 1, 0, null))
        // the tuner's other fields: its flags, the preset playing
        assertNull(twState(none, TW_TUNER, 0, 0x80, null))
        assertNull(twState(none, TW_TUNER, 4, 3, null))
    }

    @Test fun theBandBeforeOrAfterTheFrequency() {
        val fm2 = twState(twState(none, TW_TUNER, 1, 1, null)!!, TW_TUNER, 2, 9800, null)!!
        assertEquals(65537, fm2.band)
        val am = twState(none, TW_TUNER, 2, 1000, null)!!
        assertEquals(0, am.band)
        assertEquals("1000", am.freqText)
        // from FM to AM the frequency tells it before the band does
        assertEquals(0, twState(fm2, TW_TUNER, 2, 1000, null)!!.band)
        assertEquals(0, twState(fm2, TW_TUNER, 1, 2, null)!!.band)
        assertNull(twState(none, TW_TUNER, 1, 7, null))
    }

    @Test fun anotherFrequencyForgetsTheNameTheSameOneKeepsIt() {
        val s = twState(twState(none, TW_TUNER, 2, 10170, null)!!, TW_RDS, 0, 0, " EUROPA  ")!!
        assertEquals("EUROPA", s.name)
        assertEquals("EUROPA", twState(s, TW_TUNER, 2, 10170, "")!!.name)
        assertEquals("", twState(s, TW_TUNER, 2, 10280, null)!!.name)
        assertNull(twState(s, TW_RDS, 0, 0, "   "))
    }

    @Test fun whatIsNoFrequencyIsNotTaken() {
        assertNull(twFreq(0))
        assertNull(twFreq(255))
        assertNull(twFreq(65535))
        assertEquals(8750, twFreq(8750))
        assertEquals(6980, twFreq(6980)) // FM2 of the Eastern European region
        assertNull(twState(none, TW_TUNER, 2, 0, null))
    }

    @Test fun bandsBothWays() {
        listOf(65536, 65537, 0).forEach { assertEquals(it, twBand(twBandCode(it, now = 65536))) }
        assertEquals(1, twBandCode(65538, now = 65536)) // no FM3 there
        // the band key goes round
        assertEquals(1, twBandCode(-1, now = 65536))
        assertEquals(2, twBandCode(-1, now = 65537))
        assertEquals(0, twBandCode(-1, now = 0))
        // FM by the other builds' number, as FmRadio asks for it
        assertEquals(0, twBandCode(-3, now = 0))
    }

    @Test fun theSourceIsTheRadioByEitherNumber() {
        assertTrue(twRadioPlays(1))
        assertTrue(twRadioPlays(0x0A))
        assertFalse(twRadioPlays(0))
        assertFalse(twRadioPlays(8)) // Bluetooth
    }

    private fun app(pkg: String, system: Boolean = true) = LauncherApp(pkg, "$pkg.Main", system)
    private val own = "kg.forester.sg"

    @Test fun theUnitsOwnRadioByItsPackageFirst() {
        val apps = listOf(app("com.sprd.fmradio"), app("com.tw.radio"), app("com.radio.online", system = false), app(own))
        assertEquals("com.tw.radio", pickRadio(apps, own) { error("the labels are slow and not needed") }?.pkg)
    }

    @Test fun anUnknownFirmwareRadioByNameOrLabelButNotAnInstalledApp() {
        val online = app("com.radio.online", system = false)
        assertEquals("com.acme.carradio", pickRadio(listOf(online, app("com.acme.carradio")), own) { "" }?.pkg)
        val labels = mapOf("com.acme.tuner" to "Радио", "com.radio.online" to "Radio Online", "com.android.settings" to "Настройки")
        assertEquals("com.acme.tuner", pickRadio(labels.keys.map { app(it, system = it != "com.radio.online") }, own) { labels.getValue(it.pkg) }?.pkg)
        assertNull(pickRadio(listOf(online, app("com.android.settings")), own) { labels.getValue(it.pkg) })
    }

    @Test fun neverOurselvesAndNavRadioOnlyWithoutTheUnitsOwn() {
        assertNull(pickRadio(listOf(app(own)), own) { "Радио" })
        val nav = app("com.navimods.radio", system = false)
        assertEquals("com.navimods.radio", pickRadio(listOf(nav), own) { "NavRadio+" }?.pkg)
        assertEquals("com.tw.radio", pickRadio(listOf(nav, app("com.tw.radio")), own) { "" }?.pkg)
    }

    // the log is sent by drivers: the firmware's radio and family packages, nothing else of what is on the unit
    @Test fun theLogNamesTheFirmwaresRadioPackages() {
        val line = radioPackages(listOf("com.tw.service" to "1.2", "com.tw.radio" to "78cc", "com.android.settings" to "10", "com.sprd.fmradio" to ""))
        assertEquals("com.sprd.fmradio,com.tw.radio 78cc,com.tw.service 1.2", line)
    }
}

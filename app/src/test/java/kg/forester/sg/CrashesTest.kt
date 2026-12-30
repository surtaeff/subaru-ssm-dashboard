package kg.forester.sg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The crash traces that have to survive a crash loop, the system log read at the next start, the lost home screen. */
class CrashesTest {
    private val day = 24 * 3600_000L

    // ---- CrashHistory

    @Test fun historyRoundTripsAndKeepsTheNewest() {
        var list = emptyList<CrashHistory.Entry>()
        for (i in 1..9) list = CrashHistory.added(list, "crash $i\n  at x.y(Z.kt:$i)", 1_000_000L + i)
        assertEquals(CrashHistory.MAX_ENTRIES, list.size)
        assertEquals("crash 9\n  at x.y(Z.kt:9)", list.last().text)
        val back = CrashHistory.parse(CrashHistory.format(list))
        assertEquals(list, back)
    }

    @Test fun historyDropsOldEntriesAndCutsHugeOnes() {
        val old = CrashHistory.added(emptyList(), "old crash", 0L)
        val now = CrashHistory.KEEP_MS + 10L
        val list = CrashHistory.added(old, "x".repeat(CrashHistory.MAX_ENTRY_CHARS * 2), now)
        assertEquals(1, list.size)
        assertTrue(list[0].text.length < CrashHistory.MAX_ENTRY_CHARS + 20)
        assertTrue(list[0].text.endsWith("… cut"))
    }

    @Test fun aSeparatorInsideATraceDoesNotSplitIt() {
        val list = CrashHistory.added(emptyList(), "first\n=== 123\nlast", 5L)
        val back = CrashHistory.parse(CrashHistory.format(list))
        assertEquals(1, back.size)
        assertTrue(back[0].text.contains("last"))
    }

    @Test fun onlyEarlierRunsGoIntoTheSection() {
        val list = listOf(CrashHistory.Entry(1000L, "A", 11L), CrashHistory.Entry(5000L, "B"), CrashHistory.Entry(9000L, "C", 33L))
        val r = CrashHistory.recent(list, 10_000L, 33L)
        assertEquals(listOf("A", "B"), r.map { it.text })
        assertTrue(CrashHistory.recent(list, 4 * day, 99L).isEmpty())
        val sec = CrashHistory.section(r)
        assertTrue(sec.contains("--- crashes and abrupt ends of earlier runs"))
        assertTrue(sec.contains("\nA\n") && sec.contains("\nB\n"))
        assertEquals("", CrashHistory.section(emptyList()))
    }

    @Test fun aClockThatWentBackKeepsTheEarlierEntries() {
        // a unit without a clock battery: the runs before the restart stamped late 2026, this one starts at 2016
        val y2026 = 1_795_000_000_000L
        val y2016 = 1_451_606_400_000L
        val before = CrashHistory.added(CrashHistory.added(emptyList(), "crash 1", y2026, run = 1L), "crash 2", y2026 + 30_000L, run = 2L)
        val list = CrashHistory.added(before, "crash 3", y2016, run = 3L)
        assertEquals(listOf("crash 1", "crash 2", "crash 3"), list.map { it.text })
        // and the sent log of run 3 shows the two before it, whatever the clock says
        assertEquals(listOf("crash 1", "crash 2"), CrashHistory.recent(list, y2016 + 1000L, 3L).map { it.text })
        assertEquals(list, CrashHistory.parse(CrashHistory.format(list)))
    }

    @Test fun entriesOfTheOldFormatStillRead() {
        val back = CrashHistory.parse("=== 1000\nold one\n=== 2000 77\nnew one\n")
        assertEquals(listOf(CrashHistory.Entry(1000L, "old one", 0L), CrashHistory.Entry(2000L, "new one", 77L)), back)
        assertTrue(CrashHistory.RUN > 0)
    }

    @Test fun theSentLogCarriesTheHistory() {
        val lu = File("src/main/java/kg/forester/sg/service/LogUpload.kt").readText()
        assertTrue(lu.contains("SsmTrace.lines() + dynoPulls() + earlierCrashes()"))
        assertTrue(lu.contains("CrashHistory.sectionNow()"))
    }

    // ---- the Java trace: earlier, and kept

    @Test fun handlerIsInstalledBeforeTheContentProviders() {
        val app = File("src/main/java/kg/forester/sg/CarPulseApp.kt").readText()
        val attach = app.indexOf("override fun attachBaseContext")
        assertTrue(attach in 0 until app.indexOf("override fun onCreate"))
        assertTrue(app.substring(attach, app.indexOf("override fun onCreate")).contains("CrashLog.install(this, base)"))
        // the restored trace goes into the history before the next process can lose it
        assertTrue(app.contains("CrashHistory.add(\"the run before crashed:"))
        assertTrue(app.contains("SystemLogCrashes.scan(this)"))
    }

    // ---- the system log

    private val logcat = """
        --------- beginning of crash
        11-22 13:43:40.100  1234  1250 F libc    : Fatal signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0 in tid 1250 (usb), pid 1234 (kg.forester.sg)
        11-22 13:43:40.300  1260  1260 F DEBUG   : pid: 1234, tid: 1250, name: usb  >>> kg.forester.sg <<<
        11-22 13:43:40.301  1260  1260 F DEBUG   : backtrace:
        11-22 13:43:40.302  1260  1260 F DEBUG   :       #00 pc 0000b2c4  /system/lib/libusbhost.so (usb_request_wait+20)
        --------- beginning of main
        11-22 13:44:01.000  2222  2222 E AndroidRuntime: FATAL EXCEPTION: main
        11-22 13:44:01.001  2222  2222 E AndroidRuntime: Process: kg.forester.sg, PID: 2222
    """.trimIndent().lines()

    /** A rooted unit shows every app's crashes: another app's Java crash and native one. */
    private val others = """
        11-22 13:50:00.000  3333  3333 E AndroidRuntime: FATAL EXCEPTION: main
        11-22 13:50:00.001  3333  3333 E AndroidRuntime: Process: com.nwd.radio.service, PID: 3333
        11-22 13:50:00.002  3333  3333 E AndroidRuntime: java.lang.NullPointerException
        11-22 13:51:00.000  4444  4450 F libc    : Fatal signal 6 (SIGABRT), code -6 in tid 4450 (binder), pid 4444 (com.fyt.boot)
        11-22 13:51:00.100  4460  4460 F DEBUG   : pid: 4444, tid: 4450, name: binder  >>> com.fyt.boot <<<
    """.trimIndent().lines()

    @Test fun otherAppsCrashesStayOut() {
        val mine = SystemLogCrashes.ours(logcat + others)
        assertEquals(6, mine.size)
        assertTrue(mine.none { it.contains("com.nwd") || it.contains("com.fyt") || it.contains("NullPointer") })
        assertTrue(SystemLogCrashes.ours(others).isEmpty())
        val scan = File("src/main/java/kg/forester/sg/Crashes.kt").readText()
        assertTrue(scan.contains("fresh(ours(lines), seen)"))
    }

    @Test fun aRestartMakesTheStampSeenGo() {
        // the boot count moved, or the time since boot is less than at the last scan (no boot count before Android 7)
        assertTrue(SystemLogCrashes.bootChanged(41, 42, 5_000_000L, 9_000_000L))
        assertTrue(SystemLogCrashes.bootChanged(-1, -1, 5_000_000L, 60_000L))
        assertFalse(SystemLogCrashes.bootChanged(42, 42, 5_000_000L, 9_000_000L))
        assertFalse(SystemLogCrashes.bootChanged(-1, -1, 5_000_000L, 9_000_000L))
        assertFalse("the first scan ever", SystemLogCrashes.bootChanged(-1, 42, -1L, 60_000L))
    }

    @Test fun freshLinesOnlyOnce() {
        val (first, seen) = SystemLogCrashes.fresh(logcat, "")
        assertEquals(6, first.size)
        assertTrue(first[0].contains("Fatal signal 11"))
        assertEquals("11-22 13:44:01.001", seen)
        val (second, seen2) = SystemLogCrashes.fresh(logcat, seen)
        assertTrue(second.isEmpty())
        assertEquals(seen, seen2)
        // a crash later than the last one seen
        val (third, _) = SystemLogCrashes.fresh(logcat, "11-22 13:43:40.301")
        assertEquals(3, third.size)
        assertTrue(third[0].contains("usb_request_wait"))
    }

    @Test fun aNewYearIsLater() {
        assertTrue(SystemLogCrashes.after("01-01 00:00:01.000", "12-31 23:59:59.000"))
        assertFalse(SystemLogCrashes.after("12-31 23:59:59.000", "01-01 00:00:01.000"))
        assertTrue(SystemLogCrashes.after("11-22 13:44:01.001", "11-22 13:44:01.000"))
        assertFalse(SystemLogCrashes.after("11-22 13:44:01.000", "11-22 13:44:01.000"))
        assertTrue(SystemLogCrashes.after("01-01 00:00:00.000", ""))
    }

    @Test fun manyLinesAreCut() {
        val many = (0 until 500).map { "11-22 13:%02d:%02d.000  1  1 F DEBUG   : #%03d pc".format(it / 60, it % 60, it) }
        val (out, _) = SystemLogCrashes.fresh(many, "")
        assertEquals(SystemLogCrashes.MAX_LINES, out.size)
        assertTrue("the newest are kept", out.last().contains("#499"))
        val long = listOf("11-22 13:00:00.000  1  1 F DEBUG   : " + "x".repeat(1000))
        assertEquals(SystemLogCrashes.LINE_CHARS, SystemLogCrashes.fresh(long, "").first[0].length)
    }

    @Test fun reportSaysWhatHappened() {
        assertTrue(SystemLogCrashes.report(listOf("a"), true, null).startsWith("crash in the system log"))
        assertEquals("crash scan: no crash of this app in the system log", SystemLogCrashes.report(emptyList(), true, null))
        assertTrue(SystemLogCrashes.report(emptyList(), false, "java.io.IOException: denied").contains("can't be read"))
    }

    @Test fun theCommandAsksForFatalLinesOnly() {
        val c = SystemLogCrashes.command(true)
        assertEquals(listOf("logcat", "-d", "-v", "threadtime"), c.take(4))
        assertTrue(c.containsAll(listOf("-b", "crash", "AndroidRuntime:E", "*:F")))
        assertFalse(SystemLogCrashes.command(false).contains("crash"))
        // "-d": it ends by itself, never a stream left open
        assertTrue(c.contains("-d"))
    }

    // ---- RunTrail: an abrupt end is kept, a clean one is not

    @Test fun abruptEndsAreTold() {
        val now = 10_000_000L
        val crashLike = "11-22 13:43:14.967 process start: CarPulse 1.0-beta14, pid 18296\n11-22 13:43:26.950 activity: start\n"
        assertTrue(RunTrail.abrupt(crashLike, now - 60_000L, now))
        // asleep all night: not a crash loop
        assertFalse(RunTrail.abrupt(crashLike, now - RunTrail.ABRUPT_MS - 1, now))
        assertFalse(RunTrail.abrupt("x\n11-22 13:43:26.950 exit by the user\n", now - 1000L, now))
        assertFalse(RunTrail.abrupt("x\n11-22 13:43:26.950 service: destroyed\n", now - 1000L, now))
        assertFalse(RunTrail.abrupt("", now - 1000L, now))
        // died at once, nothing after its start
        assertTrue(RunTrail.abrupt("11-25 16:56:39.212 process start: CarPulse 1.0-beta14, pid 12075\n", now - 1000L, now))
    }

    private fun trail(i: Int, last: String) = RunTrail.previous(
        "12-27 16:45:23.898 process start: CarPulse 1.0-beta29, pid $i\n12-27 16:49:24.880 $last\n", 1_000_000L + i, 1_060_000L + i)!!

    @Test fun endsWithoutACauseDontPushACrashOut() {
        // Алекс, NBRM9WKE, 2026-12-28: five of the six places held runs the person had swiped away or that just ended
        var list = CrashHistory.added(emptyList(), "the run before crashed:\nboom\n  at x.y(Z.kt:1)", 1_000_000L)
        for (i in 1..9) list = CrashHistory.added(list, trail(i, if (i % 2 == 0) "service: task removed" else "activity: start"), 1_000_000L + i)
        assertEquals(CrashHistory.MAX_ENTRIES, list.size)
        assertTrue("the crash stays", list.first().text.contains("boom"))
        // the swiped away go first, then the oldest of the rest
        assertEquals(listOf(1, 3, 5, 7, 9).map { trail(it, "activity: start") }, list.drop(1).map { it.text })
    }

    @Test fun anEndWhoseTrailNamesACrashOrAStallCountsAsOne() {
        assertFalse(CrashHistory.causeless(trail(1, "crash in \"main\": java.lang.RuntimeException: Unable to create service")))
        assertFalse(CrashHistory.causeless(trail(1, "main thread blocked for 4.2 s at x.y(Z.kt:1)")))
        assertFalse(CrashHistory.causeless("crash in the system log (an earlier run of this app):\n  Fatal signal 11"))
        assertFalse(CrashHistory.causeless("exit: ANR at 12-27 10:00:00, importance 100"))
        assertTrue(CrashHistory.causeless(trail(1, "service: task removed")))
        assertTrue(CrashHistory.causeless(trail(1, "usb: closing")))
    }

    @Test fun onlyCrashesStillDropTheOldest() {
        var list = emptyList<CrashHistory.Entry>()
        for (i in 1..8) list = CrashHistory.added(list, "the run before crashed:\nboom $i", 1_000_000L + i)
        assertEquals((3..8).map { "the run before crashed:\nboom $it" }, list.map { it.text })
    }

    @Test fun anUpdateIsNoAbruptEnd() {
        val now = 10_000_000L
        val run = "12-28 07:56:48.446 process start: CarPulse 1.0-beta29, pid 2470\n12-28 07:59:28.060 activity: start\n"
        assertFalse("another version started: Android ended the old one to put it in", RunTrail.abrupt(run, now - 26_000L, now, "1.0-beta33"))
        assertTrue(RunTrail.abrupt(run, now - 26_000L, now, "1.0-beta29"))
        // a long run whose first line has left the trail, or a start that doesn't know its version: as before
        assertTrue(RunTrail.abrupt("12-28 07:59:28.060 activity: start\n", now - 26_000L, now, "1.0-beta33"))
        assertTrue(RunTrail.abrupt(run, now - 26_000L, now, "?"))
        // it crashed and was then updated: told all the same
        assertTrue(RunTrail.abrupt(run + "12-28 07:59:29.000 crash in \"main\": java.lang.NullPointerException\n", now - 26_000L, now, "1.0-beta33"))
    }

    @Test fun aReopenedCableIsToldOnceAMinute() {
        val t = TrailThrottle(60_000L)
        assertTrue(t.due("/dev/bus/usb/001/002", 0L))
        assertFalse(t.due("/dev/bus/usb/001/002", 6_000L))
        assertTrue("another device path: at once", t.due("/dev/bus/usb/001/003", 7_000L))
        assertTrue(t.due("/dev/bus/usb/001/003", 70_000L))
        val svc = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue(svc.contains("RunTrail.note(\"usb: closing\")"))
    }

    // ---- the home screen

    @Test fun homeLostOnlyWhenItWasOurs() {
        assertTrue(HomeWatch.lost(was = true, now = false))
        assertFalse(HomeWatch.lost(was = false, now = false))
        assertFalse(HomeWatch.lost(was = true, now = true))
        assertFalse(HomeWatch.lost(was = false, now = true))
    }

    @Test fun homeIsCheckedAtEveryStartAndTheSwitchIsTheOwnersChoice() {
        val trail = File("src/main/java/kg/forester/sg/RunTrail.kt").readText()
        assertTrue(trail.contains("HomeWatch.check(app, home)"))
        val apps = File("src/main/java/kg/forester/sg/ui/AppsScreen.kt").readText()
        assertTrue(apps.contains("HomeWatch.chosen(ctx, ours && ok)"))
        assertTrue(HomeWatch.TEXT.contains("Главный экран магнитолы"))
    }
}

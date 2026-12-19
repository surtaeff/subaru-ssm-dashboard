# Logs review state (worktree cpwt-logs, branch wip/logs, reviewing 6c18398..9dccbb6)

Status: DONE. Commits bff8523 (1), a3ecb6c (2), a79aba1 (3), 415538a (4), 5b8c099 (5), f687350 (6).
Build at f687350 via gbuild.sh `:app:testDebugUnitTest :app:assembleDebug`: BUILD SUCCESSFUL, 188 suites, 1952 tests
(1944 + 8 new), 0 failures/errors; debug APK built. Red check: with echoGone back on `unechoed`, the two new
EchoGoneTest cases fail (5 run, 2 failed); the other fixes' tests use API added by the fix (no red run).

## Confirmed and fixed (one commit each, with a test)
1. echoGone false positive. `unechoed` counts requests whose own echo was not parsed back, and only our echo resets it.
   DMHB8RKL's CH340 loses the echo while the ECU's answer comes whole (`timeout, got 13 bytes: 80 F0 10 08 E8 …`, 48 times
   in its logs). After two such requests, one timeout → `cableGone()` → the cable is reopened (beta19: one timeout, go
   on). The spec says «0 bytes for 2 requests». Fix: `unheard` (requests since any byte came off the line) for echoGone;
   `unechoed` stays for echoedLately and ecuMute. Tests: EchoGoneTest.theEcuAnsweringWithOurEchoLostIsNoCableGone,
   anythingHeardIsNoCableGone.
2. RestartPause steps up on a silent restart that was the key turning off (no ACC broadcast, a cable on pin 16 still
   echoing). The step is persisted and never taken back; StreamRestarts.forget only takes back the count. Three key-offs
   put 2 s before every stream restart of that ROM for good, which on a healthy AT car means at every transmission
   read (every 3 s). Fix: `RestartPause.forget/kept`, called where
   StreamRestarts.forget is called (the ECU never came back), and kept on recovery or on frames. Test:
   StreamCareTest.aKeyOffTakesItsStepBack.
3. HeadUnitSign used `quickFamily`, which can't see Topway (needs tw_open) or TS (needs the binder). B73CBUF9 and
   Q5255HMQ (Topway, `classes=android.tw.john.TWUtil tw_open=0`, never an ACC broadcast) and BK7Y68V2 counted as
   phones/tablets. Auto-open after a sleep gap then needed charging and USB enumerated within 3 s; B73CBUF9's FTDI came
   2.4 s after the wake. Idle mode could also stop GPS. Fix: `HeadUnitSign.of(PlatformSignals)` = any head-unit package or
   class from the quick look. Test: WakePolicyTest.headUnitSignsOfTheQuickLook.
4. Mono used System.nanoTime, which stops in deep sleep; the spec asked for elapsedRealtime. `ecuSilentForMs()` (Mono) goes
   to `UnitPower.keyOff()`, which takes it from elapsedRealtime: after a suspend the screen-off rule failed. Fix:
   `Mono.pick` uses elapsedRealtime when it runs (> 0), nanoTime on the JVM stub. Test:
   ClockJumpTest.theDevicesClockCountsTheSleep.
5. Speech: the audio focus (duck or pause) was taken before the first part was synthesised. Music went quiet for the
   first part's making (seconds at RTF 1.1) with nothing said. beta19 took it only to play. Fix:
   `SpeechPipeline.run(…, take, give)`: taken just before the first part plays (after awaitSystemVoice), given back once.
   Nothing is taken if nothing plays. Tests: SpeechPipeTest.theFocusComesWhenTheFirstPartIsReadyAndGoesOnce,
   aModelThatDiesFirstTakesNoFocusOneThatDiesLaterGivesItBack.
6. MusicOnStart: after 120 s without a VALIDATED network the online source was never started, but beta19 always sent the
   play. This loses Яндекс Музыка's saved tracks with no network, and music on a network Android never marks checked.
   The spec only asked to delay. Fix: `NetStep.sends`, GIVE_UP sends. Test: MusicNetTest.afterTheWaitThePlayGoesAllTheSame.
7. (750bd08, coordinator follow-up) The network wait itself: 120 s of silence at every start for offline Яндекс Музыка users
   (beta19: 5 s) is worse than a slow network's failed start. NET_GIVE_UP_MS 120 s → 30 s, then the play goes anyway
   (in 4 s steps: at 5 + 32 s at most). The 45 s GIVE_UP_MS watch still counts from the play, after the wait. Test:
   MusicNetTest.afterTheWaitThePlayGoesAllTheSame (30 s asserted).

## Plausible (documented, not changed)
- CodeWatch, fragile ROM: the first look is at t=0, before the 8 s FIRST_MS «start-up checks over». A code the ECU shows
  during its start-up may light the check-engine icon until the next look. On a fragile MT car that look comes only on the
  next interruption, possibly the whole drive.
- The first TCU read comes right after the first frame (`fastTcuMs = 0L`, pre-existing). It still interrupts a fragile
  stream once at connect.
- ModeScore: a RomProbe side read's plain samples count to the stream mode. Gaps > 30 s are ignored, so a reconnect
  after a stream failure costs nothing. Flapping between modes across connections is bounded by the EWMA.
- `StreamRestarts.silentCount` reads persisted entries before `off()` expires the stale ones. `codeWatch.newConnection`
  is computed first, so one connection may count a ROM as fragile on an old count.
- muteEarly: muteSeenAt is set on every recoverMute, including key-off ladders that fail. On late-ACC-off units the
  ladder starts earlier at key-off, but only if that ROM muted earlier in the drive.
- IdlePolicy stops the automatic BT/Wi-Fi adapter search for a phone on «auto» with no charger and the screen off
  (as the spec says). gpsWatchdog still logs «re-subscribing» during idle (startGps returns): log noise.
- A generic head unit (no known package or class, no ACC broadcast) with a fake battery that reports «unplugged» loses
  auto-open after a sleep gap. No such unit was found in the logs: F87H4RUJ is a real tablet.
- MemoryTrim at RUNNING_CRITICAL: osmdroid clearTileCache while the map is visible may blank tiles for a moment.
- TraceRing merges runs of wire lines across polling periods (cosmetic), and the fold keeps the first timestamp. CanTx
  verdict lines go to the wire ring (moved, not lost).
- The model stays loaded while the link is CONNECTED (memory on 1 GB units; trim(critical) still frees what it can).
- slowWarning: WARN without a system voice is a beep and then the model (as the spec says).
- SpeechPipeline: `q.put` in the maker could throw if the caller's thread is interrupted while the queue is full. The
  daemon player would then wait on take() forever, one leaked thread per such phrase. Edge case.
- MusicOnStart: an online source still waits up to ~30 s for a checked network before the play (was 120 s, item 7).
  With no network, beta19 played saved tracks at 5 s.

## Refuted
- Test-extras gate: no in-app or legitimate release producer of those extras. The notification and WakeWatch intents
  carry none; the manifest filters (MAIN/LAUNCHER, HOME, USB_DEVICE_ATTACHED) carry none.
- keepMapping: the configuration cache is off. A missing mapping file is guarded by `src.isFile`, and mkdirs is in home.
- linkRecovering stuck on: set in recoverMute under try/finally, cancellation-safe, one poll coroutine.
- Wallpapers.trim: evictAll with no recycle, and produceState holds the on-screen bitmap.
- CodeWatch for non-fragile ROMs: unchanged (the 5-min look is kept).
- RestartPause/ModeScore load: bounded and tolerant of junk.
- LinkLoss with Mono: linkHoldUntil is never written.
- Journal consumers: only LogUpload, and the section order fits in MAX_BODY.
- RomProbeJob generation/edit; BtAudio/Microntek moved to IO; NoAnswerText.
- accSeen is persisted before openApp on ACC paths: the receiver sets it before wake(), BootReceiver before openApp.
- echoGone on cables that never echo, or that echo with the ignition off: most cables echo with the key off
  (485 of 511 «K-line OBD try skipped: echo true»), and echoGone needs a cable that echoed and then went silent.

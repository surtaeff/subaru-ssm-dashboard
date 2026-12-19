# wip/logs2 review state (worktree cpwt-logs2, reviewed 24a88f4..6ade630)

Independent review of rounds 4 and 5 (docs/handoff/logs2-state.md). The fixes are on wip/logs2 after 6ade630, one per
commit, each with a test. Nothing pushed; no version, README, changelog or latest.json touched; no en.tsv lines (no new
UI strings; the I18N coverage stays 98.74 %, the allowlist is unchanged).

Last full run (on dfab3ab): `:app:testDebugUnitTest` **2271 tests, 0 failed** (240 classes); `:app:assembleDebug` green.
That is 11 more than the author's 2260: Logs2ReviewStreamTest 3, Logs2ReviewNavTest 4, Logs2ReviewCodesTest 2,
Logs2ReviewMusicTest 2. Logs2FixesTest's interrupted-caller test was rewritten to check more, not less.

## Confirmed, fixed

| # | finding | commit | test |
|---|---|---|---|
| R1 | #5a's `silentCount` (expiring with the drive) is also read by `fragileNow()` at every frame. With one connection longer than `DRIVE_GAP_MS` (30 min) and no reconnect, the count went, along with the saved «off» (`count()` persists the removal). A ROM made fragile by a silent restart then had the 5-min code look and the 20 s transmission reads stopping its stream again. beta20-int read `counts[rom]` with no expiry. Fix: `silentCountInDrive` (no expiry) in the loop; the init's read still expires the last drive. | 4530267 | Logs2ReviewStreamTest: failed before the fix (1 → 0, MAX → 0) |
| R2 | NavText `ETA_WORDS` matched substrings: «Turn right onto **Meta**irie Rd» / «Beta St» became an arrival line, so the hint had a distance with no words and no arrow. «Arrive at Main St» (the finish) was read as an arrival too. Fix: whole words only, and «arrive at» dropped (a clock in the segment still makes it the arrival). | bf149cc (+18eedf4 keeps the Russian words as separate literals for the i18n scan) | Logs2ReviewNavTest: failed before the fix |
| R3 | In a timed line «300 м · Поверните направо · 12 мин · 18:54», the 300 m went to the ETA. `NavFace.eta` then showed 300 m as the trip's «left», and the manoeuvre had no distance. Fix: a distance-only segment that comes before the line's first time, in a line that names a manoeuvre, belongs to the manoeuvre. | bf149cc | Logs2ReviewNavTest: failed before the fix |
| R4 | #1's `kindOf` cut the words at the first comma or « на ». «At the fork, keep right», «At the end of the road, turn left onto Main St» and «Через 300 м на развилке держитесь правее» gave no arrow, where beta20-int gave slight_right / left / slight_right. Fix: the first clause between commas that names a manoeuvre is read, and « на » before a junction word (развилк, перекр, светофор, кругов, развязк) is not a street. | dfab3ab | Logs2ReviewNavTest.theManoeuvresClauseIsReadWhereverItIs: failed before (`null`) |

## Plausible, safe fix made

| # | finding | commit | test |
|---|---|---|---|
| P1 | #4a's 8 s start-up hold applies at every reconnect. A fragile ECU with a code lit for good (say a stored P0420) gets 8 s of plain requests before its stream at each reconnect of the drive, even though the code is known to be real. Fix: a settled look (one made after the start-up checks) that found codes within `SETTLED_MS` (10 min) stands for the reconnect's first look. A new ignition later than that, or after a settled look that found nothing, still holds. | d20d0f0 | Logs2ReviewCodesTest |
| P2 | #5f's `NO_NET` count only comes back down when a start sees a checked network before the music plays. After two starts with no network, the play goes at once, and Яндекс Музыка plays saved tracks within seconds. That start ends before a hotspot that comes 10-60 s after ACC, so the wait can be gone for good. Fix: a start sent without the wait keeps checking the network for the wait's 30 s (no sends) before it records the result. | ba25cec | Logs2ReviewMusicTest (pure rule + source order) |
| T1 | Logs2FixesTest `anInterruptedCallerStillHearsTheEndAndKeepsItsFlag` asserted `played.size <= 2`, which is always true, and its name claimed behaviour the code doesn't have: an interrupted caller interrupts the player, which stops at its next part. Rewritten as `anInterruptedCallerKeepsItsFlagAndLeavesNoPlayer`: the flag is kept, no `speech-play` thread is left, the parts heard come in order from the first, and only an InterruptedException is thrown. | 5d1074e | itself |

## Plausible, not changed

- NavText: an English trip line like «12 km left» in the title or text would be read as the manoeuvre's distance.
  «left» can't be an arrival word because it is also a direction. No navigator in the logs prints this. Left alone.
- StreamReplayTest replays a model of the loop (`Loop`), not EcuService. Its link to the real loop is one source check
  (`theLoopAsksTheSameDecisions`: the calls exist). Every StreamRestarts in it has `clock = { 0L }`, so no drive
  expiry is replayed (R1 passed it). The decisions are tested; the wiring is not.
- WakePolicy (author's own note): a phone charging with a wireless adapter picked opens the app on a screen wake at
  home. Same as beta19; not a regression.

## Refuted

- MemoryTrim at RUNNING_CRITICAL blanking a shown map: checked osmdroid 6.1.20's `MapTileCache.garbageCollection()`
  bytecode. With `mStressedMemory` it removes every tile but `shouldKeepTile` ones (the displayed area that
  TilesOverlay protects). It runs on the map's own thread (`post`), and the flag is restored in `finally`.
- SpeechPipeline `offer`/join loop: nothing in the app interrupts the speech worker. For an uninterrupted caller,
  behaviour is the same as `put`/`join`. No player thread is left (tested).
- BtAudio.lookOffMain: both callers outside BtAudio go through it (tested); `MicrontekBt.enter` suspends at it before
  the package-manager look.
- WakePolicy USB-serial rule: only asked when it decides (`!headUnit && interactive && near && !charging`).
  `UsbSerialProber.findAllDrivers` needs no permission and is wrapped in runCatching. Head units are unchanged.
- CodeWatch hold loop: the hold's `continue` sends the next rounds to plain requests. The plain path's
  `checkCodes()` makes the 8 s look, and `done()` ends the hold. If no look is made (dyno), the hold expires at
  its time anyway, so the stream is never held for good.
- ModeScore null rounds: a null round's time and samples go to neither mode, and the round before keeps its time.
- StreamPlan.tcuBeforeStart: only on a fragile AT ECU when due (60 s gap); it reads the TCU while the stream is down
  anyway.
- TraceRing: `endRun` per polling line is O(1). The fold's «, last …» appears only when the line has its own stamp.
  CAN verdicts stay in the journal.
- i18n: the new Cyrillic literals are allowlisted or keep the same keys. Coverage stays at 98.74 %; no dead allowlist
  lines (I18nCoverageTest green).
- No existing test weakened. The only edited earlier test is T1, which is now stricter.

## Not done

- No emulator or device run. The map trim, the WakeWatch cable rule on a real generic unit and the 2GIS shapes are
  still unverified in a car.

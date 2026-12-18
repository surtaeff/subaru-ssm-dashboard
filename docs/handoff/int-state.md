# beta20 integration — state (resume from here)

Worktree: /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-int, branch `beta20-int`, based on 7ae1bf9 (1.0-beta19).
Build: `/private/tmp/claude-501/s/941442678238/tools/gbuild.sh /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-int :app:compileDebugKotlin`
(shared queue, max 2 builds machine-wide). Merge order: perf, ecu, fuel, ux, design, then link (coordinator update:
wip/link finished at b59fb1e, merge it last) (`git merge --no-ff`). Not merged: wip/3d, backup/link-wip-ee62dc1.
Reviewers may add commits to wip/ecu, fuel, ux, design, link later: re-merge when the coordinator asks.

Note: carpulse-handoff/mainactivity-keepscreenon.patch is NOT a valid patch (it was saved through rtk's diff
summary). The real patch was re-made from the main checkout's uncommitted MainActivity.kt diff (identical content).

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 0 | keep-screen-on fix | 01d70de | — | — |
| 1 | wip/perf@1562d24 | a8edb69 | none | OK (11m35s) |
| 2 | wip/ecu@91dc7a2 | cf49a46 | none | OK |
| 3 | wip/fuel@aed4bc6 | 3634780 | en.tsv | OK |
| 4 | wip/ux@fd247c0 | fd35468 (+5c8ac3f test) | en.tsv, MainActivity, Repo, LogColumns, HeaderPlan, Metrics | OK + 9 targeted test classes 75/75 |
| 5 | wip/design@4452804 | 3808ad1 | en.tsv | OK + 9 design/λ test classes 60/60 |
| 6 | wip/link@e231c15 | e48776e | en.tsv, EcuService | full run below |

## Conflict resolutions
Helper scripts (scratchpad, re-runnable on a re-merge; exact-text, they stop if a hunk differs):
/private/tmp/claude-501/s/941442678238/scratchpad/int/{tsv_resolve.py,resolve_ux.py,resolve_ux_tsv.py,resolve_design.py}.
- en.tsv (every merge): append-only on both sides, conflict = both tails. Kept ours then theirs, then dropped later lines
  whose key already appeared (tsv_resolve.py; prints keys whose duplicate had another value). `// file` comments kept.
- fuel: only en.tsv (166 lines appended, no duplicate keys).
- ux (fd247c0), resolve_ux.py + resolve_ux_tsv.py:
  - data/Repo.kt load(): both — `lpgOn.value = …` (fuel) and `topIcons`/`alertMute` (ux).
  - ui/HeaderPlan.kt headerPlan(): both params, `gas` (fuel) then `extraDp` (ux); all callers use names.
  - MainActivity.kt TopBar: `gas = rememberLpgBadge()` (now named) + `extraDp = …`; row: CheckEngine, LpgBadge, TopShortcuts.
    (LpgWiringTest's source checks still match.)
  - service/LogColumns.kt: both consts (LPG, LAMBDA); `offered(widebandOn, lpgOn, lambda)` filters all three, so all
    off = beta19 columns; order: old cols, λ (in the first list), wideband 5, gas 2.
  - ui/Metrics.kt Indicator: fuel's `unitNow` + ux's `mixture`/`lambdaSource`; unit = kind ?: unitNow ?: mixture unit.
    ofParam: ecu's RomRaider gauge scale (scale.start/endInclusive) + ux's `mixture = isAfrUnit`.
  - en.tsv: «ещё {} с» was in both with different English («{} s more» fuel, «{} s left» ux): one key serves the LPG
    warm-up countdown and the timed press countdown → «{} s left».

- design (4452804): only en.tsv. Auto-merged EngineGuard checked by hand: ecu (afCorrHi/afLearnHi roles, fineTrim,
  camSkewText, RomRaider.borrowed), ux (sw64_* roles, DefogLog.feed/reset, Alerts.newTrip() in newTrip) and design
  (tripStats, rangeSample/RANGE_KEYS, tripAvg reset in newTrip) all present.

- link (e231c15), resolve_link.py: service/EcuService.kt extras(): both — link's `engineSeenMs = now` stamp and ux's
  `WakeWatch.engineSample(...)`. Auto-merged parts checked by hand: the poll loop keeps ecu's
  `if (fast && EcuLink.sideReads !== client)` gating and the RomProbeJob hook beside link's recoverMute (bounded by
  recoveredAtCycle) / muteEnds / stopLeftoverStream; onSnapshot keeps link's `UnitPower.state.ecuAnswered()` and ux's
  defogger log gate + full-names file restart; BootReceiver keeps ux's WakeWatch.broadcastWake(); WakeWatch has link's
  UnitPower calls before wake(). SsmClient: ecu's readBlock (A0) beside link's read() timing/reprobe (independent paths).
  `node tools/log-upload/test.js`: 20/20.

## Semantic fixes (not flagged by git)
- design × ux, λ: design's styled cards show the trip average from Repo.tripAvg (kept in AFR); ux converts the trip
  min/max for "afr" in tripRangeState but design's tripAvgState only knew DistanceUnits → «Ø14.6» beside «↓0.92 ↑1.05»
  with «Смесь: λ». tripAvgState now converts "afr" through Mixture.shown like tripRangeState (resolve_design.py).
- fuel × ux, CSV full names: fuel's titles «Топливо: 0 бензин, 1 прогрев, 2 газ» / «Расход газа, л/ч (м³/ч)» broke ux's
  «name, unit» rule (LogFullNamesTest.aUnitInTheNameIsTheColumnsUnit; fullName would read «Топливо: 0 бензин»). Now
  «Топливо: 0 бензин / 1 прогрев / 2 газ» and «Расход газа, л/ч или м³/ч», LogColumns.unit("gas_lh") = «л/ч или м³/ч»
  (full name «Расход газа (л/ч или м³/ч)», ≤12 chars for CsvRead.nameAndUnit). en.tsv lines replaced in place
  (they were fuel's own, new in this release) + «л/ч или м³/ч» added.
- fuel × ux, AlertKinds: fuel's `lpgEmpty` alert added to the «Смесь и топливо» group (AlertMuteTest scans raises),
  + 2 en.tsv lines.
- New test app/src/test/java/kg/forester/sg/LogHeaderBeta19Test.kt: all new options off → header byte-identical to
  beta19's (51 keys taken from 7ae1bf9's LogColumns.all minus the wideband group); each option appends after.
- KeepScreenOnTest.windowFollowsTheSetting (64ad0c9): a source check of the old inline `collect { on -> addFlags/
  clearFlags }`, which the keep-screen-on fix (step 0) moved into applyKeepScreenOn. Updated to the new shape and
  made stricter (decorView.keepScreenOn, re-applied in onResume). The main checkout's uncommitted MainActivity change
  (same fix) fails this test there too.
- Checked, nothing to do: Settings keys (no pref key used by two branches; Backup copies whole prefs files and the DB),
  DB version (only fuel touches Db: v5), AlertKinds (scan of every Alerts.raise id after each merge: none missing),
  i18n `python3 tools/i18n/scan.py stats` after every merge: pending = beta19's (62 keys, 3717 chars, all old:
  Torrent/Video/Tpms/…), nothing new pending.

## Build / test status
- Each merge: `:app:compileDebugKotlin` green (perf 11m35s cold, then 4–6 min); ux and design also ran their tests.
- After all six (e48776e): `:app:testDebugUnitTest` 176 classes, 1884 tests, 1 failure (KeepScreenOnTest, see
  above) → fixed in 64ad0c9; `:app:assembleDebug` OK (apk still named …beta19, version untouched on purpose).
- FINAL (64ad0c9): `:app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug` BUILD SUCCESSFUL —
  176 classes, 1884 tests, 0 failures, 0 errors, 0 skipped (all result files fresh); assembleDebug OK.
  i18n scan.py stats: unique 5842, done 5780, nothing new pending. `node tools/log-upload/test.js` 20/20.

## Status: DONE — all six merged, green. Next phase branches from beta20-int.

## Open problems / for a human to double-check
- Reviewers may still add commits on any wip/* branch: `git merge --no-ff wip/<x>` again; the scripts above are
  exact-text and stop if a hunk changed (then resolve by hand the same way).
- ecu × link (not a conflict, worth a look): RomProbeJob's candidate reads go through SsmClient.read, which link
  changed (read-size learning off after a partial answer / for a size answered before, whole-request reprobe). A probe
  read of unknown addresses that the ECU ignores is still a "miss" for the learning; link's reprobe undoes a wrong
  limit within 60 s–10 min. Probe samples cut by a mute recovery count as no answer (ecu's < 3 of 4 rule → no finding).
- Nothing here was run on a device: the merged app is only unit-tested + assembled.
- Scratch worktrees prep/prep2 under the scratchpad were used for trial merges; removed.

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

## Build / test status

## Open problems

# Review state: wip/sensors (independent review)

Reviewed: `git diff 6c18398..29a2106` (8 commits, base beta20-int). Spec: `carpulse-handoff/specs/sensors-audit.md`,
rules: `carpulse-handoff/specs/phase2-rules.md`. Local commits only, never pushed. Review tests:
`app/src/test/java/kg/forester/sg/SensorsReviewTest.kt` (each CONFIRMED case failed on the reviewed code).

## CONFIRMED and fixed

| # | Finding | Fix |
|---|---|---|
| R1 | Idle P/N gate: with fast poll (default on K-line) the TCU is read ≥3.3 s apart and EngineGuard passes it on only ≤2.5 s old, so every 7th sample had no selector. In P/N the `idleMap` limit flipped 43↔48 kPa and its 30 s hold never ran out: an AT in P/N at 43–48 kPa was never told (beta19 told it). LogReplayTest held the TCU 30 s, so it didn't show. | Analyzer holds the last selector 10 s (`PN_HOLD_MS`) |
| R2 | FuelRegulator decided at the first sample past 0.3 bar of spread and kept it for the app's life. After a long idle that sample is the tip-in; one rail sample read before the ECU's MAP (box and ECU read apart) or one injector pulse gave slope ≈0 → FIXED → «давление топлива ниже нормы» silenced for good (beta19 told it) | steady samples only (MAP still 0.5 s), 0.1-bar bins, slope over bin means re-worked each sample, kept for good only with 60 samples in two bins 0.3 bar apart |
| R3 | FuelRegulator not reset by Analyzer.reset (another ROM, demo start/end): the demo box's rail verdict carried into the car | reset with the analyzer |
| R4 | Absolute MAP preset: atmosphere taken off a slot whose formula the owner set to gauge by hand (beta19 workaround: a bar low after the update) and off a CAN value of the same role | only the preset's own a/b and only that slot's own reading; unit «абс» still counts |
| R5 | bankSplit named the bank with the higher correction: +2/−12 (bank 2 rich, e.g. a leaking injector) sent the owner to look for a leak on the healthy bank 1 | the bank corrected more (by absolute value) is named, lean/rich wording; en.tsv lines appended |
| R6 | MisfireWatch: «others flat» was an absolute ≤1, so a dead cylinder (40/min) with 2 stray counts next door gave no alert at all | one cylinder when the second is ≤ max(1, top/4), checked before «several» |

## In progress

- WGDC «—» on a gentle drive (DeadValue: 0 % for 5 min idle→2500 rpm with no boost is a real 0)
- full `:app:testDebugUnitTest` + `:app:assembleDebug`

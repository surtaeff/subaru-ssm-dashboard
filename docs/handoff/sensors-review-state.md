# Review state: wip/sensors (independent review)

Reviewed: `git diff 6c18398..29a2106` (8 commits, base beta20-int). Spec: `carpulse-handoff/specs/sensors-audit.md`,
rules: `carpulse-handoff/specs/phase2-rules.md`. Local commits only, never pushed. Review tests:
`app/src/test/java/kg/forester/sg/SensorsReviewTest.kt` (each case failed before its fix).

## Status (in progress)

| # | Finding | Class | State |
|---|---|---|---|
| R1 | Idle P/N gate: with fast poll the TCU comes ≥3.3 s apart and the guard passes it only ≤2.5 s old, so in P/N the `idleMap` limit flipped 43↔48 kPa and its 30 s hold never ran out (43–48 kPa missed on every AT in fast poll) | CONFIRMED | fixed: selector held 10 s in Analyzer |
| R2 | FuelRegulator decided at the first sample past 0.3 bar spread, for the app's life: a long idle + one tip-in sample with a lagging/pulsing rail → FIXED → «low fuel pressure» never warned | CONFIRMED | fixed: steady samples, 0.1-bar bins, verdict kept only when well filled |
| R3 | FuelRegulator not reset with the analyzer (another car, demo start/end) | CONFIRMED | fixed |
| R4 | Absolute MAP preset: atmosphere taken off a slot whose formula the owner set to gauge by hand (beta19 workaround) and off a CAN value of the same role | CONFIRMED | fixed: only the preset's own formula, only the slot's own value |

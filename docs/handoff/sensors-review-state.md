# Review state: wip/sensors (independent review)

Reviewed: `git diff 6c18398..29a2106` (8 commits, base beta20-int). Spec: `carpulse-handoff/specs/sensors-audit.md`,
rules: `carpulse-handoff/specs/phase2-rules.md`. Local commits only, never pushed. Review tests:
`app/src/test/java/kg/forester/sg/SensorsReviewTest.kt` (each CONFIRMED case below failed on the reviewed code,
the controls passed).

## CONFIRMED and fixed

| # | Finding | Fix | Commit |
|---|---|---|---|
| R1 | Idle P/N gate: with fast poll (default on K-line) the TCU is read ≥3.3 s apart and EngineGuard passes it on only ≤2.5 s old, so every 7th sample had no selector. In P/N the `idleMap` limit flipped 43↔48 kPa and its 30 s hold never ran out: an AT in P/N at 43–48 kPa was never told (beta19 told it). LogReplayTest held the TCU 30 s, so it didn't show. | Analyzer holds the last selector 10 s (`PN_HOLD_MS`) | 6bfb526 |
| R2 | FuelRegulator decided at the first sample past 0.3 bar of spread and kept it for the app's life. After a long idle that sample is the tip-in; one rail sample read before the ECU's MAP (box and ECU are read apart) or one injector pulse gave slope ≈0 → FIXED → «давление топлива ниже нормы» silenced for good (beta19 told it) | steady samples only (MAP still 0.5 s), 0.1-bar bins, slope over bin means worked out again each sample, kept for good only with 60 samples in two bins 0.3 bar apart | 7b17f0d |
| R3 | FuelRegulator not reset by Analyzer.reset (another ROM, demo start/end): the demo box's rail verdict carried into the car | reset with the analyzer | 7b17f0d |
| R4 | Absolute MAP preset: atmosphere taken off a slot whose formula the owner had set to gauge by hand (the beta19 workaround: a bar low after the update) and off a CAN value of the same role | only the preset's own a/b and only that slot's own reading; unit «абс» still counts | aabeb1f |
| R5 | bankSplit named the bank with the higher correction: +2/−12 (bank 2 rich, e.g. a leaking injector) sent the owner to look for a leak on the healthy bank 1 | the bank corrected more (by absolute value) is named, with lean/rich wording; en.tsv lines appended at the end | e6ed826 |
| R6 | MisfireWatch: «the others flat» meant ≤1, so a dead cylinder (40/min) with 2 stray counts next door gave no alert at all | one cylinder when the next is ≤ max(1, top/4), checked before «several» | 85b054e |
| R7 | DeadValue on the wastegate: 0 % from idle to 2500 rpm for 5 min is a real 0 off boost (gentle drive), shown «—» and an empty log column | for the wastegate «busy» is ≥30 kPa of boost; the alternator and the pedal keep the revs | 9e95251 |

Plus a guard test that a sure regulator verdict survives a later failing pump (`aRegulatorOnceSureStaysWhatItIs`, 69ffa5d).

## PLAUSIBLE (documented, not changed)

- A manual car left at the default gearbox setting «at»: `pn` is null, so the idle MAP limit is 48 instead of 43 kPa (43–48 kPa idles not told). Comes from the setting's default, not from the code; worth a check of how often owners change it.
- FuelRegulator FIXED is ambiguous by nature: a vacuum hose off the regulator or a weak pump at its limit also give a flat rail, and then dpHigh/dpLow are silenced. The spec's «FIXED: compare against its own median» check isn't implemented.
- SensorBox VOLT window: a wideband held at the top (≥4.95 V, or AEM X clamped at 4.5 V on overrun) reads «контроллер не готов или ошибка» and `roleHeld` drops the role for 2 s after each one. No blanking in the working range (REFUTED for «a working non-AEM wideband blanked»).
- C-06 CAN valid gate only on channels added from now on (saved beta19 channels unchanged); an invalid frame keeps the last value up to the 3 s age-out (the mux's semantics).
- Misfire counters polled every round, not the slow round the spec asked for: +4 addresses (+6 on an H6) per round on capability-55 ECUs, ~13–16 % longer K-line round. Fix needs the poll loop (outside this zone).
- mafMax: if P18 is forced by hand-set capability bits and the ECU returns 0xFF (5.10 V), a false WARN; and a hand-set misfire address mapped onto live RAM could false-WARN.
- Fuel count: E10 via OBD PID 52 (if ticked) or the flex role shifts the count ~3.6 % against a calibrated k (E85 ~1.5×); the petrol path is otherwise numerically the same (λ·14.7 in double vs float differs ~1e-8). `leanCut` changes OBD petrol overrun counting (intended, F-02).
- Diesel by MAF with an SSM λ saturating at 1.99 overestimates when P156 (injection quantity) is absent.
- SSM1 1992–94 NA ini ROMs (72 32, 74 32 A1, 72 32 A5, 73 32): the timing card now uses MB_ADVSRAW with the nonlinearity borrowed from 72 34 (turbo); not verified on these ROMs.
- `Fuel.diesel` / `FuelCalc.cylinders` aren't reset when switching to OBD; `chooseRoles` gating by carTurbo/cylinders is evaluated once per rrAvailable change.

## REFUTED / OK

basePoll / chooseBaseAddresses (drops only what skip discarded; caps ⊆ full); ELM `frames()` parser (single ECU and K-line unchanged; interleaving no worse than before); merged bitmaps, readiness merge, multi fallback (ask.first() = 0x0C); PID 87 formula; DiagRulesTest change legitimate (adds a referenced-regulator drive, same assertions); regenerated ssm1_engine.json: only intended entries (MB_ALPHAU, MB_ADVSRAW, RTRD/COADJ p 0→2, roms 15/16/21–24); AlertKinds + en.tsv present for bankSplit/misfire/mafMax; 5EAT detector by ecu_ids names; CAN DBC valid bits (AEM 55|1, rusEFI 8|1); roleHeld @Synchronized; misfire counter IDs P63/P64/P69/P70/P151/P152.

## Tests

- Targeted after the fixes: SensorsReviewTest 10, MisfireTest 7, SensorFixesTest 14, I18n 27, AnalyzerTest 46, DiagRulesTest 28, IdleGateTest 10, LogReplayTest 4, FuelRegulatorTest 4: all green.
- Full `:app:testDebugUnitTest :app:assembleDebug` via gbuild.sh on 69ffa5d + this file (2026-12-19): BUILD SUCCESSFUL, 184 classes, 1946 tests (1936 before + 10 review), 0 failures, 0 errors; debug APK built.

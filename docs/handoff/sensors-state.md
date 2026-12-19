# Handoff: sensors agent (worktree cpwt-sensors, branch wip/sensors)

Updated: 2026-12-19. Base: beta20-int 6c18398. Local commits only, never pushed. Version/README/changelog/latest.json
untouched. Spec: `carpulse-handoff/specs/sensors-audit.md` (finding ids below are its ids).

## Done (code + tests)

| Unit | What | Files | Tests |
|---|---|---|---|
| S-01/S-02/S-12 | Idle air/MAP/AVCS rules and the IdleRef table only in P/N (an AT in D: MAP 46 kPa, +15 % air was a false «air» fault); AT without TCU data gets a 48 kPa limit; H6 gets 1.8 g/s/L; A/C on skips the MAF-high check; TCU decode bounds | ssm/TcuParams.kt, service/Analyzer.kt | IdleGateTest (10) |
| B-15 | Fuel pressure «over the manifold» needs a referenced regulator: slope of rail vs manifold decides REFERENCED/FIXED; «high» only when referenced, «low» skipped when fixed | service/FuelRegulator.kt, service/Analyzer.kt | FuelRegulatorTest (4); DiagRulesTest.fuelPressureAgainstTheManifold updated (drives a minute first so the regulator is known) |
| B-01 | Wideband volts outside the controller window (preset uMin/uMax, AFR role default 0.05–4.95 V) read as «контроллер не готов или ошибка»; the SensorBox AFR stands in for the ECU's only after 2 s continuous | data/SensorBox.kt, service/EngineGuard.kt, hardware/sensorbox/sensors-catalog.json | SensorFixesTest |
| B-02/B-03 | ESP32-S3 pull-up to 3V3 (not 5 V) in the wiring text; optional 100 k pull-down hint for open-wire detection | ui/SensorBoxUi.kt | — (text) |
| B-04 | Divider (250 k) taken out of NTC/RES resistance on ESP32-S3 analog pins | data/SensorBox.kt | SensorFixesTest |
| B-06 | Absolute pressure units («абс», abs, psia) and MAP presets subtract the atmosphere in roleBar | data/SensorBox.kt, data/Derived.kt | SensorFixesTest |
| B-10 | Flex-fuel temperature formula typo 41.5 → 41.25 | docs/knowledge/sensors-catalog.md | — |
| C-06 | AEM/rusEFI CAN wideband channels gated on their validity bit | data/CanProfiles.kt | SensorFixesTest |
| C-13 | Haltech XML `tragetId` → `targetId` (brake pedal by input 230) | assets/can_profiles/haltech_v3_can.xml | SensorFixesTest |
| C-01..C-03, C-14 | SSM1: switch bytes 0x1343–45 no longer «wastegate»; 7440xx A/F correction kept off the snapshot (MB_ALPHAU); non-linear advance 0x1323 as raw (MB_ADVSRAW); SVX trims averaged; regenerated JSON (diff verified: only these entries changed) | tools/ssm1/build_ssm1.py, assets/ssm1_engine.json, ssm/SsmP1Defs.kt | SensorFixesTest |
| F-01/F-02/F-03/A-15/S-15 | FuelSpec (petrol 14.7/745 unchanged, diesel 14.5/832, ethanol blends); diesel by P156 injection quantity, else MAF/(14.5·λ), else no figure; petrol lean-λ overrun cut only without an injection time (an SG sends a constant λ 1.70 while injecting); diesel AFR display ×14.5 | ssm/FuelSpec.kt, service/TripTracker.kt (FuelCalc), ssm/EcuParams.kt, service/EngineGuard.kt (P156 role), service/EcuService.kt (one line: Fuel.diesel) | FuelKindTest (6) |
| O-01..O-04 | OBD: supported-PID bitmaps merged over all units; ELM multi-frame parser takes other units' frames before/after the length line; MIL/DTC count over all units; one silent poll no longer drops multi-PID for good; PID 87 for MAP where supported | ssm/Obd2.kt, ssm/ObdPids.kt | ObdMultiUnitTest (7) |
| S-03 | Base poll leaves out what the init rules out (`EcuParams.basePoll`, used in chooseBaseAddresses only) | ssm/EcuParams.kt, service/EcuService.kt | SensorFixesTest |
| S-04 | DeadValue: alt duty / WGDC / pedal constant for 5 min from idle to ≥2500 rpm → null («—»), alive at first change | ssm/DeadValue.kt, service/EngineGuard.kt | SensorFixesTest |
| S-06 (part) | 5EAT cars not guessed with the 4EAT table; gear gauge top follows the highest TCU gear; lockSlipF in 3rd–5th | service/Gears.kt, ui/Metrics.kt, service/Analyzer.kt | SensorFixesTest |
| S-09 | Main AVCS byte range −20..70 | ssm/EcuParams.kt | SensorFixesTest |
| A-01 | Misfire counters P63/P64/P69/P70/P151/P152 (where the ROM lists them) → MisfireWatch: one cylinder ≥5 in 60 s → WARN «misfire», several ≥3 → INFO; warm ≥40 °C and 30 s after start | service/MisfireWatch.kt, service/Analyzer.kt, service/EngineGuard.kt, data/AlertKinds.kt | MisfireTest |
| A-03 | MAF voltage P18 (turbo cars) ≥4.95 V for 0.5 s at >1.5 g/rev → WARN «mafMax» | same | MisfireTest |
| A-05 | H6 bank-2 trim P5 (six cylinders only): banks >10 % apart for 60 s in closed loop → WARN «bankSplit» | same | MisfireTest |
| Guard | LogReplayTest: three real drives (EJ20T 4EAT, EZ30 5EAT, A41009 AT) through the rules with sample-and-hold between the logged samples; no WARN/DANGER; a control case shows the replay reaches a warm idle. Fixtures: ECU/TCU answers only (no device id, car name) | app/src/test/resources/logs/ | LogReplayTest (4) |

en.tsv: block `// wip/sensors` at the end.

## Commits (wip/sensors)

dc78b65 SSM1 · 89b9525 CAN · 3306503 OBD · 71bbd3f SensorBox · 4ac5971 fuel/poll list · e0c586a rules ·
then LogReplayTest + this file. Full `:app:testDebugUnitTest` 1936 tests, 0 failures; `:app:assembleDebug` OK (2026-12-19).

## Poll cost added (K-line, 4 bytes per address per round)

Misfire counters: 4 addresses on a four, 6 on an H6, only where the ROM lists them (cap byte 55, about 2005+).
MAF volts: 1 (turbo only). P5: 1 (H6 only). P156: 2 (diesel only). S-03 removes 1–4 unsupported addresses
on the ECUs whose init rules them out, so on those the round is no longer than before.

## Not done (see report)

S-05 (hand-set capability bit sentinels: needs the poll loop), S-07 (lock-up DANGER in the logs-owned poll loop),
B-05 (Vcc trim UI), A-02 beyond the existing range byte (0x6C/0x6E not read: a TCU may refuse the extra bytes),
A-04, O-05 4F scaling (rule unverified; PID 87 used instead), O-06..O-09, misfire log columns, no 5EAT ratio table
(ratios/final drives not checked against a manual: such cars wait for the TCU's own gear).

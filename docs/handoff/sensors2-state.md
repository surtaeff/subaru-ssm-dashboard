# Sensors round 2 (wip/sensors2): state

Base: beta20-int 8657144 (wip/sensors + the review's fixes + wip/logs + the misfire slow round). Rules:
`carpulse-handoff/specs/phase2-rules.md`. Spec: `carpulse-handoff/specs/sensors-audit.md`. Local commits only.

## Items

| Item | State | What | Tests |
|---|---|---|---|
| S-05 hand-set capability bits | DONE | `service/HandBits.kt`: every value behind a bit the driver set by hand (bit in the applied init, off in the ECU's own) stays hidden for its first 10 reads; only 0xFF (or only 0x00 where 0 is out of range: timing, MAP, atm, battery, boost, A/F, knock, AVCS, λ, throttle motor; a RomRaider value whose raw 0 is far off its gauge) → left out for the connection, journal «bit X.Y set by hand, the ECU answers 0xFF at … left out» once a run; any other answer frees it at once. Multi-byte values judged whole. Reads <100 ms apart count once. Wired: every `EcuParams.decode` in EcuService goes through `decodeEcu` (probe + live skip set), the RomRaider path through `Watch.withoutHandJunk`. The bits' dialog (EcuCapsUi) says «ЭБУ отвечает здесь одним и тем же байтом…» on a junk bit. Plus the review's mafMax/misfire item: the alert roles `mf1..mf6` and `mafV` are never taken from a hand-set bit (`EcuCaps.byHand`; a hand-set address may sit on live RAM) | HandBitsTest 10 |
| C-04 SSM1 ROM ids 0xBE/0xF8 | DONE (F8), BE left unmatched on purpose | `SsmP1Client.extractId`: an `F8 xx xx` head taken like a `7x` one (three bytes repeating). FreeSSM's own definitions mark `BE 00 00` «no real RomID, depends on SSM protocol (SSM0pre88)», a protocol this client doesn't speak. How F8 units answer is UNVERIFIED (no log) | Ssm1FixesTest (2 of 6) |
| C-05 SSM1 values expire | DONE | `service/Ssm1Values.kt`: a failed read (or a byte the conversion refuses) counts; fast values (rpm, speed, throttle) go after 2 failed reads in a row (~1–2 s at SSM1's pace), the slow ones after 3 failed turns, an unticked one at once | Ssm1FixesTest (4 of 6) |
| S-07 lock-up «не держит» | DONE | `service/LockWatch.kt`: full lock-up only (duty ≥ 90 %, `LockState.of` too), slip > 10 % above 1200 rpm, the ECU's rpm and the TCU's turbine read < 300 ms apart (a sample read apart keeps the count but proves nothing), steady speed (< 1.5 km/h/s since the last sample, ≤ 5 s back), held 3 s. «lockSlip» lowered DANGER → WARN (AlertKinds `canBeDanger` off: both its alerts are WARN now) | LockWatchTest 6, LogicTest unchanged |
| Review: manual on the default «at» | DONE (by ROM only) | `Gears.manualByRom` / `Gears.automatic(setting, car)`: the ECU id base's «… MT» (or «6MT») makes the rules take a manual when the setting is left at «at»; «AT», «5EAT», «CVT» an automatic; «MT/AT» or an unknown ROM: the setting. RuleInput.automatic uses it (idle MAP limit 43, gear by ratio, knock at a shift). Not the TCU's silence: VWBNW9VF's automatic (ROM «… AT») never answered as a TCU either. Journal line once at connect. Limit: of the 18 logged devices only 6 ROMs are in the id base (most NA SG ROMs aren't), so it helps few of today's owners | ReviewItemsTest 3 of 4 |
| Review: FuelRegulator FIXED ambiguity | DONE | `FuelRegulator.railMedian`: the median of the rail's first 300 steady samples (0.05-bar bins). Analyzer `boxRules`: a FIXED regulator's rail mean over 5 s held 10 s more than 0.5 bar below its norm → «fuelDp» WARN (pump, filter, hose), above → INFO (the spec's B-15 «own median ±0.5 bar») | FixedRailTest 4 |
| Review: car globals on OBD / SSM1 | DONE | `EcuService.carNotFromRom`: OBD session start and SSM1 session start reset `FuelCalc.cylinders` (SSM1: 6 for FreeSSM's «1994 SVX»/«3.3 MPFI», else 4), `Fuel.diesel` (OBD's PID 51 still says diesel via Fuel.current) and `Gears.car` | ReviewItemsTest 1 of 4 |
| A-04 fuel pump duty | DONE | Role `fpDuty` = P47 (turbo car, not a hand-set bit), RuleInput.fuelPumpPct; Analyzer `pumpLimit`: duty ≥ 95 %, λ > 0.85, ≥ 50 kPa of boost, throttle ≥ 80 %, held 1.5 s → «fuelPump» INFO (AlertKinds BOOST group). The card: P47 is on «Датчики» as any standard parameter. No logged ROM has had P47 read: thresholds UNVERIFIED in the field | PumpDutyTest 4 |
| B-05 Vcc trim | DONE | `SensorBox.vccTrim` per box id (kept in the sensorBox JSON), `setVccTrim(id, multimeterV, boxMv)` (±15 % at most, else refused), applied to VOLT inputs only (ratiometric senders don't use the 5 V figure), not on the ESP32-S3 (its ADC reads volts itself). UI: «Питание 5 В коробки» block in a VOLT input's settings (SensorBoxUi.BoxVccTrim) | VccTrimTest 5 |
| O-05 PID 4F rescale | in progress | | |
| O-06 stale OBD values | in progress | | |
| O-07 WOT via relative PIDs | in progress | | |
| O-08 labels | in progress | | |
| O-09 OBDb clamp/sign | to do | | |
| Misfire CSV columns | to do | | |

## Build / tests
- Targeted (2026-12-19): HandBits 10, Ssm1Fixes 6, LockWatch 6, FixedRail 4, ReviewItems 4, PumpDuty 4, VccTrim 5 and Logic, I18nCoverage, AlertMute, FuelRegulator, DiagRules, Ssm1, SensorsReview, IdleGate, SensorBox: green.
- en.tsv: block `// wip/sensors2` at the end.

## Open / for a human
- Nothing was run on a device yet.

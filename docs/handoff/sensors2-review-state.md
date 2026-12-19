# Review state: wip/sensors2 (independent review)

Reviewed: `git diff 8657144..36b3988` (4 commits). Spec: `carpulse-handoff/specs/sensors-audit.md`, rules:
`carpulse-handoff/specs/phase2-rules.md`. Local commits only, never pushed. Review tests:
`app/src/test/java/kg/forester/sg/Sensors2ReviewTest.kt`. Each CONFIRMED case below failed on the reviewed code; the
by-wire control passed on both.

## CONFIRMED and fixed

| # | Finding | Fix | Commit |
|---|---|---|---|
| Q1 | O-05: the engine-off check could rescale a **normal** car's MAP. It took 3 polls in a row within 6 kPa of PID 33 by one scale and not the other. After the engine stops with the key on, the manifold fills from ~30 kPa to the atmosphere. On the way it passes the reading that, × D·10/255, equals the barometer (71 kPa for 340 at 95). A unit whose 4F says 340 but whose 0B is standard (the very case the gate exists for) was judged SCALED at 3 kPa per poll. Its MAP then read a third high for the rest of the connection (idle 35 → 47, boost wrong). | Votes must stay within 2 kPa of the first vote and hold for 2 s. A running engine or a missing barometer resets them. `see()` now takes the time; ObdRound2Test's calls pass it, and its Obd2 case polls 1 s apart. | 11aa8c9 |
| Q2 | O-07: ThrottleSpan assumes floored is 60 points above shut until the driver floors it. **A car whose PID 11 already spans 0–100 %** read 92 % at its first 55 % of a connection. A cable car (12 % shut, 90 % floored) read 97 % at 70 %. Both count as full throttle for TripTracker's boost enrichment and TurboWatch's «heavy» check, and «heavy» at MAP ≈ baro can mark a turbo car NON_TURBO. beta19 needed 90 % itself. | A shut reading under 5 % is taken as the opening, unchanged. Obd2 gives `openingPct` from PID 11 only on a car by wire (it has pedal PID 49/4A). Otherwise the checks use the throttle's own figure, as in beta19. ObdRound2Test's Obd2 case gets PID 49. | 54135a6 |
| Q3 | S-05: HandBits treated a raw 0 as junk for the A/F sensor's λ. An unheated sensor reads 0 with the key on and the engine off. Ten reads at a key-on connection hid a real sensor behind a hand-set bit for the whole drive. decode already maps 0 to «no λ», so the zero rule hid nothing extra. | AF_SENSOR removed from ZERO_BAD. A 0xFF answer is still junk. | 5384a05 |

Asked for and done: **0B verdict persisted per car**.
- `ObdScaleMemo`: a settings text «obdMapScales» keyed by the VIN, or by the unit's 09 0A/04 name and calibration when there is no VIN. It also stores 4F's MAP max, so a different unit isn't matched. It keeps 20 cars.
- `ObdMapScale.restore` and `Obd2.restoreMapScale` apply the stored verdict from the first poll. The connection's own engine-off evidence still overrides it, and an overridden verdict is saved again.
- Commit: 11aa8c9, test `theScaleSettledBeforeIsTakenAtOnceAndStillChecked`.

## PLAUSIBLE, fixed at the owner's request (round 2)

| # | Finding | Fix | Commit |
|---|---|---|---|
| P1 | S-07 LockWatch: the steady-speed gate compared whole km/h over 0.5–1 s. One 1 km/h tick of a steady 90.5 read 1.5–2 km/h/s and restarted the 3 s count, so a real slip on a road with speed jitter could go unreported. | The speed change is measured against the newest engine sample at least 2 s old (a sliding 5 s window). A tick is then 0.5 km/h/s; a real 3 km/h/s still counts as not steady. LockWatchTest's runs are 1 s longer (the count starts 2 s in), and its read-apart case steps 2 s. | 9a5cb74 |
| P2 | O-09 OBDb ranges: a value more than 5 % past min…max became «—», where OBDb's own decoder holds it at the bound. Where `max` is a gauge's range (8500 rpm on «max 8000») valid readings were lost. With a min and no max, a signed value under the min also became «—» (it passed before). | With no max, nothing is held, as before. Past the range a value is held at the bound, except a unit's all-ones «not available» (for a signed value, the sign bit alone) more than 5 % past it. ObdRound2Test's cases are unchanged. | a8a6e79 |
| P3 | HandBits read the RomRaider list once per connection. A parameter behind a hand-set bit that appeared later (logger profile, definitions or own addresses edited while connected) was never checked. Separately, the dyno's short list used the decode's skip set, which hides a value while it is checked. A throttle behind a hand-set bit therefore left the dyno without its short list for the first reads. | The watch's refresh passes the new list to `HandBits.extend`, which keeps what was already found. The dyno uses `skippingJunk`, which leaves out only values found junk; a value still being checked is read on and hidden. | 762ba07 |

## PLAUSIBLE (documented, not changed)

- **Fixed-rail norm (fuelDp):**
  - The norm is the median of the run's first 300 steady samples, so a pump already weak at the start of the run is never told.
  - A variable-pressure returnless system (other makes, rail 2.7–4 bar by load) could get «выше обычного» INFO, or a WARN if it classifies FIXED. Subaru's fixed systems are fine.
- **C-04:** an `F8 xx yy` head is taken as an id when its three bytes repeat. The `streamed` guard covers a data byte of F8, but not a streamed address whose high byte is F8 (not used by this client today). How F8 units answer is unverified.
- **MT by ROM:** only the last word of the id base's name is used. 104 of 651 names say nothing, so those cars rely on the setting.

## REFUTED / OK

- **HandBits poll cost:** one map lookup per read address per sample. The value-map copy in `withoutHandJunk` happens only while something is hidden. No per-sample I/O.
- **Genuinely supported values:** shown from the first non-0xFF (or non-0) answer. RomRaider groups are judged by all their bytes. Base pairs MAF and RPM are judged as pairs.
- **SSM1 values (C-05):** misses are counted per key; fast values expire after 2 failed reads, slow ones after 3 of their own turns.
- **SVX six cylinders:** set via `carNotFromRom`.
- **O-06:** `answered` is filled for every read path (multi, single, K-line). Only polls that brought something count.
- **O-08:** the PID 13/1D layouts are mutually exclusive per J1979 and the B1S1…B4S2 order is right. PID 03 and 51 labels apply only to whole values; the CSV keeps the numbers.
- **Misfire CSV:** roles are chosen in `EngineGuard.process` before the first sample is logged, so the header doesn't split. With no counters the header is beta19's.
- **B-05 Vcc trim:** the factor is multimeter ÷ reported, applied to the reported Vcc (correct for a bandgap error). The firmware sends its EEPROM id.
- **Car globals reset on OBD:** FuelCalc.cylinders is unused there (no injector pulse width).
- **A-04 fpDuty:** turbo cars only, never from a hand-set bit, INFO only.
- **Gears.manualByRom:** «MT/AT» and unknown ROMs fall back to the setting.

## Tests / build

- Targeted after round 1: Sensors2ReviewTest 6, ObdRound2Test 19, HandBitsTest 10, ObdDiagTest 16, ObdMapFuelTest 9, ObdMultiUnitTest 7, I18n 27: all green. Full run on 5384a05: 2088 tests, 0 failures.
- Targeted after round 2: Sensors2ReviewTest 9, LockWatchTest 7, HandBitsTest 10, ObdRound2Test 19, ObdDiagTest 16, LogicTest 5, DynoTest 37: all green.
- Full `:app:testDebugUnitTest :app:assembleDebug` via gbuild.sh on 762ba07 (2026-12-19): BUILD SUCCESSFUL, 206 classes, 2091 tests (2082 before + 9 review), 0 failures, 0 errors; debug APK built.

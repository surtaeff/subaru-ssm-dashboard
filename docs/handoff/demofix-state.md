# wip/demofix: state

Branch `wip/demofix` from `beta20-int` @ 8151ccc, worktree `~/AndroidStudioProjects/cpwt-demofix`. Not pushed.
Version, README, changelog, latest.json and en.tsv are unchanged. No new UI strings.

## 1. LPG («ГБО») in the demo: DONE

**What was wrong.** `TripState.lpg` was only set by `TripTracker.publish()`. The demo loop (`EcuService.demoLoop`)
writes `Repo.trip` itself and never runs the tracker. The Link demo skips the tracker (`if (!Repo.linkDemo.value)
tracker.process(…)`). With LPG on, the demo therefore never had an `lpg`. The result: no «ГАЗ» header mark, the
«ГБО: газ» card fell back to the settings' counters («На бензине»), and the home values lpgLeft/lpgPer100/lpgRange
showed «—».

**What changed.**
- New `service/LpgDemo.kt`:
  - `LpgCfg`: the gas settings for one sample, read through `LpgCfg.of(settings)`.
  - `lpgNowOf(...)`: the screens' `LpgNow` figures. The drive and the demos share it.
  - `LpgDemo`: the drive's own `LpgSwitch` with the driver's rules (coolant ≥ switchC, the delay from the start,
    min rpm, Авто/Всегда бензин/Всегда газ), and the burn split with `LpgCalc.split` (gas = petrol-equivalent × k).
- The demo's gas is kept apart the same way as the demo's petrol:
  - it is counted in `LpgDemo.gasL`, in memory only;
  - nothing goes to `lpgUsedSince*`, `pendingGas`, buckets, trip rows or the settings;
  - the cylinder level is made up: 62 % of a full one (`lpgTankL × lpgFillPct`, or 40 L propane / 16 m³ methane when
    the size is not set), less the demo's gas. The demo's petrol tank works the same way (62 %);
  - the demo's in-memory `demoTrip` gets `gasL`/`gasKm`/`gasEqL`, so the card's trip lines work.
- `EcuService.demoLoop`: steps `LpgDemo` on each sample and publishes `lpg` with the rest of the demo's `TripState`.
  When the demo ends, `TripState()` clears it as before.
- Link demo: `onSnapshot` has `else linkDemoLpg(snap, now)`. Only `TripState.lpg` is set, from a `LpgDemo` and
  `FuelCalc.litersPerHour(snap, fuelK)`; no trip is made. `linkDemoLpgOff()` after the Link session clears `lpg`; a real
  drive's tracker sets its own again with its next sample.
- `TripTracker.lpgNow` now calls `lpgNowOf(...)`. Same formula as before (k, rules, left with pendingGas, usable,
  measured average, inst only on gas, wait).
- The «gas ran out» alert is not raised in the demos. The made-up level does run dry after ~200 km of demo driving,
  and then the switch goes to petrol as a car's count would.

**Tests.** `LpgDemoTest`, 7 tests:
- the demo car waits, then goes on gas at 60 s with the revs up, and stays on gas;
- the badge, status, level, range and inst are right; gas = eq × k;
- waiting shows «50 с»;
- a cold-start rule above the coolant, and the overrides, are followed;
- LPG off: nothing shows;
- the made-up level; running dry;
- a stopped engine restarts the wait;
- a source check: the demo loop and the Link demo never touch the refill counters, buckets, trip rows or the tracker.

**Emulator** (debug APK, `-PbundlePacks=true`; LPG on, `lpgTankL` 50, `--ez demo true --ez skipSetup true`):
- `shots-v2/lpg/02-home-demo-gas-pill.png`: the «● ГАЗ» mark in the header.
- `shots-v2/lpg/07b-home-gas-cards-values.png`: Газ в баллоне 25 л, Расход газа сейчас 11.1 л/100, Запас хода на газу
  205 км.
- `shots-v2/lpg/03c-fuel-lpg-card-on-gas.png`: «ГБО: газ»: «На газу», 25 л, 61 %, Запас хода на газу 205 км; the
  consumption gauge says «На газу · 13.1 л/ч».
- Before the switch (scratch): the header shows «○ 51 с» while waiting for the delay.

## 2. Classic scene paint (SF, BH «chameleon»): NOT A BUG, the default paint

- The paint is the pref `carPaint` in `shared_prefs/settings.xml`. On the emulator the key is **absent**, so
  `Settings.carPaint` gives its default **"chameleon"** (`data/Repo.kt`, `p.getString("carPaint", "chameleon")`;
  `Repo.carPaint` also starts as "chameleon").
- With "chameleon", `FrameSource.decode` loads the plain `car_NNN` frames. Every body's `car_` pass, including the SG5
  in assets, is rendered in the purple/gold chameleon livery (`render_turntable.py --paintmode chameleon`). Checked by
  decoding `car_009` of SG5, SH, SF, BH and BM.
- The night scene draws the car through `NightCar`, which darkens it. So the night shots look «normal», but they are
  the same chameleon frames.
- The paint path works for the pack bodies. With `carPaint=silver` (needs the `white_` + `mask_` frames), SF and BH
  render silver in the classic scene:
  - `shots-v2/demofix/01-SF-classic-chameleon-default.png` vs `02-SF-classic-silver.png`
  - `shots-v2/demofix/03-BH-classic-chameleon-default.png` vs `04-BH-classic-silver.png`
- Nothing changed in the code. If the owner wants a plain paint for new installs, that is a product decision:
  change the default of `carPaint`.

## 3. BM rotation step: NOT REPRODUCED, the data is consistent

- All 16 `packs-src/car_*` bodies, `assets/car` (SG5) and `assets/car_gt3r` have:
  - 72 frames, `car_000…071`;
  - `driveFrame` 43.
- Silhouette symmetry (alpha mirror IoU over all 72 frames) gives front = frame 7 and rear = frame 43 for BM, BP, BH
  and SF alike. The frame widths match frame by frame, and side frame 25 has the nose to the left in all of them.
- The code turns by `angle -= drag / 9f` (400 px ≈ 44 frames) from `carStartAngle(driveFrame)`. Nothing in it depends
  on the model.
- On the emulator: night scene, parked, `input swipe 900 175 500 175 400`. BM, BP and SH all land on the same front
  3/4, already 0.3 s after the swipe and unchanged at 6 s:
  - `shots-v2/demofix/10-BM-night-*.png`, `11-BP-…`, `12-SH-…`
- The old 08-BM-night-34 most likely caught an intermediate frame. Turning 43→71 passes the front view (frame 7)
  about 8 frames before the end, and a frame is only shown once it is decoded. Another possibility is a different
  swipe in that run.
- `CarTurnStepTest` locks the frame count, numbering and driveFrame across all bodies.

## Emulator sessions

- Each session went through `emu.sh`:
  - pulled the installed APK (another agent's beta19 debug build);
  - backed up `shared_prefs` + `databases` with run-as tar and sha256;
  - installed ours and set the prefs;
  - put their APK back and restored the data. The sha256 list was byte-identical after each of the 3 sessions.
- One attempt found the emulator offline (it had rebooted). The script now aborts before touching anything if the
  device is offline or the backup is incomplete. Nothing was changed on the device in that attempt.
- Scripts: `/private/tmp/claude-501/s/941442678238/scratchpad/demofix-emu/` (lib.sh, s1.sh LPG, s3.sh 3D).

## Last full run

`:app:testDebugUnitTest :app:assembleDebug` after the CarTurnStepTest commit: BUILD SUCCESSFUL, 2469 tests, 0 failures, 0 skipped
(272 classes; LpgDemoTest 7, CarTurnStepTest 1 are new).

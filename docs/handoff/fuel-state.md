# wip/fuel — state for resuming

Worktree: `/Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-fuel`, branch `wip/fuel`, base = released 1.0-beta19.
Build/test only through `/private/tmp/claude-501/s/941442678238/tools/gbuild.sh <worktree> <tasks>` (one gradle at a time machine-wide).

## Goal (from the brief)
1. **LPG/ГБО support**, default OFF and no effect when off.
   - Settings «ГБО (газ)»: enable, propane/methane, switch coolant °C, delay after start, min RPM, tank size and fill %, coefficient k with auto-calibration, gas price, override Авто / Всегда бензин / Всегда газ.
   - Pure state machine PETROL → WAITING → GAS.
   - Separate accounting for petrol and gas, plus DB migration 4→5.
   - Gas refills.
   - UI: header «ГАЗ» pill, fuel screen card, gauge values.
   - CSV fuel-mode column.
2. **Fuel coefficient fix**: range 0.3..3.0, explicit errors, comma decimals, the reason a calibration was skipped, and the suggested k.
3. **Editing refills**: tap a row to edit date/time, litres, price, full and fuel type, or delete it (with confirmation). The date can be set when adding.

## DONE (all in the working tree; checkpoint commit "WIP: …")
- `service/Lpg.kt`:
  - FuelMode, LpgOverride, LpgRules
  - LpgSwitch state machine (in memory only; a gap > 120 s or 3 s with the engine off counts as a stop)
  - LpgNow, FuelSplit
  - LpgCalc (split, usable, left, measuredPer100 over 300 km on gas, saved, badge, status)
- `service/RefillBook.kt`:
  - FuelCal: K_RANGE 0.3..3.0; at most ±25 % per step; ODD → CONFIRMED when two intervals agree within 15 %
  - TankCounters
  - RefillBook: pure `add` / `afterChange` / `suggestion`, plus the Android-bound `add` / `edit` / `delete` / `applyK` under `RefillBook.lock`, with `flush` hooked to TripTracker
  - RefillDate
  - Behaviour:
    - a back-dated refill uses `Db.usedSince` (buckets)
    - an older-than-newest refill goes to the journal plus `afterChange`
    - edits never change k
- `service/FuelInput.kt`: parses comma or point; per-field Russian errors; `fuelForm`, `lpgForm`.
- `data/Db.kt`:
  - VERSION 5
  - `CREATE` / `V5_COLUMNS` (add-only; idempotent through a PRAGMA table_info check)
  - empty `onDowngrade`
  - the gas columns in trips, refills and buckets
  - `refills(gas)`, `updateRefill`, `usedSince`; SQL exposed in the companion for tests
- `data/Repo.kt`:
  - `fuelK` range is now `FuelCal.K_RANGE`
  - new `fuelOddK` and all `lpg*` settings
  - `Repo.lpgOn` / `lpgVersion` flows
  - `TripState.lpg`
- `service/TripTracker.kt`:
  - LpgSwitch step per sample
  - split into petrol/gas pending counters; flush under lock
  - trip gas fields
  - bucket gas columns
  - `lpgNow` publish
  - alert when the gas runs out
- `service/LogColumns.kt`: `fuel_mode` and `gas_lh` at the end, only when LPG is on.
- UI:
  - `ui/LpgUi.kt`: LpgBadge, LpgModeDialog, LpgCard, LpgSettings
  - `ui/RefillEditor.kt`: DateTimeStepper, RefillEditDialog
  - `ui/FuelScreen.kt`: RefillsTab rewritten (RefillLogic removed), gas card, columns, costs
  - `ui/LogSettingsScreens.kt`: FuelSettings validation
  - Metrics: lpgLeft, lpgPer100, lpgRange
  - HeaderPlan `gasDp`; MainActivity / CompactScreen badge
  - CarSetup section
  - InfoTexts, ExtraCards, HomeLayout / FuelBoard defaults (lpg cards off)
  - GaugePanels, HomeEditor, MyScreen, HomeScreen
  - RulesHost and HealthScreen read petrol refills only
- i18n: en.tsv lines for all new strings (scan.py merge).
- Tests written: LpgSwitchTest, RefillBookTest, FuelInputTest, DbMigrationTest (through the sqlite3 CLI), LpgWiringTest.
- `:app:compileDebugKotlin` was **green** before the last small edits (RefillBook older-refill branch, `per100` use in TripTracker, LpgUi override copy, Db `allTotals` removal).

## IN PROGRESS / exact next step
1. Run the targeted tests (a background run may still be queued; its log is at `/private/tmp/claude-501/s/941442678238/scratchpad/fuel_t1.log`):
   `gbuild.sh <wt> :app:testDebugUnitTest --tests 'kg.forester.sg.LpgSwitchTest' --tests 'kg.forester.sg.RefillBookTest' --tests 'kg.forester.sg.FuelInputTest' --tests 'kg.forester.sg.DbMigrationTest' --tests 'kg.forester.sg.LpgWiringTest' --tests 'kg.forester.sg.FuelBoardTest' --tests 'kg.forester.sg.SettingsMapTest' --tests 'kg.forester.sg.DistanceUnitsTest' --tests 'kg.forester.sg.I18nCoverageTest' --tests 'kg.forester.sg.CheckEngineTest' --tests 'kg.forester.sg.InnovateTest' --tests 'kg.forester.sg.RateParityTest'`
   - None of the new tests has run yet. Expect a few assertion fixes.
2. Fix failures, then run the full `:app:testDebugUnitTest`. Note pre-existing failures separately.
3. Self-review the diff, then make the final commit (no push).
   - Don't stage `.claude-flow/` or the pre-existing `.kotlin/errors` deletions.
   - Commit messages end with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## REMAINS / not done
- Voice commands for LPG: skipped (not trivial; marked optional).

## Known risks
- An older app version restoring a v5 backup has no `onDowngrade`, so it crashes on open. From this version on, downgrades are tolerated.
- After an app restart mid-drive, gas is counted as petrol until the delay passes again (≈1 min).
- Methane is always shown in m³/100 km, even in miles mode.
- Editing a refill never recomputes `odoComputedL` or k. Instead it offers «Применить k» from `suggestion`.
- Buckets are kept 35 days, so a refill back-dated further than that gets `since` ≈ 0.
- The CSV gas columns appear only while LPG is on (the logger restarts on toggle).
- `onUpgrade` is verified through the same SQL run by the sqlite3 CLI plus a source check, not on a device.

## Decisions
- `Trip.fuelL` stays the engine's total petrol-equivalent burn. `gasEqL` is the part burnt as gas and `gasL` is the gas itself, so `petrolL = fuelL − gasEqL`.
- Gas = petrol-equivalent × k. A 4th-generation gas ECU emulates the injectors, so the petrol ECU's MAF/IPW figure stays valid.
- Calibration logic is shared between petrol and gas. The gas k range is 0.5..2.5; methane needs a smaller minimum stretch (8 m³).

## How to verify
- Compile: `gbuild.sh <wt> :app:compileDebugKotlin`
- Tests: the command above, then the full `:app:testDebugUnitTest`.
- Manual:
  1. Settings → Машина и адаптер → ГБО (газ) → enable.
  2. The fuel screen shows the «ГБО: газ» card. The header pill appears in demo mode once the coolant ≥ 35 °C, 60 s have passed and rpm ≥ 1600.
  3. Refills tab: the Бензин/Газ chips work, and tapping a row opens the editor.

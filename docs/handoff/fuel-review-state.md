# wip/fuel — independent review state (resume here)

Reviewer worktree: `/Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-fuel`, branch `wip/fuel`, reviewing `7ae1bf9..c341ee0`.
Build: `/private/tmp/claude-501/s/941442678238/tools/gbuild.sh <wt> :app:compileDebugKotlin :app:testDebugUnitTest` (2 concurrent allowed).

## Read so far (verified by reading code)
- Db.kt: migration 4→5 add-only, `DEFAULT 0`, nullable, no index changes, guarded by PRAGMA table_info, inside
  SQLiteOpenHelper's version transaction (a failure rolls back, version stays 4, no data loss). OK.
- onDowngrade empty: SQLiteOpenHelper then calls setVersion(5) on a newer DB. Consequence for the future: every later
  migration must be idempotent (a v6 DB restored here becomes "5", and v6's onUpgrade(5,6) runs again on it).
- Repo.fuelK: old range 0.7..1.4 ⊂ new 0.3..3.0, so existing values are kept; NaN guarded. OK.
- RefillBook / FuelCal maths: ±25 % step, ODD/CONFIRMED rule, partial/full counters match old RefillLogic. OK so far.
- TripTracker: gas never counted when ГБО off (LpgSwitch returns PETROL before the override). flush under
  RefillBook.lock; lock order is always tracker monitor → RefillBook.lock (no deadlock).
- CSV: LPG columns appended at the end of `all` and filtered out when off → order unchanged when off. OK.

## Findings
| # | What | Status |
|---|------|--------|
| 1 | v5 backup restored into 1.0-beta19 → beta19's default onDowngrade throws ("can't downgrade 5→4"), DB unusable there (data intact in the file) | FIXED: Backup.write stamps the zip's DB user_version 4 when there are no gas refills (Db.relabel/BACKUP_FROM=5/BACKUP_AS=4); gas refills → stays 5 (beta19 would read them as petrol). Test: DbMigrationTest.aBackupWithoutGasRefillsOpensInTheOlderBuilds + onlyASqliteHeaderOfVersionFiveIsRelabelled |
| 2 | Empty onDowngrade ⇒ setVersion(5) on newer DBs ⇒ future migrations must be idempotent | DOCUMENTED on Db.VERSION |
| 3 | RefillEditDialog: «Коэффициент … применён» never showed (hint hidden as soon as k == hint) | FIXED (block kept once applied) |
| 4 | Back-dated refill overwrote the current price setting with its old price | FIXED: RefillBook.setsPrice (newest only) + test |
| 5 | Edit dialog's «Применить k» for pre-v5 full refills (kBefore=0) used kNow × actual/computed → double-applies the calibration the refill already made (k1.0, 50/40 → 1.25 then offers 1.5625) | FIXED: suggestion() null when kBefore ≤ 0; test updated |
| 6 | Hot path when off: one prefs read + LpgRules()/Step/FuelSplit allocs per sample | NOT FIXED: negligible next to the existing per-sample Trip.copy + Pair/boxing; no behaviour risk |

## Build
- after fixes 1,3,4,5: compileDebugKotlin + RefillBookTest (18/18) + DbMigrationTest (7/7, sqlite3 found, none skipped) green.
- commits: 041c634 (suggestion / price / «применён»), 2a5d211 (backup relabel + Db.VERSION note).
- full :app:compileDebugKotlin :app:testDebugUnitTest: BUILD SUCCESSFUL, 154 classes, 1724 tests, 0 failures, 0 skipped (2026-12-19).

## STATUS: review DONE

## What users must be told (release notes)
- Backups of this version restore into 1.0-beta19 and older as long as they hold no gas (ГБО) refills.
- A backup WITH gas refills can't be opened by 1.0-beta19 or older: restored there, the old app fails to open its
  database. Nothing is lost: install this version (or newer) again, or restore a backup made before the update.
- In 1.0-beta19 a restored backup resets a fuel coefficient outside 0.7–1.4 to 1.0 (that version's own limit).

## Not fixed (judged minor / by design)
- Hot-path allocs when ГБО off (see #6).
- FuelSettings rejects a stored tank > 300 l until it is changed (old code accepted any value): edge case.
- LpgSwitch: a restart after < 120 s of silence with no engine-off samples keeps GAS (≤ delay seconds miscounted);
  the last coolant reading survives a stop (matters only with delay 0).
- Editing the date of / deleting the last full refill, or a back-dated full refill after it, skips the next
  calibration and asks to check the level (conservative, with a note).
- 1.0-beta19 compacting a relabelled DB's buckets drops their gas split (LPG users without gas refills only).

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
- full :app:testDebugUnitTest: running

## Remaining
- full :app:testDebugUnitTest after the targeted run; then final report.

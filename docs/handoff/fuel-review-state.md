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
| 1 | v5 backup restored into 1.0-beta19 → beta19's default onDowngrade throws → crash loop on start (data intact in file) | deciding: label backup DB user_version 4 when no gas refills |
| 2 | Empty onDowngrade ⇒ future migrations must be idempotent | doc comment to add |
| 3 | RefillEditDialog: «Коэффициент … применён» never shows (hint hidden once k == hint) | minor UI, to fix |
| 4 | Back-dated refill overwrites the current price setting with the old price | to fix (only newest sets price) |
| 5 | Hot path when off: s.lpgEnabled pref read + LpgRules()/Step/FuelSplit allocs per sample | minor, maybe |

## Remaining to read
Metrics.kt, HeaderPlan, HomeLayout/FuelBoard defaults, InfoTexts, en.tsv coverage, LpgWiringTest, RefillBookTest.

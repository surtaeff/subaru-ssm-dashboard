# beta20 integration — state (resume from here)

Worktree: /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-int, branch `beta20-int`, based on 7ae1bf9 (1.0-beta19).
Build: `/private/tmp/claude-501/s/941442678238/tools/gbuild.sh /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-int :app:compileDebugKotlin`
(shared queue, max 2 builds machine-wide). Merge order: perf, ecu, fuel, ux, design, then link (coordinator update:
wip/link finished at b59fb1e, merge it last) (`git merge --no-ff`). Not merged: wip/3d, backup/link-wip-ee62dc1.
Reviewers may add commits to wip/ecu, fuel, ux, design, link later: re-merge when the coordinator asks.

Note: carpulse-handoff/mainactivity-keepscreenon.patch is NOT a valid patch (it was saved through rtk's diff
summary). The real patch was re-made from the main checkout's uncommitted MainActivity.kt diff (identical content).

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 0 | keep-screen-on fix | 01d70de | — | — |
| 1 | wip/perf@1562d24 | a8edb69 | none | OK (11m35s) |
| 2 | wip/ecu@91dc7a2 | cf49a46 | none | OK |
| 3 | wip/fuel@aed4bc6 | 3634780 | en.tsv | OK |

## Conflict resolutions
Helper scripts (scratchpad, re-runnable on a re-merge; exact-text, they stop if a hunk differs):
/private/tmp/claude-501/s/941442678238/scratchpad/int/{tsv_resolve.py,resolve_ux.py,resolve_ux_tsv.py,resolve_design.py}.
- en.tsv (every merge): append-only on both sides, conflict = both tails. Kept ours then theirs, then dropped later lines
  whose key already appeared (tsv_resolve.py; prints keys whose duplicate had another value). `// file` comments kept.
- fuel: only en.tsv (166 lines appended, no duplicate keys).

## Semantic fixes (not flagged by git)

## Build / test status

## Open problems

# beta20 integration — state (resume from here)

Worktree: /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-int, branch `beta20-int`, based on 7ae1bf9 (1.0-beta19).
Build: `/private/tmp/claude-501/s/941442678238/tools/gbuild.sh /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-int :app:compileDebugKotlin`
(shared queue, max 2 builds machine-wide). Merge order: perf, ecu, fuel, ux, design (`git merge --no-ff`).
Not merged on purpose: wip/link (unfinished), wip/3d.

Note: carpulse-handoff/mainactivity-keepscreenon.patch is NOT a valid patch (it was saved through rtk's diff
summary). The real patch was re-made from the main checkout's uncommitted MainActivity.kt diff (identical content).

## Progress
| step | branch@hash | merge commit | conflicts | compile |
|---|---|---|---|---|
| 0 | keep-screen-on fix | 01d70de | — | — |

## Conflict resolutions
(per merge, file → decision)

## Semantic fixes (not flagged by git)

## Build / test status

## Open problems

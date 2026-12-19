# logs2 state (worktree cpwt-logs2, branch wip/logs2, base beta20-int 24a88f4)

Scope (coordinator, round 4): the «not done» items of wip/logs plus the reviewer's PLAUSIBLE items with a safe fix.

| # | item | status | commit |
|---|---|---|---|
| 1 | 2GIS navigation hints (research, NavGuidance/NavFace/ClusterNav parsing, tests) | in progress | |
| 2 | StreamCare replay test against real A41009 log timings | todo | |
| 3 | tests: item 6 (BtAudio off main), item 14 (MemoryTrim levels) | todo | |
| 4a | CodeWatch: fragile ROM's first look vs the 8 s start-up window | todo | |
| 4b | ModeScore: RomProbe side reads not counted | todo | |
| 4c | gpsWatchdog quiet during idle | todo | |
| 4d | SpeechPipeline q.put interrupt leak | todo | |
| 4e | muteSeenAt only on real mutes | todo | |

Build: `/private/tmp/claude-501/s/941442678238/tools/gbuild.sh /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-logs2 :app:testDebugUnitTest :app:assembleDebug`

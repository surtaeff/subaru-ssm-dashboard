# wip/logs: state (Phase 2 of beta20)

Spec: ~/AndroidStudioProjects/carpulse-handoff/specs/logs-pass2.md. Rules: specs/phase2-rules.md. Base beta20-int 6c18398.

Status "coded" = written and committed; "verified" = its tests ran green. The full `:app:testDebugUnitTest` +
`:app:assembleDebug` run comes at the end of the branch.

| block | status | commit | tests |
|---|---|---|---|
| 1 stream kept alive (CodeWatch, TCU gap, restart pause, ModeScore) | coded | c913744 | StreamCareTest (12) |
| 2 ladder after first timeout, dimmed values in recovery | coded | c913744 | StreamCareTest.muteMemoryIsADrive, LateAccOffTest.theMuteMemory… |
| 3 WakePolicy (self-open only on head units / charging+cable) | coded | c913744 | WakePolicyTest (4) |
| 4 idle mode phone/tablet | coded | c913744 | IdlePolicyTest (5) |
| 5 detach-right-after-open test | coded | c913744 | PortDetachTest (4) |
| 6 BtAudio.stockBtMusic thread | coded | c913744 | — (callers moved to IO; a main-thread call is logged once) |
| 7 late ACCOFF test | coded | c913744 | LateAccOffTest (3) |
| 8 sentence TTS, urgent → system voice on slow devices | coded | c913744 | SpeechPipeTest (11) |
| 9 stale echo → cable/USB lost | coded | c913744 | EchoGoneTest (3) |
| 10 connection-failure texts | coded | next commit | NoAnswerTextTest (4) |
| 12 wire ring, folding, control chars | coded | next commit | TraceRingTest (6) |
| 13 monotonic clock for intervals | coded | next commit | ClockJumpTest (4) |
| 14 onTrimMemory frees caches | coded | c913744 | — (MemoryTrim: osmdroid pool/tiles, wallpapers, voice) |
| 15 music waits for network, voice download message | coded | next commit | MusicNetTest (3); 2GIS hints not done (no sample notification) |
| a DANGER banner mute only in settings | coded | fa0c1c4 | — |
| b demo extras only when debuggable | coded | c913744 | TestExtrasTest (3) |
| c romProbe write sync | coded | fa0c1c4 | RomProbeEditTest (2) |
| d keepMapping outside build/ | coded | fa0c1c4 | — (Gradle task; check on the next release build) |

## Notes for the merge

- New settings: `streamCare` (default on), `streamPauses`, `streamModeScores`, `accSeen`, `speechRtf`.
- New Repo flow `linkRecovering`; `noLinkText(lost, recovering = false)` gained a parameter with a default.
- `CodeWatch.due(now, streaming = false, fragile = false)` and `newConnection(now, fragile = false)`: old calls compile.
- KLineTransport: `ecuMute()` now needs a recent echo and goes by `data.Mono`; new `echoedLately()`, `echoGone()`,
  `ecuSilentForMs()`. `ecuAnsweredMs` stays (wall clock).
- SsmTrace: wire lines (TX/RX/timeout/ELM >>/<<, CAN TX/RX) outside polling go to their own ring (600) with
  «[обмен ×N]» in the main journal; identical consecutive lines fold «×N»; control characters become «·».
- Edits outside the logs zone (minimal): MainActivity (test extras gate, header «связь восстанавливается…», dimming of
  the three dashboards, MemoryTrim call), CompactScreen (header text), Components.kt (one clock in rememberNoLink),
  LogSettingsScreens (one switch call), MediaScreen («Настройки Bluetooth» off main), MicrontekBackends (one IO
  wrapper), MiniMap (register the map for MemoryTrim), Wallpapers (`trim()`).

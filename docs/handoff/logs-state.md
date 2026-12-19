# wip/logs: state (Phase 2 of beta20)

Spec: ~/AndroidStudioProjects/carpulse-handoff/specs/logs-pass2.md. Rules: specs/phase2-rules.md. Base beta20-int 6c18398.

Status "verified" = committed and its tests green in the full run. Last full run (after 1f02e4c):
`:app:testDebugUnitTest` 1944 tests, 0 failures; `:app:assembleDebug` OK.

Screenshots (emulator 1280×720, settings restored afterwards): ~/AndroidStudioProjects/carpulse-handoff/shots-v2/logs/
danger-banner-no-mute.png, warn-banner-with-mute.png, settings-stream-care-switch.png, alert-sheet-danger-note.png.

| block | status | commit | tests |
|---|---|---|---|
| 1 stream kept alive (CodeWatch, TCU gap, restart pause, ModeScore) | verified | c913744 | StreamCareTest (12) |
| 2 ladder after first timeout, dimmed values in recovery | verified | c913744 | StreamCareTest.muteMemoryIsADrive, LateAccOffTest.theMuteMemory… |
| 3 WakePolicy (self-open only on head units / charging+cable) | verified | c913744 | WakePolicyTest (4) |
| 4 idle mode phone/tablet | verified | c913744 | IdlePolicyTest (5) |
| 5 detach-right-after-open test | verified | c913744 | PortDetachTest (4) |
| 6 BtAudio.stockBtMusic thread | verified | c913744 | — (callers moved to IO; a main-thread call is logged once) |
| 7 late ACCOFF test | verified | c913744 | LateAccOffTest (3) |
| 8 sentence TTS, urgent → system voice on slow devices | verified | c913744 | SpeechPipeTest (11) |
| 9 stale echo → cable/USB lost | verified | c913744 | EchoGoneTest (3) |
| 10 connection-failure texts | verified | f21a711/02b97ea | NoAnswerTextTest (4) |
| 12 wire ring, folding, control chars | verified | f21a711/02b97ea | TraceRingTest (6) |
| 13 monotonic clock for intervals | verified | f21a711/02b97ea | ClockJumpTest (4) |
| 14 onTrimMemory frees caches | verified | c913744 | — (MemoryTrim: osmdroid pool/tiles, wallpapers, voice) |
| 15 music waits for network, voice download message | verified | f21a711/02b97ea | MusicNetTest (3); 2GIS hints not done (no sample notification) |
| a DANGER banner mute only in settings | verified | fa0c1c4 | — |
| b demo extras only when debuggable | verified | c913744 | TestExtrasTest (3) |
| c romProbe write sync | verified | fa0c1c4 | RomProbeEditTest (2) |
| d keepMapping outside build/ | verified | fa0c1c4 | — (Gradle task; check on the next release build) |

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

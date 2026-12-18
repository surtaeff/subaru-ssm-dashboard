# UX review state (wip/ux, reviewing 7ae1bf9..3f74f5f)

Reviewer worktree: /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-ux (branch wip/ux).
Build: /private/tmp/claude-501/s/941442678238/tools/gbuild.sh <worktree> :app:compileDebugKotlin :app:testDebugUnitTest

## Areas (status)
- [x] 5 timed relay (safety) — F1 fixed
- [x] 4 EngineStartFront (safety) — F2 fixed
- [ ] 1 alert mute / routing
- [ ] 2 λ maths / thresholds
- [ ] 3 CSV full names / default header
- [ ] 7 defogger log
- [ ] 6 header icons / PhoneStateListener
- [ ] i18n

## Findings
- F1 CONFIRMED→FIXED (ux review: timed press as box pulse). Timed press was sent as «O ch 1»; firmware failsafe
  (sensorbox.ino outputsTick) skips lost='K' («оставить как было») outputs, so an app death / cable out mid-press left
  the output on for good (maxOnS 0 on most templates). Now the press goes as «P ch <left+1.5 s>» (box ends it itself,
  ≤60 s), refreshed by the 3-s resend; the app's own O at the end comes first. Also: a press on a slider output at
  level 0 used to send «W ch 0» (nothing on) — now full on. Test RelayPulseTest.theBoxEndsAPressByItself.
  Remaining by design: lost='1' («включить») keeps it on in failsafe — that is the output's own explicit setting.
- F2 CONFIRMED→FIXED (ux review: engine-start front never mid-drive). WakeWatch.start armed EngineStartFront on every
  service start; EcuService is START_STICKY (logs «restarted by Android after its process died»), so a sticky restart
  mid-drive armed it with the engine running → app popped over navigation 2 s later. Now: a service start >3 min after
  boot arms with wake=false (needs the engine seen stopped first); and never opens while the car moves (>5 km/h, ECU
  speed or fresh GPS). Tests aServiceRestartMidDriveOpensNothing, neverWhileTheCarMoves.

## Next step
F1/F2 committed; build not yet verified (compile running). Next: alerts mute/routing (Alerts.kt, AlertKinds.kt).

# UX review state (wip/ux, reviewing 7ae1bf9..3f74f5f)

Reviewer worktree: /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-ux (branch wip/ux).
Build: /private/tmp/claude-501/s/941442678238/tools/gbuild.sh <worktree> :app:compileDebugKotlin :app:testDebugUnitTest

## Areas (status)
- [x] 5 timed relay (safety) — F1 fixed
- [x] 4 EngineStartFront (safety) — F2 fixed
- [x] 1 alert mute / routing — no bug found (DANGER: never fully silent; once per trip = TripTracker trip start
      + process start; ids tyre$wheel/leak$wheel uppercase FL..RR map; global voiceAlerts kept as master)
- [x] 2 λ maths / thresholds — no bug found (Indicator converts min/max/warn; raw AFR kept for rules/log/box warn)
- [x] 3 CSV full names / default header — no bug found (default header = keys; rotation on toggles; readers keyOf)
- [x] 7 defogger log — no bug found (roles only while on; 0x64 deduped by RomRaider.readList; S18–S25 = 0x64 b7..b0)
- [x] 6 header icons / PhoneStateListener — no leak found (single call site, users count, dispose unregisters)
- merge: `git merge-tree wip/ux wip/perf` clean (Alerts.kt included)
- [x] i18n — I18nCoverageTest green; the review added no Cyrillic literals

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
  Follow-up: BootReceiver (BOOT/QUICKBOOT/ACC_ON, not MY_PACKAGE_REPLACED) marks WakeWatch.broadcastWake(), so a
  service it starts within 60 s still arms as a wake (remote start after the process died in the sleep keeps working).
- F3 CONFIRMED→FIXED (ux review: no timed press under all-off). A press made while «Всё выключить» was on stayed in
  Relays.timed and switched the output on when the rules were given back within its time. Relays.pulse is now a no-op
  under allOff. Test RelayPulseTest.noPressUnderAllOff.

## Next step
REVIEW DONE. Final build on HEAD (de100c2): :app:compileDebugKotlin :app:testDebugUnitTest BUILD SUCCESSFUL,
1720 tests, 0 failures, 0 errors (RelayPulseTest 8, EngineStartFrontTest 8). Report sent to the coordinator.

## Plausible, not changed (design calls for the owner)
- «Не показывать такие» is offered on DANGER banners too: one slip tap on a moving car mutes that kind for the rest of
  the trip (it was shown and spoken once; undo banner offered). Consider no mute button on red banners.
- Output with «если связи нет: включить» stays on in failsafe after a press — that is its own explicit setting.
- Timed press with pulse == maxOnS may trip the box's «maxon» lock by ~0.25 s at its end (pre-existing guard semantics).
- MobileSignal listener keeps the activity Context while registered (single call site, unregistered on dispose):
  applicationContext would be safer if the icon is ever shown in a second window.
- EngineStartFront hint text does not mention «не на ходу» (behaviour only stricter; no i18n churn).

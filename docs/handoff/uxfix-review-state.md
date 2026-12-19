# wip/uxfix: independent review

Reviewed `d39377b..wip/uxfix` (items in `uxfix-state.md`). Focus: regressions that hurt drivers. Not pushed; version,
README, changelog and latest.json untouched. New string: the `// wip/uxfix review` block at the end of en.tsv.
Review tests: `UxReviewVideoTest`, `UxReviewDtcTest`, `UxReviewPermissionTest` (behaviour, no source reading) and one check more in `DefogLogTest`. Full `:app:testDebugUnitTest :app:assembleDebug`: 2628 tests, 0 failures, build OK.

| # | Finding | Verdict | Done |
|---|---|---|---|
| 15 | The demo's made-up drive counted as the car's moving: a film paused, and torrents and add-on toggles locked, for a car standing in a yard. The demo writes it into both `Repo.live` and `Repo.gps` (EcuService.demoLoop), so the first fix (ECU speed only) was not enough | CONFIRMED | Fixed: `MoveJudge` (video/VideoDriving.kt), used by `rememberCarMoving` for all three users: the demo or Link demo never moves |
| 15 | After a pause on the move, playing again with the player's own ▶ (not «Продолжить») left the «Машина стоит / Продолжить» box over the picture for the rest of the film | CONFIRMED | Fixed: `VideoMoving.release`, the listener drops the box when play resumes with the car standing |
| 15 | GPS drift on a parked car (multipath, garage) can pass 5 km/h: `VideoDriving.speed` is max(ECU, GPS), so a GPS spike paused a film even with the ECU saying 0 | PLAUSIBLE → fixed (coordinator's rule) | `MoveJudge`: ECU above 5 km/h moves at once; GPS alone (ECU at 0 or none) only above 5 km/h held 3 s with accuracy ≤ 20 m (any, when the receiver gives none: new `GpsFix.accuracyKnown`). A broken speed sensor is still caught by sustained GPS. Stopped below 2 km/h by both. `UxReviewVideoTest` |
| 15 | Default on for NEW, off for EXISTING (`Addons.state.kind`, persisted, set in Application before any UI); never stored until the switch is touched | REFUTED (correct) | — |
| 15 | Listener leak / stuck player | REFUTED | Listener removed in onDispose; the pause is `player.pause()` only |
| 14 | «Не сейчас» (or a tap beside the box / Back) was stored as asked: location or the microphone were then never asked again, while the GPS card says «откройте приложение и разрешите» and nothing in the app asks | CONFIRMED | Fixed: only «Продолжить» (Android's prompt) is stored; «Не сейчас» lasts the run, the line comes again at the next start. Denied twice in Android's prompt = never again, as Android itself |
| 14 | Loop / stuck dialogs | REFUTED | Each step is marked answered for the run before the prompt; `round` re-plans once per answer |
| 14 | Existing installs: location asked at the first start after the update (setup is done, steps enabled at once) | REFUTED (correct) | — |
| 14 | Microphone when the voice add-on is turned on later | REFUTED (correct) | `remember(voiceOn, …)` re-plans, the mic line comes then |
| 14 | Media spectrum: a new install with «Медиа» and no voice add-on never gets the mic prompt, the spectrum stays empty with no word why | PLAUSIBLE → fixed (coordinator's decision) | In place of the spectrum: «Спектру нужен доступ к микрофону» + «Разрешить», through the same line of why (`rememberPermissionAsk`, step `PermissionPlan.SPECTRUM`, same id as the first run's mic); denied for good → the app's page in Android's settings; re-checked on resume. `UxReviewPermissionTest` |
| 19 | Both files open/close: one helper `logFile`, both closed in every disconnect path (`closeLogs`), header code unchanged (only a name suffix); `LogHeaderBeta19Test` passes | REFUTED (correct) | — |
| 19 | The button's file name stayed in `Repo.defogLogFile` after release: «Удалить» hidden for it (and cleanup skipped it) until the next press | CONFIRMED (minor) | Fixed: cleared when the button's file closes |
| 19 | Same stale name for the usual log (`Repo.logFile`) | pre-existing | Not changed |
| 24 | «Сбросить ошибки» opened in the demo, the demo ending (adapter found) before «Сбросить»: `DtcRepo.clear` went to the real ECU | CONFIRMED | Fixed: the demo state at the press is kept; `DtcDemo.clearAction` → nothing sent, a line says so |
| 24 | Demo codes stayed on the screen after the demo ended (as if the car's) | CONFIRMED | Fixed: the list is emptied when the demo starts or ends |
| 24 | «Сбросить адаптации АКПП» in the demo | REFUTED | `TcuReset.block` re-checks the demo at the send |
| 20 | The car's watch list modified by demo ticks | REFUTED | `tick` writes `demoWatch` with the same `demo` the screen was drawn with |
| 12 | Back from Settings: inner handlers of a tab are registered later, so they still go first; falls back to Home/first visible | REFUTED | — |
| 9 | «Сейчас в баке / в баллоне» typed and left unsaved for hours is applied with a later «Сохранить» of another field | PLAUSIBLE (low) | Not changed: the field shows the figure and «Не сохранено» is beside the button |
| 22 | `newerOnly` = DB not relabelled 5→4 (gas refills, failed check, or another version): conservative, correct | REFUTED | — |
| 17/18 | ATF card and «⟲ Адаптации» only with gearbox ≠ "mt" and a Subaru (not OBD-II, not SSM1); CVT is "at" | REFUTED | — |
| tests | NoAnswerTextTest, SettingsMapTest, DefogLogTest changes follow the asked behaviour changes, not weakened | REFUTED | — |
| tests | Many Ux* tests only read source text (UxPathsTest, UxCrossRefTest, UxBackupNoteTest.newerOnly…, UxVideoMovingTest.everyPlayer…, DefogLogTest.theServiceWritesBothFiles, UxDemoDtcTest.theDemoNeverAsksAUnit) | noted | They pin wiring, not behaviour |
| i18n | en.tsv: old file is an exact prefix, 78 + 3 new keys, no duplicates, two columns each | REFUTED (correct) | — |

# wip/addons — independent review (state)

Reviewer pass over `git diff 6c18398..HEAD` on `wip/addons`. Rules: carpulse-handoff/specs/phase2-rules.md, spec
carpulse-handoff/specs/addons.md (incl. 0.1). Updated after every block; the session may stop at any time.

## Status

- [x] Read: rules, spec, addons-state.md, addons/*, packs/*, service changes, UI hooks, AddonsScreen, screenshots.
- [x] Fixes for CONFIRMED 1–8 and two PLAUSIBLE committed (a5cd338…400ffbb, see «Fixes»); targeted tests green
      (95 in the add-on/pack/i18n/settings classes)
- [x] Emulator (3 sessions, settings backed up and put back exactly): update simulation int APK → this APK,
      screenshots `shots-v2/addons/21…28-review-*.png`
- [x] Full `:app:testDebugUnitTest :app:assembleDebug` at 84f05aa: BUILD SUCCESSFUL, 1994 tests, 0 failures (baseline
      1982; +12 new). Debug APK 112.7 MiB.

## Findings so far

### CONFIRMED (to fix)

1. **SensorBox off leaves outputs on.** Switching the add-on off cancels the link; the box falls silent and after 3 s
   applies each output's «lost» state. The fan templates default to `LostState.ON` (Relays.kt: «Доп. вентилятор»,
   «Вентилятор масла», «Вентилятор АКПП»), and `KEEP` holds an output that was on. So turning SensorBox off on purpose
   switches the fans **on** for good (until the box loses power). The firmware has `X` (all off) and `H 0` (disarm
   the heartbeat): the session must send them when it ends because the add-on went off.
2. **«Нагрузка: Высокая» in red** (and red bars) for an existing user who simply has everything on; Медиа/Видео cards
   have red borders (category colour = C.Red). Reads as an error.
3. **Left column**: «Вернуть как было» is below the fold at 1280×720 (and «Включить всё» nearly so); worse at
   1024×600. Profile chips wrap «Всё» to a second line.
4. **Card descriptions cut mid-word** («окраск…», «TorrServ…»); the card gives no hint it opens a details sheet.
5. **«Включено всё» banner's «Вернуть как было»** uses `apply()` (pushes a new snapshot) instead of `undo()`: after it,
   the screen's «Вернуть как было» leads back to «всё включено».
6. **No sign on «Главная» while the user's body downloads** (spec 8.7: ring + «Загружаю кузов SH · 4,3 МБ»): an SH
   owner after the update sees an SG5 with no explanation, and nothing on failure (no retry there).
7. **New install downloads the 64 MB voice before the profile is picked**: during `profilePending` the state is
   «Стандарт» (voice_alerts on), `Alerts.init → Speech.prepare` starts fetching irina-hq; choosing «Минимум» does not
   stop it. Spec 17 promises no 64 MB download on a new install without the add-on.
8. **AutoPacks registers a NetworkCallback per service start and never unregisters it** (leak; the per-app limit is
   100 callbacks, shared with Speech's).

### PLAUSIBLE

- Migration save goes through `apply()`: a process death in the few ms before the write makes the next start of a
  NEW install see settings keys → EXISTING (no profile step). **Fixed anyway** (P1, cheap): first save `commit()`.
- `fetchResumable` has no cap at the catalog's size (a 200 with a bigger body fills the flash before the sha check).
  **Fixed anyway** (P2).
- A box left in failsafe by a crash while SensorBox was being switched off stays in its lost states (no one talks to
  it with the add-on off). Needs a probe of the box with the add-on off; not done.
- Notification listener rebind after a kill between enable and `requestRebind`: NMS rebinds on PACKAGE_CHANGED on
  stock Android; FYT firmware unverified (spec 18.2).
- An unzip that fails after the sha passed (e.g. ENOSPC mid-unpack) deletes the verified part, so the retry downloads
  it again. No data loss, the room check before the download makes it unlikely; left as is.

### REFUTED

- `settingsTab` debug extra: already gated by FLAG_DEBUGGABLE (MainActivity, same line).
- sha256 is checked before unzip; zip-slip (`..`, absolute, drive, canonical prefix) rejected; ZipInputStream makes
  no symlinks; size/count caps on top of the sha (APK-signed catalog), so a bomb can't pass the sha anyway.
- Atomic swap: `.old`/`.dest` + `recover()` restore the old copy; a dest without a mark is MISSING → fetched again.
- Captive portal: the URLs are https; a portal can't answer them without a TLS error → retry/backoff.
- Tint cache key uses the real folder (pack path vs "car"), so SG5 frames painted while SH downloads never stand in
  for SH later.
- DONT_KILL_APP is used; `ComponentSwitch.sync` at every `Addons.init` reconciles a kill between state and component.
- Backup: old copy without addons.xml → file deleted → EXISTING → all on; the restore exits the process.
- SettingsMapTest changes: tabs 6–9 (spec §9 adds the tab), moved switches = exactly the three `legacyKey`s, plus a
  new assertion that AddonsScreen is reachable. Legitimate.

## Fixes (wip/addons, not pushed)

| # | What | Where | Test |
|---|------|-------|------|
| 1 `a5cd338` | Session end with the add-on off sends `X` (all outputs off) and `H 0` (failsafe disarmed); warning text says so | SensorBoxLink finally → `addons/BoxRelease`; AddonRegistry sensorbox warning | BoxReleaseTest (lines, fan templates LostState.ON, firmware X/H, source order) |
| 2 `23236c6` | Load meter «небольшая/средняя/полная» in the accent, bars accent; card border accent; Медиа tint Blue, Голос Violet | AddonsScreen LoadMeter/AddonCard, AddonHooks.addonTint | AddonScreensTest.everythingOnDoesNotLookLikeAnError |
| 3 `23236c6` | Left column: intro, 3 profile segments in one row (≥48 dp), count (+ «Свой набор»), load, «Включить всё», «Вернуть как было», warning; storage last | AddonsScreen | emulator 1280×720 / 1024×600 |
| 4 `23236c6` | Card shows `Addon.lead` (≤70 chars, 2 lines, no «…» mid-word) + chevron «Подробнее»; full text stays in the sheet | AddonRegistry `lead`, AddonsScreen | AddonRegistryTest.everyCardLineFitsAndTheFullTextIsKept |
| 5 `23236c6` | Banner «Вернуть как было» → `controller.undo()` | AddonsScreen | AddonScreensTest.theAllOnBannerUndoes |
| 6 `4eee848` | `CarPackStatus` over the 3D car on «Главная»: body title + ring/% while downloading, error + «Повторить», waiting + «Скачать» | AddonHooks, HomeScreen.LiveCar | emulator |
| 7 `2f9835f` | `naturalVoices()` = voice_alerts on && !profilePending; Speech.current uses it; «Готово» calls Speech.prepare if kept | AddonController/Addons, Speech, AddonProfilePicker | AddonMigrationTest.theNaturalVoiceWaitsForTheFirstRunsChoice |
| 8 `06d7732` | NetworkCallback unregistered on the service scope's completion | AutoPacks.start | AutoPacksTest.theNetworkCallbackIsGivenBack |
| P1 `a0fcc76` | Migration save `commit()` (writeNow), later saves stay `apply()` | AddonStore/Addons/AddonController | AddonMigrationTest.theFirstSaveIsDurableTheOthersNeedNotBe |
| P2 `400ffbb` | Download cut off past the catalog's size; oversize part deleted | PackInstaller | PackInstallerTest.aBiggerFileIsCutOffAtTheCatalogsSize |

| 9 `84f05aa` | Emulator follow-up: leads up to 3 lines (a grid card holds ~27 chars a line at 1280×720), pack line title/error wrap («Сервер отказал, по…»), load chips wrap, «Свой набор» on its own line | AddonsScreen, AddonHooks | AddonRegistryTest (maxLines = 3); screenshots 21–24 |
| — `a3d68fc` | CardFilterTest: the SensorBox warning's new wording (behaviour changed in a5cd338) | test only | — |

en.tsv: block `// wip/addons review` appended at the end (all new strings). The old SensorBox warning's line stays
(append-only rule).

## Emulator results

- **Update int (pre-addons, 8657144) → wip/addons** with an existing user's settings (f_video=false, body SH,
  setupDone): no profile step, «Включено 12 из 13 · Свой набор», «Видео» off (kept), everything else on; addons.xml
  `kind=existing`, `profilePending=false` (screenshot 28; it predates 84f05aa, so its lead is still cut).
- **The packs release is not live**: every body download answers 4xx («Сервер отказал, попробуйте позже», screenshots
  26–27). Not a code bug, but a release blocker: if the APK ships before `tools/packs/verify_release.py` passes, every
  owner of a body other than SG5 sees the stand-in SG5 (now with the reason and «Повторить» on «Главная»).
- «Включить всё» and «Вернуть как было» in sight without scrolling at 1280×720 and 1024×600 (21, 22); leads whole
  (23); Медиа's edge in the accent, chips wrapped (24); details sheet has the full text (25).
- Monkey launched right after `install -r` returns -5 (the package is still being swapped): the first «after update»
  shots show the launcher; the app was opened by `am start` a few seconds later. Harmless, noted for the next run.


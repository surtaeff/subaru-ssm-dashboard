# wip/addons — independent review (state)

Reviewer pass over `git diff 6c18398..HEAD` on `wip/addons`. Rules: carpulse-handoff/specs/phase2-rules.md, spec
carpulse-handoff/specs/addons.md (incl. 0.1). Updated after every block; the session may stop at any time.

## Status

- [x] Read: rules, spec, addons-state.md, addons/*, packs/*, service changes, UI hooks, AddonsScreen, screenshots.
- [ ] Fixes (small commits, with tests)
- [ ] Emulator: update simulation (int APK → this APK), screenshots
- [ ] Full `:app:testDebugUnitTest :app:assembleDebug`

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
  NEW install see settings keys → EXISTING (no profile step). Cheap to make the first save synchronous.
- A box left in failsafe by a crash while SensorBox was being switched off stays in its lost states (no one talks to
  it with the add-on off). Needs a probe of the box with the add-on off; not done.
- Notification listener rebind after a kill between enable and `requestRebind`: NMS rebinds on PACKAGE_CHANGED on
  stock Android; FYT firmware unverified (spec 18.2).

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

# UX worktree state (wip/ux, base 1.0-beta19)

Worktree: /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-ux, branch wip/ux, local only (never pushed).
Build/test only through /private/tmp/claude-501/s/941442678238/tools/gbuild.sh (one gradle at a time).

## Goal (brief)
Seven user requests, each with tests, i18n (en.tsv) and no edits to version/README/changelog/latest.json:
1. Per-warning mute (show / voice per kind, DANGER once per trip, mute from the banner with undo).
2. «Смесь: AFR / λ» display setting.
3. «Полные названия столбцов» in the CSV log; the app's readers take both header styles.
4. Bring the app to the front when the engine starts (remote start, dark cranking).
5. «Включить на N с» manual timed press for SensorBox outputs (+ widget button).
6. Mobile network icon (+ app shortcuts) in the header («верхняя строка»).
7. CSV log started/stopped by the rear defogger button (SSM 0x64 bit 5, S20; 0xFF invalid).

## DONE
- Task 1: commit 2269bec «Each warning can be switched off or silenced on its own» (AlertKinds.kt, AlertMute,
  Alerts.raise routing, AlertMuteUi.kt, HealthScreen AlertsTab, banner action, AlertMuteTest; tests green then).
- Tasks 2–7: code written, committed as WIP (see git log). NOT yet compiled/tested as a whole at the time of
  the WIP commit (a build with MixtureTest, LogFullNamesTest, DefogLogTest, AlertMuteTest, I18nCoverageTest,
  InnovateTest, RateParityTest, TunerAndModsTest, DisplayTest, DistanceUnitsTest was queued behind other worktrees).
  An earlier build of task 2 alone (before 3–7) compiled and passed MixtureTest et al.

## Where each task lives
- 2 λ: data/Mixture.kt (STOICH 14.7, shown/label/format/unit), Settings.mixtureLambda (Repo.kt), ui/Metrics.kt
  Indicator(mixture=, lambdaSource=), HomeScreen afr card + titles + trip range, CompactScreen, DriveScreen chartAfr
  (+ DriveCards getter), SportDisplay labels, LogSettingsScreens LiveRow + MixtureChooser in «Внешний вид → Единицы»,
  ExtraCards, PresetsUi, data/Displays.kt (box OLED: «ЛЯМБДА», 2 decimals), LogColumns optional "lambda" column
  (offered only while λ is chosen, after the old columns). Relay rules stay AFR (said in the hint). Test MixtureTest.
- 3 full names: service/LogColumns.kt unit()/fullName()/names()/keyOf(); Settings.logFullNames; CsvLogger
  (EcuService.kt: fullNames field, header, new file on change); PerfLog header; LogViewer + TrackMap read keyOf;
  switch in LogColumnsDialog. Ticked RomRaider extras keep «P12 Engine Speed rpm». Test LogFullNamesTest.
- 4 engine start: service/WakeWatch.kt EngineStartFront (arm on service start + every ACC on/sleep gap, 2 s > 400 rpm,
  5 min window, once, not if onUserLeaveHint since arm, not if on screen), bringToFront shared with openApp;
  MainActivity.onUserLeaveHint; EcuService.extras one line; Settings.openOnEngineStart; switch in BackgroundSettings
  with hints (overlay permission, background work + autostart). Test EngineStartFrontTest.
- 5 timed press: data/Relays.kt (OutChannel.pulseS persisted "pulse", Relays.timed in memory, MAX_PULSE_S 60,
  pulseSeconds capped by maxOnS, pulse/stopPulse/togglePulse, widget "pulse" excluded from pwm()),
  RuleRunner.evaluate(timedUntil) after allOff and BLOCK rules, RelayEngine.tick expiry, panic clears;
  ui/RelaysUi.kt PulseControl in OutputDetails, widget kind «Кнопка на N с», countdown in widget header.
  Test RelayPulseTest.
- 6 header icons: data/MobileSignal.kt (PhoneStateListener signal strengths, SIM state, cellular transport, 2G–5G
  from cellSignalStrengths on API 29+, no READ_PHONE_STATE; openSettings chain), data TopIcons + Settings.topIcons +
  Repo.topIcons flow; ui/StatusIcons.kt MobileIcon/TopShortcuts; HeaderPlan extraDp; MainActivity TopBar;
  TopIconsSettings in «Внешний вид → Меню и панели». Test StatusIconsTest.
- 7 defogger: service/DefogLog.kt (defogOf with 0xFF check when all 8 bits known, Trigger with 2-sample hold and
  no edge on the first reading, logWanted), EngineGuard roles sw64_0..7 (S18–S25, only while the option is on,
  featureVersion bump), DefogLog.feed in guard.process, reset on newSession; EcuService log gate + close;
  AlertKinds "defogLog"; Settings.logByDefogger; DefogLogSwitch in LogScreen with status. Test DefogLogTest.

## IN PROGRESS / exact next step
1. Run: gbuild.sh cpwt-ux :app:testDebugUnitTest --tests for MixtureTest LogFullNamesTest DefogLogTest
   EngineStartFrontTest RelayPulseTest StatusIconsTest AlertMuteTest I18nCoverageTest InnovateTest RateParityTest
   TunerAndModsTest DisplayTest DistanceUnitsTest RelayTest; fix compile errors / failures.
2. Then full :app:testDebugUnitTest; report pre-existing failures separately.
3. Split the WIP commit into per-task commits is optional; at least amend into a proper message
   (commit messages end with «Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>»).
4. Final report to the coordinator (per task: findings, changes, tests, risks; git log; build status).

## Known risks / decisions
- λ = AFR/14.7 everywhere (the app's AFR is λ×14.7 by construction); the USB wideband shows its own λ.
- In λ mode «AFR ШДК (USB)» and «λ ШДК (USB)» both read «λ ШДК (USB)» in the picker.
- Full names are Russian (ruling: log headers stay Russian); no BOM, so Excel on Windows may need import as UTF-8.
- Defogger: on ECUs polled one address per request (SlowPoll) the byte rotates, so the press may lag a second or
  two; with fewer than 8 of S18–S25 listed, 0xFF can't be told and the bit is taken as is (a constant 0xFF still
  gives no edge). A defogger already on at connection starts nothing (needs off→on). While the option is on, the
  log is written only between press and release, regardless of «Писать лог».
- Engine start: needs the service alive (background work + autostart) and overlay permission on Android 10+.
- Mobile icon: PhoneStateListener is deprecated on API 31+ but works for signal strengths without permission;
  network generation only on Android 10+. Off by default; header plan reserves its width only when on.
- Timed press: in memory only (app restart ends it); box guards (min on/off, max on, failsafe) still apply.

## How to verify by hand
- Настройки → Внешний вид → Единицы → «Смесь: λ»: Home AFR card, Динамика chart, «Мой экран», log live row show λ.
- Лог → «Что писать в лог…» → «Полные названия столбцов»: new file header in words; open it in the app's viewer.
- Лог → «Запись лога кнопкой обогрева заднего стекла» on SSM car: defogger on → banner/voice «Запись лога началась».
- Настройки → Фон и автозапуск → «Открывать приложение при пуске двигателя».
- Датчики/SensorBox → Выходы → output → «Включить на время»; widget kind «Кнопка на N с».
- Внешний вид → Меню и панели → «Мобильная сеть в верхней строке», «Кнопки запуска в верхней строке».

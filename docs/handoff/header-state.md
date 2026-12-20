# header: modem, header apps, timed outputs, fuel level (wip/header)

Based on beta/1.0 = 1.0-beta20 (8230810). versionCode untouched.

## 1. «Мобильная сеть в верхней строке» on a USB modem (Maxim, Allwinner K2401, Fibocom MG661)

- `data/MobileSignal.detect()` / pure `detectOf()`: a modem is FEATURE_TELEPHONY, a phone type, a SIM in any state
  but absent/unknown, any cellular network up (`allNetworks`), or a known USB modem attached (`data/UsbModems`:
  Fibocom 2CB7/1508, Quectel, Qualcomm, Huawei, ZTE, SIMCom, Sierra, Telit, u-blox (pid ≥ 0x1000, its GPS receivers are
  below), Longsung, Unisoc 1782 (the MG661 before its mode switch), MeiG, Cinterion, Neoway).
- The switch is never dead: found or not, it turns the icon on; the hint names what was found, or explains that the
  icon may show only the network or be crossed out. Re-checked when the settings open and on USB attach/detach
  (`WakeWatch` receiver → `MobileSignal.usbChanged` → `changes` flow). The header no longer gates on `present()`.
- Icon (`ui/StatusIcons.MobileIcon`, `MobileSignal.glyphOf`): bars when a level is known with a SIM or a network;
  the RadioTower glyph without bars when only a cellular network (or a USB modem's Ethernet-like link) is up; SignalZero
  with a SIM and no service; crossed bars when nothing is known. Tap: roaming → operator → DATA_USAGE_SETTINGS →
  wireless → settings.

## 2. Header apps per slot (same user: «иконки не могу менять, заменять»)

- `data/TopIcons(mobile, slots)`: up to 3 slots, each `sc:<id>` (a launch button, opened as set there incl. split),
  `app:<pkg>[/<activity>]` (any installed app) or `#<n>` (legacy: n-th launch button).
- Storage (`Repo.settings.topIcons`): new key `topApps` ("|"-joined). Without it the old `topShortcuts` count reads as
  `#0…#n-1`, i.e. exactly what the user saw before. The first edit pins every `#n` to its `sc:<id>`. The count is still
  written for a downgrade.
- Settings (Внешний вид → Меню и панели → «Приложения в верхней строке»): one row per slot (icon, name, «Заменить», ✕),
  «+ Добавить значок» while < 3. The chooser (`TopAppPicker`) lists the launch buttons as chips and all launchable apps
  with search — the same list component as «Кнопки запуска» (`AppSearchList`, extracted from `ShortcutSettings`).
- Header: `TopShortcuts(slots)` draws launch buttons as before and other apps with their own icon.

## 3. «Включить на время» discoverable (Yaroslav, drive2)

- Every output's row in Датчики и экраны → Выходы now has a «На N с» / «Стоп» chip (the lamp text moved under the
  name to make room); a hint under the list explains it.
- New template «Включить на время» (`OutTemplates` id `pulse`): sprayer, manual OFF, widget «pulse», 10 s, box max-on
  60 s, never below 11.8 V. Status says «Выключено. Кнопка включает на 10 с».
- «Добавить выход» says the timed button exists on every output. The editor's block (`PulseControl`, shown for every
  output kind, the water-methanol included) now warns when a «never if» rule (meth: < 2500 rpm) will stop a press,
  and offers to make the screen button timed too.
- Safety unchanged: `Relays.togglePulse` / `RuleRunner` (allOff, BLOCK rules, the box's guards).

## 4. Fuel left never rises while driving (Maxim: 45 → 46 after 12 km)

- `service/FuelLevelFilter` (TripTracker.kt): on the move only minus burnt fuel. Sender correction only standing with
  the engine running ≥ 30 s (time constant 300 s; rise ≤ 2 L per stop). Refill: sender > shown + 5 L for 60 s → jump.
  Real drop: sender < shown − 6 L for 60 s standing (300 s moving) → jump. A missing sender sample keeps the level.
- Persisted: `Repo.settings.fuelShownL` (written with the 30 s save and on close; -1 = none); the filter starts from it,
  so a restart on a slope or an ignition cycle no longer re-reads the slope.

## Tests

- `FuelLevelFilterTest` (hills, lights, standing pull up/down bounded, restart on a slope, refill after restart,
  real drop standing/moving, sender gap), `StatusIconsTest` (modem signs incl. Maxim's USB list, glyphs),
  `TopIconsTest` (legacy migration, pinning, add/replace/clear, removed shortcut, storage), `RelayPulseTest`
  (the timed template). i18n: all new strings in en.tsv.

## Not tested on hardware

- Whether the K2401 firmware gives any signal level / SIM state for the MG661 (the icon then shows the network glyph
  or the crossed one); which of the settings intents its firmware opens.
- The slot chooser's look on 1024×600; app icons in the header on the real launcher.
- The outputs row with the extra chip on the narrowest left column (340 dp).
- The fuel filter on a real drive (logic is unit-tested only).

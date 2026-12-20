# wip/ecu3: AVCS sides and valve currents, the logs after 1.0-beta20

Branch `wip/ecu3`, based on beta/1.0 (1.0-beta20). Not pushed; versionCode unchanged.

## 1. AVCS (Vlad, ROM 3C04784316 = A2WD012B, EJ20X/EJ20Y pre-restyle)

Vlad: the app shows one AVCS value, the ECU has four cams (P48 0x3C, P49 0x3D, P83 0x118, P84 0x119, x-50 °) and four
valve currents (P52 0x40, P53 0x41, P87 0x11C, P88 0x11D, x*32 mA).

What the code did: the standard poll reads only P48 (right intake, `avcsDeg`). The other three come with
«AVCS: обе стороны» (Настройки → Функции → «Замеры, датчики, экраны» → AVCS), **off by default**, and only where the
init's capability bits list them (`RomRaider.available` → `capOk`). The currents were reachable only by ticking them on
«Датчики» → «Все параметры ЭБУ», again only where the bits list them.

Evidence on the bits: the AT sibling ROM 3C04504316 (A2WD012A, UPS9HPYF log 2026-11-22 15:36:03, init
`… 3C 04 50 43 16 73 FA CB 84 0A 03 FE A8 …`) has byte 14 = FE and byte 43 = FC: all eight values listed. That user had
«обе стороны» off (no 3D/118/119 in the stream). So the most likely cause for Vlad is the switch, not the bits. No log of
3C04784316 itself exists: its bits are unverified.

Changes:
- `service/AvcsProbe.kt` (new): when «обе стороны» or «Ток клапанов AVCS» is on and the bits leave a value out, its
  address is read once per ROM per service run (one A8 read of all of them; each address alone if refused). Allowed for
  the whole A2WD family (16 ECU ids of TD-D's `ecuid_to_rom_TDD_Alpha.json`, test checks the list against the file)
  whatever the bits say; for any other ECU only for a value whose cap byte lies beyond the caps answer, and only when it
  lists P48. Kept only with a plausible byte: angle ≠ 0x00/0xFF and raw-50 in −20…70°; current ≠ 0xFF and ≤ 2500 mA, and
  only if its own cam is listed or kept. A probed value out of range 10 reads running is dropped (`AvcsProbe.Junk`).
  Kept values join the ECU's list (`Watch.setProbed`), are picked by the guard's roles like listed ones, and «Датчики»
  tags them «не в списке ЭБУ». Trace: `AVCS: P49 P83 … not in ROM …'s capability bits, read once: P49=32 …, kept …`.
- The probe runs in the poll loop whenever the pair of switches changes (also at the connection), stopping a stream once.
- Settings `avcsCurrent` («Ток клапанов AVCS», switch under the AVCS chips, with a count «Клапанов с током: N» or
  «Этот ЭБУ не отдаёт ток клапанов AVCS» while connected).
- EngineGuard roles ocvInR/ocvInL/ocvExR/ocvExL (P52/P53/P87/P88) → GuardState fields (mA, 0…2500), cleared on link loss,
  logged as their own columns (`avcsIds()` now includes them, like the AVCS sides).
- Metrics cards `ocvInR`… («Ток клапана AVCS: впуск, правый», мА), offered while the switch is on; live rows; info text
  (what/how/norm: 0 mA with duty above zero = open circuit; clearly more than the other side = short; same current but
  angle doesn't move = stuck valve / clogged screen / low oil; 0 mA but angle follows = the ECU's current sense circuit).
- en.tsv lines for every new string.

Custom address UI (answer only, no change): Датчики → panel «Все параметры ЭБУ» → chip «Свой адрес» → dialog
«Свои параметры ЭБУ» → «Добавить». Fields: «Откуда значение» (Адрес в ЭБУ / Формула из других значений), «Название»,
«Адрес (hex)» (up to 6 hex digits), «Формула» (x, numbers, + − * /, brackets, P8, [P9:mph], U1), «Единицы», «Длина»
(1/2/4 байт), «Тип» (без знака / со знаком 8/16/32 / float), «Знаков после запятой» (0–3), «Роль» (нет, IAM, FBKC,
FLKC, Целевой наддув, Давление во впуске…). «Датчики» must be enabled in Настройки → Функции.

## 2. Logs after 1.0-beta20 (`carpulse-handoff/logs3/raw/`)

### Z259PJUQ — `log-2026-12-20_05-16-58-001baa.txt` (beta20, A41009 ROM 2F04207006, FTDI, AT, known fragile)
- 07:20:35–07:39:48: stream ~11/s with 33 addresses (13 watched: 07 16 17 18 19 1D 28 3D D3 F9 199 64 65). A ~2.65 s gap
  once a minute (the TCU turn + learnt 2000 ms restart pause). Fine.
- 07:39:48 silent restart, mute recovered in place in 352 ms (beta20 ladder works); 07:39:52/56 silent again → «plain
  requests for ROM 2F04207006 this drive» and a reconnect. 07:40:23 stream again by ModeScore with the **regular 20 only**.
- 07:40:32 silent; ladder failed (8486 ms); cable reopened 07:40:57. 07:40:40–07:44:14 no ECU: RPM was 0 at 07:40:21 →
  key off/on, not a bug.
- 07:44:19–07:47:34: stream p50 63 ms, regular list only, and a 2.66–2.69 s gap **every ~10 s** (07:44:31, :41, :51,
  07:45:29 …): the watched list read apart by stopping the stream every 10 s (`!ecuWatch.answers || streamExtras.dropped`),
  each restart after the learnt 2 s pause. At 07:47:34 a 14.7 s gap and plain requests for the rest of the drive
  (~1 sample/s). A third of the plain requests go unanswered (echo only, «timeout, got 67 bytes» after ~800 ms) and the
  immediate retry answers.
- Fixes:
  - **A** `StreamPlan.watchApartDue`: on a fragile ECU the stream is stopped for the watched list at most once a minute
    (TCU_GAP_MS), else every 10 s as before. Each natural restart (TCU turn, mute) still reads them.
  - **B** `StreamExtras.before/backIn`: a watched list that streamed for this ROM earlier in this run and got dropped in
    this connection goes back into the stream once at the next start; silent again → out for the connection.
  - **C** `QUICK_MARGIN_MS` 600 → 400 ms. Latency past wire time over all logs (`lat.py`, ~16k plain reads, 15 devices):
    max 201 ms (DMHB8RKL, CH340), 131 ms (NTKFT86J), all others ≤ 76 ms; Z259PJUQ p99 38 ms. An ignored request now costs
    ~0.5 s instead of ~0.7 s for 8 addresses.

### Q5255HMQ — `log-2026-12-20_09-00-53-b40aee.txt` (still 1.0-beta19, A41009 2F04207406, MT, Topway)
- From 15:57:37 the ECU goes mute every 15–30 s: «ECU silent, polling stopped» → «K-line held low 2.5 s at once» →
  reconnect, ~10 times in 3 min; 16:00:14 a read limit «reading by 11» learnt after a mute.
- All three are beta20 fixes: in-loop mute ladder (Z259PJUQ's beta20 log shows «ECU mute: pause + short read answered,
  back in 352 ms» without a reconnect), no read limit learnt on a mute (`kl?.ecuMute()`), StreamCare for the known fragile
  2F04207406 (codes before the stream, TCU once a minute). Nothing to change; the user should update.

### DMHB8RKL (Maxim) — `*-641b23.txt` (A11009 ROM 4244307006, CH340, MT); link only, the crash is another agent's
- beta20 09:05–09:13: stream ~12/s with spontaneous pauses ~1.9 s at irregular times, no request in between → ECU/cable.
- 09:13:21–25 two silent restarts → plain → mute; ladder failed (8475 ms); reopen 09:13:50; init unanswered (echo only)
  until the log ends 09:16:45. Log upload pressed 09:16:15. Unknown whether the engine was running.
- beta19 log 05-16-36: 10:10:50 mute → line low → USB DETACHED 10:10:53, re-attached 10:16:13 (by hand); again 10:31:29.
- No app cause found: the ECU stopped answering the init through a cable that echoes. Needs: whether the engine ran,
  and whether a re-plug / ignition cycle brings it back.

## 3. Verify
- `tools/gbuild.sh <worktree> :app:compileDebugKotlin :app:testDebugUnitTest`: 2640 tests, 0 failures (2026-12-20).
  This worktree had no `local.properties` (copied from cpwt-int), and the shared Kotlin daemon ran out of memory twice
  while other worktrees compiled; `-Pkotlin.compiler.execution.strategy=in-process "-Dorg.gradle.jvmargs=-Xmx5g
  -Dfile.encoding=UTF-8"` appended to the gbuild.sh call got through.
- Commits: 5141fa2 (AVCS probe + OCV currents), 01079b4 (fixes A+B), e2eb045 (fix C), then this doc.
- New tests: `AvcsProbeTest` (addresses = Vlad's, family = TD-D's A2WD list, listing ECU not probed, bits-off family
  probed, non-family only beyond the caps, plausibility, junk drop, cards/link-loss, service wiring), `StreamExtrasTest`
  (+3: back in once, waits for the trial, watch-apart once a minute on fragile), `SilentEcuTest` (quick timeout 493 ms for 8 addresses, two quick tries 0.9–1.4 s).
- On a car: «обе стороны» + «Ток клапанов AVCS» on, connect, look for the `AVCS:` trace line and the live rows.

## 4. Untested on hardware
- The probe itself (no 3C04784316 log; on the AT sibling the bits list everything, so no probe there).
- Whether an A2WD ECU answers 0x118/0x11C when its bits are off (a refused request is read address by address).
- Fix A/B on Z259PJUQ's car: the replay explains the 10 s gaps; the 07:47:34 silence can't be proven to be caused by them.
- Fix C on BT/ELM adapters: not affected (quick reads are only for KKL raw K-line, `quickAnswers`).

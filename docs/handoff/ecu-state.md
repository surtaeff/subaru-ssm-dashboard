# Handoff: ECU agent (worktree cpwt-ecu, branch wip/ecu)

Updated: 2026-12-18. Base: released 1.0-beta19. Local commits only, never pushed. Version/README/changelog/latest.json untouched.

## Goal (from the brief)

1. ECUs without RomRaider logger definitions (EDM LHD Legacy/Outback BL/BP): std params for unknown ids; probe
   (read-only A8) candidate extended addresses from the closest known ROMs, plausibility over a few seconds, mark
   «подобрано», switch to turn off; check newer logger defs to bundle; LearnedValues for unknown ids; tests; honest limits.
2. EGT MAX31855 on the Arduino SensorBox not detected (module on its own 3.3 V converter): sketch + app diagnostics,
   wiring per board, docs, firmware bump, rebuilt hex/bin.
3. AVCS 4 phases: exhaust sides, L/R divergence alert for exhaust too, explain which side is L/R (with cylinders).
A. Fine A/F trims E82/E83 (E30/E17, E81/E48) preferred over std 0x09/0x0A with std fallback.
B. SSM A0 block read (additive SsmClient.readBlock), used by LearnedValues.readAll, A8 fallback after 2 misses.
C. RomRaider gauge_min/gauge_max into romraider_ssm.json → RrParam.gauge → Scales.ofParam → Metrics.ofParam.

## Done

- Task 1: `ssm/RomProbe.kt` (pure logic: similarity, donors, anchors, agrees, Tally, plausible, decide, probe(),
  Entry cache JSON, due, params), `service/RomProbeJob.kt` (runner, hook in EcuService after readRomIam),
  `RomRaider.kt` (available() falls back to probed params; borrowed(), needsProbe(), probeDonors(), template()),
  `Repo.settings.romProbe`, EngineGuard SIBLING_NOTE checks → `RomRaider.borrowed`, UI: RomProbeBlock in
  `ui/EcuDefsUi.kt`, «подобрано» on SensorsScreen, LearningTab note (LearnedValues.Result.borrowed), en.tsv lines,
  `docs/knowledge/ecu-unknown-roms.md`. (c): nothing newer to bundle (v370 latest; TD-D Alpha == GitHub latest).
- Task 2: sketch FW 7 (`hardware/sensorbox/sensorbox.ino`: TC0 read every frame, tcCode 8/16/32 + 1/2/4 with CJn,
  1 MHz SPI, ch list current), hex + bin rebuilt (manifests match the ino), `BOX_FIRMWARE = 7`,
  `SensorBox.tcReading` diagnostics with board pins, BoxReading.hint shown in the live card, README wiring table,
  sensors-catalog.json tip, docs/knowledge/sensors-catalog.md.
- Task 3: settings hint with sides/cylinders, «Этот ЭБУ отдаёт ещё: …» (EngineGuard.avcsSidesGiven), camSkew text via
  EngineGuard.camSkewText with cylinders (H6 aware).
- Task A: EngineGuard roles afCorrHi (E82, E30) / afLearnHi (E83, E17), floats E81/E48 when polled anyway;
  `EngineGuard.fineTrim` (agree with std within 3 % / 1.6 %, snap |x|<0.005 to 0), LogColumns roleColumn.
- Task B: `SsmClient.readBlock/blockReads/blockBody/blockAnswer/BLOCK_MAX`, `LearnedValues.readBlocks` (≥16 addrs,
  span ≤ 2×+8, ROM remembered in noBlocks for the app session), test `BlockReadTest.kt`.
- Task C: build_defs.py `gauge()` → conversions get [.., gmin, gmax] (277 SSM conversions; JSON otherwise identical,
  verified), RrParam.gauge (JSON + RomRaiderXml), Scales.ofParam, Metrics.ofParam.

## Status: done

- Full `:app:testDebugUnitTest` green: 1694 tests, 0 failures (2026-12-18 22:29). BusListenTest.fourThermocouples was
  updated for the new problem text («нет ответа модуля» in place of «нет модуля MAX31855»).
- i18n: `python3 tools/i18n/scan.py stats`: 0 pending in every touched file.
- Squashed into one commit on wip/ecu (local, not pushed). Nothing in progress.

## Not done / open

- Nothing tried on a car or a board: the probe, A0 block reads and MAX31855 diagnostics are covered by unit tests
  over the real definitions and fake ECUs/frames only.
- RomProbeJob (glue) has no direct test; its logic is RomProbe.probe, which is tested end to end.

## Known risks

- RomProbe: ~1/3 of ROMs have unique layouts → nothing found; ~2 % residual wrong-but-plausible address risk
  (mitigated by plausibility, borrowed handling in the guard, «подобрано» mark, off switch). FLKC table on «Обучение»
  needs ROM axes (not probeable). Engine must run. Each sample holds EcuLink.mutex ~0.5–1 s (5+4 samples, once per ROM).
- Fine trims add 2 addresses × 2 per poll on ROMs with E82/E83 (~466 ROMs).
- A0 block reads: an ECU that ignores A0 costs two 2 s timeouts once per app session per ROM (Learning read budget 8 s).
- SensorBox FW 7: TC0 now always in D lines (`TC0=!8` without a module); app shows it only for a configured slot.

## How to verify

- `/private/tmp/claude-501/s/941442678238/tools/gbuild.sh /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-ecu :app:compileDebugKotlin`
- `… :app:testDebugUnitTest --tests 'kg.forester.sg.RomProbeTest'` (and the others above), then full `:app:testDebugUnitTest`.
- `python3 tools/i18n/scan.py stats` (≥98 %); `python3 tools/romraider/build_defs.py` reproduces romraider_ssm.json.
- SensorBox: `hardware/sensorbox/build-hex.sh`, `build-bin.sh` (arduino-cli; avr 1.8.6, esp32 3.3.10 installed).
- Manual: unknown ROM car → Настройки → Машина и адаптер shows «Адреса для прошивки не из базы» after ~5 s idle.

## Decisions

- Probe accepts a role only when exactly one plausible candidate among donors that passed anchors; FBKC/FLKC floats
  must sit on the 1/256 grid, trims 0 or ≥0.01 %, IAM on the 1/32 grid.
- Hi-res trims: 2-byte variants only as roles (cost), floats only if already polled.
- A0 only on K-line (not ELM327, not CAN). Per-connection 2-miss rule + per-ROM session memory.
- Rulings doc docs/superpowers/2026-11-01-carpulse-rulings.md not found anywhere: followed docs/knowledge and nearby code.

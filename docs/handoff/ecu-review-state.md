# Handoff: ECU package review (worktree cpwt-ecu, branch wip/ecu)

Reviewer: independent adversarial review of 483ce4f (diff 7ae1bf9..483ce4f). Local commits only, never pushed.

## Status: done (2026-12-19)

Full `:app:compileDebugKotlin :app:testDebugUnitTest` green after all fixes: 1696 tests, 0 failures (1694 + 2 new).

## Checked, no bug found
- RomProbeJob: disconnect/ECU change (new SsmClient per connection, checked per request), call pause and ACC off
  (session's finally nulls EcuLink.client), service stop (scope cancelled), demo, passive line, cache keyed per
  upper-case ROM id, JSON default "{}" and unparsable → empty, version mismatch → due.
- Read-only: the probe uses SsmClient.read (A8 00) only; LearnedValues/readBlock add A0 only; no B0/B8 in the package.
- A0 frame (A0 00 a2 a1 a0 n-1 → E0 + n, checksum checked in exchange), BLOCK_MAX 128 (answer 134 bytes, length byte
  129), wrong size or non-E0 → miss, 2 misses → A8 for the connection and the ROM for the session; ELM
  (maxReadAddrs 1) and CAN excluded; OP2 K-line goes through KLineTransport like KKL.
- Fine trims: same sign convention as 0x09/0x0A, snap 0.005 only hits the formulas' 0 (steps 0.0122/0.0488),
  out of ±50 or outside tolerance → std; log column af_corr_pct/af_learn_pct gets the post-withDirectMap value.
- Gauge scales: from the same (first) conversion as the expr/units shown; lo<hi enforced (NaN/equal dropped) in
  build_defs, JSON parse and RomRaiderXml; only speed/distance/consumption convert, max converted, min 0 there.
- Firmware 7: MAX31855 decoding (D31..18 TC, D17/D3 reserved, D16 fault, D15..4 CJ signed 12-bit, D2..0), SPI mode 0
  1 MHz, CS setup 1 µs, no blocking delay added (the 250 ms at start removed); manifests' sha256 match ino/hex/bin,
  fw=7 embedded in all 5 images. TC_CS 10 is never an allowed output/colour-CS pin, so per-frame CS toggling is safe.
- AVCS sides (RH = bank 1 = cyl 1,3 / LH = 2,4) correct; avcsSidesGiven == old AVCS_ROLES check.
- i18n: scan.py stats: 0 pending in every touched file.

## Findings, fixed
1. bcc63b9: RomProbeJob.sample held EcuLink.mutex for a whole sample. Over the bundled base (leave-one-out, 8 donors):
   median 33 A8 requests / ~236 addresses per anchor sample, 22 per target sample → ~3-5 s freezes of the live poll
   and EngineGuard, 9 times (the ECU handoff said 0.5-1 s). In stream mode (fastPoll defaults to true) each probe
   request stops the stream. Fix: lock per request (fair mutex → poll interleaves) and EcuLink.sideReads: while the
   probe samples, the poll loop uses plain requests instead of the stream.
2. b5c7e95: RomProbe.decide returned Found with anchors only when no role was plausible/unambiguous; the ignition
   going off after the anchor stage gave exactly that. A Found entry is never due again → the ROM never probed again.
   Fix: decide → null without a role; probe → said=false (no try) when < 3 of 4 target samples got any answer.
   New tests fail against 483ce4f's RomProbe.kt (verified).
3. eaee6c5 (minor): RomRaiderXml.exportBase dropped gauge_min/gauge_max; now exported, round-trip test checks them.

## Plausible, not fixed (see final report for reasons)
- Junk RAM reading 0 passes plausibility for float FBKC/FLKC/learning (design's ~2-3 % residual risk).
- A ticked E82/E30/E83/E17 loses its own CSV column when af_corr_pct/af_learn_pct is on (covered as role twin).
- Unsynchronised read-modify-write of Repo.settings.romProbe between the job and the UI switch/«Подобрать заново».
- MAX31855 reading exactly 0.00 °C and CJ 0.0000 °C gives v == 0 → code 16 (pre-existing: FW 6 said !8).
- readAll: an `expired` budget inside readBlocks still lets one A8 read follow.
- Nothing here tried on a car or board.

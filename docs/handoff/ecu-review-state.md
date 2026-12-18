# Handoff: ECU package review (worktree cpwt-ecu, branch wip/ecu)

Reviewer: independent adversarial review of 483ce4f (diff 7ae1bf9..483ce4f). Local commits only, never pushed.

## Status: in progress (2026-12-19)

## Checked so far
- RomProbeJob link safety (mutex, stream mode, disconnect, call pause, service stop), RomProbe.probe/decide/due/JSON.
- Read-only: probe uses SsmClient.read (A8 00) only; LearnedValues/readBlock A0 only; no B0/B8 anywhere in the package.
- A0 frame (A0 00 a2 a1 a0 n-1 → E0 + n, checksum in exchange), BLOCK_MAX 128 (answer 134 bytes, length byte 129),
  ELM (maxReadAddrs 1) and CAN excluded; OP2 K-line goes through KLineTransport like KKL.
- Fine trims: same sign convention as 0x09/0x0A, snap 0.005 only hits the formulas' 0 (steps 0.0122/0.0488),
  tolerance falls back to std; log column mapping (roleColumn) logs the post-withDirectMap value.
- Gauge scales: from the same (first) conversion as the expr/units shown; lo<hi enforced (NaN/equal dropped) in
  build_defs, JSON parse and RomRaiderXml; Indicator converts max for speed/distance kinds (min 0 there).
- Firmware 7: MAX31855 decoding (D31..18 TC, D17/D3 reserved, D16 fault, D15..4 CJ signed 12-bit, D2..0), SPI mode 0
  1 MHz, CS setup 1 µs, no blocking delay added (the 250 ms at start removed); manifests' sha256 match ino/hex/bin,
  fw=7 embedded in all 5 images. TC_CS 10 is never an allowed output/colour-CS pin, so per-frame CS toggling is safe.
- AVCS sides (RH = bank 1 = cyl 1,3 / LH = 2,4) correct; avcsSidesGiven == old AVCS_ROLES check.
- i18n: scan.py stats: 0 pending in every touched file.

## Findings
1. CONFIRMED, fix in working tree: RomProbeJob.sample held EcuLink.mutex for a whole sample. Measured over the bundled
   base (leave-one-out, 8 donors): median 33 A8 requests / ~236 addresses per anchor sample, 22 per target sample →
   ~3-5 s freezes of the live poll and EngineGuard, 9 times (handoff said 0.5-1 s). In stream mode (fastPoll defaults
   to true) each probe request stops the stream. Fix: lock per request (fair mutex → poll interleaves) and
   EcuLink.sideReads: while the probe samples, the poll loop uses plain requests instead of the stream.
2. CONFIRMED, fix in working tree: RomProbe.decide returned Found with anchors only when no role was plausible or
   unambiguous; the ignition going off after the anchor stage gave exactly that (target reads all null). A Found
   entry is never due again → that ROM is never probed again. Fix: decide → null without a role; probe → said=false
   (no try) when < 3 of 4 target samples got any answer. Tests theEcuSilentAfterTheAnchorsDecidesNothing,
   anchorsAloneAreNoFinding; disagreeingDonors… adjusted (ambiguous IAM alone is now no finding).

3. CONFIRMED (minor), fix in working tree: RomRaiderXml.exportBase dropped the new gauge_min/gauge_max, so the
   documented "read back it is the base" no longer held for gauge scales (merge doesn't compare them, so the
   round-trip test still passed). Fix: export the attributes; round-trip test checks gauges.

Fixes 1 and 2 committed (bcc63b9, b5c7e95); RomProbeTest 17/17 + BlockReadTest 5/5 green with them; the three new or
changed RomProbe tests fail against 483ce4f's RomProbe.kt (verified), i.e. they catch finding 2.

## Next
- Full compile + unit suite with fix 3, commit it, final report.

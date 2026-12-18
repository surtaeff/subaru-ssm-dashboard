# ECUs the logger definitions don't know (RomProbe)

Most EDM Legacy/Outback BL/BP (2.0R, 2.5i, 2003–2009) and many other European ROMs are in no public logger
definition: not RomRaider v370 (the latest official one), not the TD-D/SubaruDefs fork (Alpha = GitHub latest,
last commit 2024-09; Stable). `ecu_ids.json` knows 17 EDM Legacy/Outback ids, mostly 3.0R and GT. Checked again for
this change: nothing newer to bundle (`tools/romraider/build_defs.py` reproduces the bundled JSON byte for byte).

## What such an ECU still gives

- **Every standard parameter** its init's capability bits list (`RomRaider.available`: `capOk`, independent of the
  ROM). That includes MAP, MAF, load inputs, injector pulse, A/F correction and learning #1, AVCS sides (P48/P49,
  P83/P84 where listed), knock correction advance.
- **No extended parameter** (IAM E31, FBKC E39, FLKC E41, A/F learning A–D E44–E47…), so no «Обучение» tab, no
  IAM on the guard. A sibling ROM (same first 7 hex digits and CPU byte) is used when there is one (`SIBLING_NOTE`).

## The probe (`ssm/RomProbe.kt`, `service/RomProbeJob.kt`)

RAM layouts are shared within a software family. The probe borrows a known ROM's addresses only after checking them
on this ECU, read-only (SSM A8), with the engine running:

1. **Donors.** Known ROMs with the same CPU byte (last byte of the ROM id: 06 SH7055, 07 SH7058, 05 16-bit…),
   ranked by `similarity` (same first byte, engine nibble, turbo flag), deduplicated by layout; up to 8 (3 on a
   slow cable). Each needs ≥2 *anchors* this ECU can check and ≥1 target.
2. **Anchors**: extended parameters that copy a standard value. MAP (E51/E88/E20/E98 vs P7 0x0D), load
   (E32/E87/E2/E100/E86/E97 vs MAF·60/RPM), injector pulse (E60/E99/E28/E103 vs P21 0x20), A/F correction
   (E81/E82/E30 vs 0x09), A/F learning (E48/E83/E17 vs 0x0A). Each anchor read together with its standard bytes in
   one request, 5 samples ~0.7 s apart, only at 500–7500 rpm and where the standard value says something (MAP ≥15
   kPa, |trim| ≥2 %…). A donor passes with ≥2 anchors confirmed (≥¾ of ≥2 samples agree) and none contradicted.
3. **Targets** of the donors that passed (IAM, FBKC, FLKC, A/F learning A–D and #2), read 4 times; kept only when
   plausible: IAM in (0, 1] on the 1/32 grid and steady (raw E1: /16); FBKC/FLKC in −16…2°, a float one on the
   1/256 grid (the ROM's steps are multiples of 1/128: junk bytes land there about once in 30 000); learning in
   ±25 %, 0 or at least 0.01 % (a junk float's bits give 1e-20 %), and steady. A role whose passing donors disagree is kept only if exactly one candidate is plausible.
4. **Result** per ROM in the settings (`romProbe`), versioned: found → the parameters join `available()` with the
   name and formula of the donor's definition and a description starting «подобрано по ROM …». Nothing found → tried
   again after a week, 3 times at most; an engine that stopped before any anchor said anything counts no try.

What the driver sees: Настройки → Машина и адаптер → «Адреса для прошивки не из базы» (status, what was found, a
switch to leave it off, «Подобрать заново»); «подобрано» on the parameter's line on «Датчики»; a note on
«Обучение». The guard treats such addresses like a sibling's (`RomRaider.borrowed`): no FBKC-only live pull, the
fast-poll short list leaves it out, a direct MAP from it is range-checked.

### Numbers (leave-one-out over the bundled base, 615 ROMs)

- Ranking alone (most similar ROM's address) gives the right IAM address for ~52 %: not good enough to use unchecked.
- With ≥2 anchors at identical addresses and no mismatch, the targets were the same in 97 % (1192 of 1228 pairs).
- Simulated probe with up to 10 donors: IAM right 360, wrong 7, ambiguous (left out) 23, nothing 195.

### Limits

- About a third of ROMs have a layout no other ROM shares: nothing is found, the probe says so.
- ~2 % residual risk of a wrong but plausible address (the "wrong 7" above). Mitigations: plausibility, the
  borrowed-address handling in the guard, the «подобрано» mark, the off switch.
- The FLKC *table* on «Обучение» also needs the ROM's axes (`learning_axes.json` or the driver's ECUFlash file):
  those live in ROM, not RAM, and can't be probed. IAM and the A/F learning A–D show without them.
- The engine must run (anchors are live values); a stopped engine gives nothing.
- No writes, ever: A8 reads only.

## Fine A/F trims (EngineGuard.fineTrim)

The standard bytes 0x09/0x0A step 0.78 %. Where the ROM has them the guard reads E82 (correction, `(x*.01220703)-100`)
and E83 (learning, `(x*.04882812)-50`), else E30/E17 (16-bit, same scales), and uses the 4-byte floats E81/E48 only
when the driver polls them anyway. 2 bytes more per poll each. A fine value replaces the standard one only within
3 % (correction) / 1.6 % (learning) of it: both are in one poll, so a wrong address can never move a trim. The 2-byte
formulas give −0.000005 for the ECU's 0: snapped to exactly 0, which the reset and open-loop checks look for.

## Block reads (SsmClient.readBlock)

`A0 00 a2 a1 a0 (len−1)` → `E0` + len bytes, up to 128 bytes. Used by «Обучение» for the FLKC table and the axes
(16+ addresses spanning at most twice their count): an 11-byte request per 128 bytes where A8 sends 3 bytes per
address (a 30-cell float table: 120 addresses, ~370 request bytes, about 1 s at 4800 baud; by blocks about half
that), and fewer requests where an ECU takes only short A8 frames (16 or 4 addresses). Two unanswered blocks in a row
and the connection reads by A8; the ROM is remembered for the app session. K-line cables only (not an ELM327's
one-address frame, not CAN). Not yet tried on a real ECU: the A8 fallback is what keeps that safe.

## AVCS sides

RomRaider's Right/Left are Subaru's RH/LH as seen from the driver's seat facing forward: right = bank 1, cylinders
1 and 3 (H6: 1, 3, 5; P0011 is the right intake), left = bank 2, cylinders 2 and 4 (2, 4, 6; P0021). The standard
AVCS byte 0x3C (P48) is the right intake; P49 the left intake, P83/P84 the right/left exhaust, each behind its own
capability bit. The camSkew alert names the sides with their cylinders.

## Для пользователя

- Если вашей прошивки нет в базе (так у большинства европейских Legacy/Outback BL/BP), стандартные параметры
  работают все, а IAM, коррекции по детонации и обучение приложение подбирает само по похожим прошивкам и проверяет
  чтением при работающем двигателе. Подобранное помечено «подобрано» и выключается в Настройки → Машина и адаптер.
- Найти удаётся примерно для двух прошивок из трёх. Значения стоит один раз сверить с RomRaider или ActiveOBD.

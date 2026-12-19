# wip/addons2 — state

Branch `wip/addons2` from beta20-int 4de47bb, int merged twice (80b0f77, then 8151ccc). Rules:
carpulse-handoff/specs/phase2-rules.md. Not pushed, version/changelog/latest.json untouched; README only in «3D-модели».

## Items

1. **USB colour-screen firmware as packs** (4a468b0 → d2c7904, layout fix after the screenshots)
   - `tools/packs/build_packs.py`: one `file` pack per `hardware/usbscreen/bin/usbscreen-*.bin` (17 images, 8.3 MB),
     id `usbfw_<board>[_pre3]`, group `usbscreen_fw`, add-on `usb_screen`, the bytes as they are (sha256 = the file's).
   - `app/build.gradle.kts`: `<file>usbscreen-*` left out of the assets unless `-PbundlePacks=true`.
   - `packs/UsbFirmware.kt`: READY / MISSING / DAMAGED by the catalog's sha; `verified()` returns bytes only when the
     sha matches; `fetch()` removes a damaged copy and installs through PackManager (byUser).
   - `ui/FirmwareStep.kt` in «Прошить экран»: size, state line, progress, «Скачать / Остановить / Повторить / Скачать
     заново»; the flash button and «Сохранить .bin» stay off until every image of the board is READY.
   - `flash/EspFlasher.kt`: flashes `custom ?: UsbFirmware.verified(...)`, otherwise refuses with a message.
   - `AutoPacks`: the chosen boards' firmware (≈0.5 MB each) is fetched ahead while USB_SCREEN is on.
   - Debug only: `--es packsBase http://127.0.0.1:8765/` (PackManager.testBase) for the emulator's local server.
   - Tests: PackCatalogTest (+2: every image is a pack of that exact file, images out of the APK; hosted vs external
     packs), UsbFirmwareTest (5).
2. **Speech model through the pack installer** (b5c9396)
   - `tools/packs/external.json` → catalog entries `voice_ru` / `voice_en` (group `voice_model`, strip 1, GitHub
     «voice-model» release first, alphacephei second; sizes/sha measured on the real zips).
   - `PackManager.await()` — same queue, returns at once if the pack is there in any state (LEGACY = an older app's
     `vosk-ru/am|conf`, so nobody downloads again). `Voice.download` now calls it; its own HTTP+unzip code is gone.
   - `verify_release.py --dir` skips external packs (they are checked online).
   - Tests: VoiceModelPackTest (4).
3. **Verified archive kept when unpacking fails** (4a468b0)
   - `PackInstaller.Failed(message, cause)`, `Refused` for content that will always fail (path outside, too many
     files, too big): only then the part is deleted. Tests: PackInstallerTest +3.
4. **Review notes** (bfaee24)
   - `addons/BoxRelease.kt`: the switch-off is written (commit) before the loop stops, cleared when the box hears
     `X`/`H 0`; at the next start with the add-on still off, `afterCrash` looks for 90 s for a remembered box id with
     permission, asks `?`, and says the two lines only to an `I SENSORBOX` answer.
   - `ComponentSwitch.sync(reconcile = true)` at the process's first sync asks `requestRebind` when the listener is on
     and access is granted. Tests: BoxReleaseAfterCrashTest (5).
5. **3D credits** (0885bdd)
   - `addons/ModelCredits.kt` (one table, bodies + engines), `ui/ModelCreditsList.kt` — «Авторы 3D-моделей» in the
     «3D-автомобиль» details. ModelCreditsTest (4): every CarModels3d id and packs-src body/engine has a credit, the
     sources match README. README: the NC-SA bodies are in `packs-src/`, a line pointing to the in-app list.
   - **Open:** GD («Impreza WRX STI (GD)», file `generic_toyama_xr_sedan.glb`) has no recorded author/licence anywhere
     in the repo or README; shown as «автор и лицензия не записаны», the test pins it as the only such body.

## Checks

- Final full `clean :app:testDebugUnitTest :app:assembleDebug` on 5a28b92 (int af447e4 merged): BUILD SUCCESSFUL,
  274 classes, 2492 tests, 0 failures, 0 errors; APK 115 336 696 bytes. (Earlier on 55140e0, int 8151ccc: 2484 / 0.)
- `build_packs.py --check`: ok, 37 built packs + 2 external = 39 in the catalog.
- Debug APK (clean build): 115 331 529 bytes, 1320 entries, 115.1 MB compressed; no `usbscreen-*.bin` inside
  (the 17 images weigh ≈4.1 MB compressed, 8.3 MB raw).
- Emulator (local throttled server via adb reverse; 3 sessions, app data restored after each, settings.xml compared
  byte for byte): carpulse-handoff/shots-v2/addons2/
  01 firmware step downloading (no server yet: the fetch retries, shown as «Скачиваю: 0 %»), 02 «Скачана и проверена»
  + «Прошить экран» on, 03 one byte changed on the unit → «Файл повреждён… Скачать заново», flash off,
  04 voice settings «скачиваю модель распознавания: 26 %», 05 the voice add-on's packs (RU 49 %, EN «Скачать»),
  06 model installed («слушаю»; `files/vosk-ru/.pack.json` = voice_ru), 07–08 «Авторы 3D-моделей».
- The first session froze the emulator (adb shell hung, then offline); it was restarted with the HANDOFF.md command
  under the emu lock and the app data restored.
- Commit after the screenshots: the firmware step's action moved under its text (the title was cut in the 360 dp
  panel). It is included in the final full run.

## Open / risks

- GD credit unknown (see 5). The «packs» GitHub release does not exist yet: firmware and body packs download only
  after it is published with `tools/packs` files (`verify_release.py`). The voice zips are on the existing
  «voice-model» release.
- While a fetch waits between retries (no network) the step says «Скачиваю: 0 %», not «жду сеть».
- BoxRelease after a crash is not tried on a real box (no hardware here); covered by pure tests and the wiring test.

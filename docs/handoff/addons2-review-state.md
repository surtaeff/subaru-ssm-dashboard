# wip/addons2: independent review, state

Reviewed: the branch's own diff `af447e4..2b0c7e1` (int merged up to af447e4), with docs/handoff/addons2-state.md.
Fixes are on wip/addons2 after 2b0c7e1 and not pushed. Version, changelog and latest.json are untouched. en.tsv is
append-only (the `// wip/addons2 review` block).

## Commits

- b28aa19 Firmware after an app update shows «Есть новая версия» and is fetched ahead. While a fetch waits, the step
  says it is waiting for the network or the queue.
- e2f2397 Voice: the old downloader's leftovers (`vosk-*.part`, the cached zip) are removed at the next model fetch.
- 0ba7e61 SensorBox release after a crash:
  - the add-on state and the note are checked again when the box answers;
  - ECU cables are not asked;
  - the search stops after 5 starts;
  - the note is cleared only after both lines are written.

Tests: FirmwarePackReviewTest (5), VoiceLeftoversTest (1), BoxReleaseReviewTest (4). All of them test behaviour; none
only checks the source text.

## Findings

### Fixed

1. **CONFIRMED: firmware from an older app version was called damaged and was not fetched ahead** (b28aa19).
   - An update that changes an image changes the catalog's sha256. The copy that is already installed then becomes
     OUTDATED: its mark keeps the old sha.
   - `UsbFirmware.status` turned that copy into DAMAGED, so the step said «Файл повреждён…».
   - `AutoPacks.want` used `PackManager.usable` (any version counts as present), so the new image was never
     prefetched. The first flash after an update therefore needed the internet, which is what «Прошивка… без
     интернета» promises it won't.
   - Fix:
     - a new Status OUTDATED, never flashed (only READY is), shown with «Обновить»;
     - `AutoPacks.present(group, state, bundled, byUser)`: firmware counts as present only in this catalog's version.
2. **CONFIRMED, older than this branch: «Обновить» did nothing on an OUTDATED pack in PackLine** (b28aa19). `want()`
   took the pack as present. Now a fetch the user asks for (byUser) downloads it.
3. **The author's open point** (b28aa19).
   - With no network the step said «Скачиваю: 0 %». It now says «Жду сеть: скачаю, когда она появится», or «Жду сеть:
     скачано N %…» when part of the file is already there. It polls NET_CAPABILITY_VALIDATED on IO every 2 s, but only
     while a fetch is running.
   - A job waiting behind another pack (for example the 46 MB speech model) says «Жду очереди…». This uses a new
     `PackJob.queued` flag.
4. **PLAUSIBLE: a queued install could fetch a pack twice** (b28aa19). It would fetch again a pack that the item
   before it in the queue had just installed (`Voice` → `await`). `PackManager.fetchDue` now skips an INSTALLED pack
   when its turn comes. A job stopped while it was queued no longer leaves an error behind.
5. **CONFIRMED: a disk leak from the old voice downloader** (e2f2397). A cut unpack left `files/vosk-ru.part`, up to
   90 MB. The old code removed it at its next download, but the packs installer never touches it. It is now removed,
   together with `cache/vosk.zip`, before a model fetch.
6. **PLAUSIBLE: `afterCrash` could send X / H 0 after the add-on was switched back on** (0ba7e61). The on/pending
   check ran only before the open + DTR + 2.2 s + up to 4 s ask round. `BoxRelease.answer` now checks the box's
   `I SENSORBOX`, the note and the add-on at the moment of the answer.
7. **PLAUSIBLE: the search cost** (0ba7e61).
   - A CH340 KKL without a serial has the same VID:PID as a CH340 box, so `BoxFirst.remembered` matched it. Whenever
     the ECU loop wasn't holding that cable, the search could open it, set DTR and write `?`.
   - A box taken out for good cost 90 s of searching at every start.
   - Now these are never asked: ECU adapters (`isEcuAdapter`), cables an ECU answered on, and known screens.
   - The note is dropped after 5 starts without finding the box (`MAX_STARTS`).
   - Still true: no permission prompts (only devices with permission are asked), and nothing is sent to anything
     that isn't the box.
8. **CONFIRMED: SensorBoxLink cleared the note before writing the two lines** (0ba7e61). It did so even when the write
   failed. `BoxRelease.say` now tries both lines and returns true only when both went out; only then is the note
   cleared.

### Refuted, or left as they are

- **Wrong board's image: REFUTED.**
  - The pack id comes from `ScreenModel.id`.
  - PackCatalogTest maps every ScreenModel (and its pre3 image) to its exact file and sha.
  - `build_packs.py` exits on an image of a board it doesn't know.
- **Unverified, partial or changed file reaching EspFlasher (TOCTOU): REFUTED.**
  - `verified()` reads the bytes once, hashes that same array, and the flasher writes that array.
  - EspFlasher checks again at every flash, whatever the UI showed.
  - A partial download never gets a mark, and its sha would not match anyway.
- **«Сохранить .bin»: works.** It saves only verified bytes (both P4 images) and is off until they are READY.
  **A user-picked .bin: unchanged.** It is not gated on the download.
- **Users who flashed before:**
  - After the update the APK has no image, so a user offline from then on cannot flash or save. This is by design.
  - AutoPacks prefetches the image of each chosen board at the first start with a network (with finding 1, also
    after later updates).
- **Release blocker (owner's step):** the GitHub «packs» release does not exist (checked: `releases/tags/packs` →
  404). Until it is published with `tools/packs` files, every firmware fetch fails with «Сервер отказал…» (not
  retried) and nobody can flash a colour screen.
- **Voice, existing installs: REFUTED, nothing re-downloads.**
  - `Voice.modelReady` (am/ or conf/) is checked before `await`.
  - `await` returns for LEGACY and OUTDATED.
  - PackLine shows LEGACY as «Установлен».
- **Voice URLs and sha:** the GitHub copy comes first, alphacephei second. Checked:
  - the GitHub release digests equal the catalog sha256 and sizes;
  - both alphacephei zips, streamed through sha256, equal the catalog too.
- **Voice with no network:** each URL gets about 2 min of retries, so about 4 min in all, holding the pack queue.
  Then «Нет интернета, модель скачается, когда он появится», and the 30 s watchdog tries again. Other packs wait
  behind it; finding 3 now shows that as «Жду очереди». PLAUSIBLE, left as is.
- **Voice, stopping the model download: PLAUSIBLE UX, not fixed.** «Остановить» on the model's PackLine during
  `await` only stops it until the watchdog starts again about 30 s later.
- **PackInstaller: REFUTED.**
  - Marked installed but corrupt: the mark is written only after the swap. A kept part is hashed again on retry (a
    bad one is deleted and fetched again).
  - Disk: `.tmp-` is removed on failure. A kept part is at most the pack's size and is cleaned after a week.
  - Refused (path outside, too many files, too big) comes only from the content of a sha-checked archive, so a
    second fetch would give the same result. A file over its size during the fetch is deleted separately. The
    classification is correct.
- **`ComponentSwitch.sync` rebind: REFUTED.** It runs once per process, on the components executor. It is gated by
  SDK ≥ 24, `wanted` and `granted`, and wrapped in runCatching. No loop, no crash on API 23–34.
- **Main-thread IO: PLAUSIBLE, minor, not fixed.**
  - `BoxRelease.changed` calls `commit()` on the thread that switches the add-on. This is deliberate: it must reach
    the disk before a crash.
  - «Сохранить .bin» hashes ≤ 4 MB in the result callback. The old code copied the asset there too.
- **`UsbFirmware.fetch` removes a damaged copy outside the pack queue: PLAUSIBLE, narrow, not fixed.** The button is
  hidden while a job for the board runs. Damaged (INSTALLED mark, bad bytes) is never auto-fetched.
- **Tests that only check source text:**
  - `UsbFirmwareTest.theFlasherOnlyTakesAVerifiedImage`, `VoiceModelPackTest.voiceNoLongerFetchesByItself` and
    `BoxReleaseAfterCrashTest.theWiring` remain.
  - BoxRelease's answer and write logic now also has pure tests.
  - The wiring test's `putBoolean(KEY, true).commit()` text was kept as it was.
- **Weakened tests: none.** In PackCatalogTest, the hosted packs keep every assertion they had (file name, dir,
  GitHub URL). `theCatalogDescribesPacksSrc` is limited to the groups built from packs-src; the firmware has its own
  exact-file test.
- **GD credit:** unknown (the author's open point, unchanged).

## Checks

- Full `:app:testDebugUnitTest :app:assembleDebug` on 0ba7e61 (incremental, not clean): BUILD SUCCESSFUL. 277
  classes, 2502 tests (the author's 2492 + 10), 0 failures, 0 errors. The debug APK has no `usbscreen-*` entry.
- `python3 -I tools/packs/build_packs.py --check`: ok, 37 packs, catalog up to date.
- The emulator was not used. The changes are status texts and pure decisions, all covered by the unit tests above.

# Content packs

The 3D bodies (except the SG5 and the GT3 R stand-in), the rendered engines and the SensorBox boards' 3D views
no longer ship inside the APK. They are **content packs**: zip files on the GitHub pre-release `packs`, fetched by the
app when they are needed (spec: `carpulse-handoff/specs/addons.md`, section 8).

| What | Source | In the APK |
|---|---|---|
| Bodies `car_22b … car_va` (12) | `packs-src/car_*` | only `assets/car_thumbs/<id>.webp` (the chooser's picture) |
| Engines `engine_ej_t`, `engine_ej_na`, `engine_fa` | `packs-src/engine_*` | nothing (the drawn engine stands in) |
| Boards' 3D views `boards3d` | `packs-src/boards3d/<board>/board_*.webp, meta.json` | `assets/boards3d/<board>/top.*` (wiring diagrams) |
| SG5 `car`, stand-in `car_gt3r` | `app/src/main/assets` | yes, always |

## How the app gets them

- `assets/packs/catalog.json` lists each pack with its size and **sha256**. The APK's signature vouches for the
  catalog, and the downloader refuses any file whose sha differs.
- File names carry the start of the sha (`car_sh-a1b7dcc67d91.zip`). A pack that changes gets a new name, so a file an
  older APK points to is never replaced or deleted on the release.
- `AutoPacks` fetches on its own only what the screen needs now:
  - the body of the car shown, right away on the first start after an update, otherwise 20 s after the start;
  - the engine, when «Мониторинг» opens;
  - the boards' views, when SensorBox opens.

  It fetches only packs of add-ons that are on and only up to 8 MB, and it pauses after a failure. Anything bigger is
  fetched only when the driver taps «Скачать».
- A pack is unpacked aside, checked, and then swapped in. Nothing is ever deleted automatically: removing a pack is
  only Настройки → Дополнения → Место на устройстве → Удалить.

## Build

```
python3 tools/packs/build_packs.py          # build/packs/*.zip + SHA256SUMS, assets/packs/catalog.json, assets/car_thumbs/
python3 tools/packs/build_packs.py --check  # exit 1 if catalog/thumbnails are stale against packs-src
python3 tools/packs/verify_release.py --dir build/packs   # local files match the catalog
```

The zips are deterministic: the same `packs-src` gives the same bytes, names and catalog.

`PackCatalogTest` recomputes each pack's source-tree digest. It fails when `packs-src` changed (for example, a
`meta.json` edited on another branch) and the catalog was not rebuilt. **After merging any branch that touches
`packs-src/`, run `build_packs.py` again and commit the catalog.**

`-PbundlePacks=true` builds the packs into the APK as before (`packs-src` becomes an assets source). The app then
finds them there (`PackFs.bundled`) and never downloads them. Use it for a unit that is never online.

## Release routine (packs first, then the APK)

1. Run `python3 tools/packs/build_packs.py`. If the catalog changed, commit it with the release.
2. Upload `build/packs/*.zip` to the pre-release with tag **`packs`**. Create it once, mark it as a pre-release, and
   keep the old files on it: older APKs still point to them. Only add files, never replace any.
3. Run `python3 tools/packs/verify_release.py`. Every file must be `ok` from the release URL before the APK goes out.
4. Then build and upload the APKs as usual. A release build also makes the ABI splits (`carpulse-<ver>-arm64-v8a.apk`,
   `carpulse-<ver>-armeabi-v7a.apk`) next to the universal one: upload all three (`Updater.pickApk` picks the split).

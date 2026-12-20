# Pickers: no crash without a gallery / file app (wip/pickers, on 1.0-beta20)

## The bug
CarPulse 1.0-beta20 on an Allwinner K2401 head unit (Android 14 skin, SDK 29) crashed three times when the driver
tapped «Своя картинка» (theme background): `ActivityNotFoundException` for `GET_CONTENT image/*`. The unit has no
gallery and no DocumentsUI. Every picker launch in the app had the same exposure (only two were wrapped in runCatching,
which silently did nothing).

## What changed
- `data/FilePick.kt` (no Android in it): the order of system pickers, the launcher loop that skips a step that does
  not start, and the app's own file list (filter, sort, roots, safe/free file names).
  - picture: GET_CONTENT image/* → OPEN_DOCUMENT image/* → ACTION_PICK on MediaStore.Images → (Android 13+)
    ACTION_PICK_IMAGES → GET_CONTENT */*
  - document: OPEN_DOCUMENT (mimes) → GET_CONTENT (mimes) → GET_CONTENT */*
  - save: CREATE_DOCUMENT
  - a step is skipped on ActivityNotFoundException, SecurityException or any other launch failure (logged to SsmTrace
    as `pick: <step> not started: <exception>`).
- `ui/SafePick.kt`: `rememberFilePicker { uri -> … }` → `FilePicker` with `pickImage()`, `open(mimes, exts)`,
  `save(mime, name)`. One `StartActivityForResult` launcher, intents built per step; the result is `data.data`
  (or the first clipData item) on RESULT_OK, else null — the same callback shape the old contracts had.
  - no picker for a save: a new empty file in **Download/CarPulse** (MediaStore Downloads, Android 10+, real name read
    back when MediaStore renamed it), on Android 6–9 the public Download/CarPulse with the storage permission, else
    the app's own `Android/data/kg.forester.sg/files/Download`. A toast says where: «Нет приложения для выбора папки.
    Файл: Download/CarPulse/…». The caller writes into that Uri as before.
- `ui/InAppPicker.kt`: `InAppPicks` (one pending request, answered once; a new request closes the old one with null)
  and `InAppPickHost()` (in `MainActivity` at the root, after the splash) that shows the app's own dialog
  (CarAlertDialog, Chip, T, C):
  - asks READ_EXTERNAL_STORAGE (≤ 32) / READ_MEDIA_IMAGES (33+, picture only) first, with a «Разрешить» chip if refused;
  - «Галерея» (pictures only): MediaStore pictures newest first, thumbnails (loadThumbnail on 29+, MINI_KIND before),
    LRU cache, everything off the main thread;
  - «Папки»: Download, Documents, DCIM, Pictures, the memory root, then USB sticks / cards (getExternalFilesDirs
    volume roots, StorageManager.storageVolumes — `directory` on 30+, hidden `getPath` on 24–29 — and the usual
    head-unit mount points /storage/*, /mnt/usb_storage/*, /mnt/media_rw/*, /mnt/usbhost/*, /mnt/udisk/*, /mnt/usb…);
    folders first, files of the wanted extensions newest first, «Все файлы» shows the rest; listing off the main thread.
  - the chosen file goes back as a content:// Uri: MediaStore's for the gallery, our FileProvider's for a file
    (`file_paths.xml` got external-files-path, external-path and root-path), so `openInputStream`, `openOutputStream`
    and the DISPLAY_NAME queries of the callers all work.
- Manifest: `READ_MEDIA_IMAGES` (Android 13+ only).
- en.tsv: the new Russian strings.

## Launch sites (all through rememberFilePicker now)
| Where | What | In-app filter |
|---|---|---|
| MainActivity `LocalPickGaugeImage` (ThemeEditorTabs bg, LookSheet, GaugeDesigner, Gauges, BrandLogo) | pickImage | pictures |
| LogSettingsScreens PlateSettings | pickImage | pictures |
| LogSettingsScreens «Открыть CSV…» | open | csv, txt |
| LogSettingsScreens backup «Сохранить копию…» | save application/zip | — |
| LogSettingsScreens backup «Восстановить из файла…» | open | zip |
| CanImportUi DBC / RealDash | open | dbc, xml |
| CanSnifferUi «Открыть лог» | open | csv, log, txt |
| EcuDefsUi logger.xml | open | xml |
| PresetsUi «Открыть файл» | open | cpreset, txt |
| ThemeShare «Открыть файл» | open | cptheme, cpreset, txt |
| SensorBoxUi save .hex/.bin, save .ino, own firmware, FlashGuide save .ino | save ×3, open | hex or bin |
| UsbScreenUi own .bin, save .bin ×2 (+ pre-rev-3) | open, save | bin |

`git grep -n -E "GetContent|OpenDocument|CreateDocument" app/src/main/java` now finds only data/FilePick.kt; the other
`rememberLauncherForActivityResult` calls left are permission requests.

## Tests
`app/src/test/java/kg/forester/sg/FilePickTest.kt` (JUnit, no Robolectric in this project): fallback order for
pictures (29 and 33), documents and saves; the K2401 case (only ACTION_PICK answers); nothing answers → own list;
SecurityException / other failures skipped; only the first that starts is launched; list filtering/sorting/hidden
files/unreadable folders; roots order, dedupe and unreadable ones dropped; volume root from an app dir; safe and free
file names; the in-app request answered once and replaced. I18nCoverageTest covers the new strings.

## How to verify on a unit
1. A head unit or emulator without a gallery: `adb shell pm disable-user com.android.documentsui` and any gallery
   (`pm list packages | grep -i -E "gallery|photos|documents"`), then Тема → Фон → «Своя картинка»: the app's list
   opens (no crash), pick a picture, the background is set.
2. Настройки → Резервная копия → «Сохранить копию…» with DocumentsUI disabled: toast with Download/CarPulse/…,
   the file is there; «Восстановить из файла…» → «Папки» → Загрузки → CarPulse → the zip.
3. With the apps enabled again: the usual system pickers open as before.
4. SsmTrace log shows `pick: … not started` lines for each skipped picker.

## Not tested on hardware
- The dialog itself (layout on a 7"/10" unit, thumbnail speed on a slow SoC) — only compiled and unit-tested.
- USB stick roots on a real head unit (mount points differ per vendor; the list covers the common ones).
- Android 11+ (targetSdk 34): scoped storage hides other apps' non-media files from the «Папки» list; only media files
  and our own are visible there. Units of that age have DocumentsUI as a rule, so the system picker is used; the
  K2401 (SDK 29) has `requestLegacyExternalStorage` in effect and sees everything with READ_EXTERNAL_STORAGE.
- A save that the caller then fails to write leaves an empty file in Download/CarPulse.

## Build note
`gbuild.sh … :app:compileDebugKotlin :app:testDebugUnitTest`: a full (non-incremental) compile of this fresh worktree
ran the shared Kotlin daemon out of memory twice (GC overhead, while another worktree compiled in the same daemon).
It went through with `"-Dorg.gradle.jvmargs=-Xmx6g -Dfile.encoding=UTF-8" -Pkotlin.compiler.execution.strategy=in-process`
added: BUILD SUCCESSFUL, 2642 unit tests, 0 failures (FilePickTest 14, I18nCoverageTest 4 green).

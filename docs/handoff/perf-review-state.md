# Perf pass review — state (resume from here)

Review of `git diff 7ae1bf9..HEAD` on branch wip/perf (4 perf commits: f096de2, 87429cb, 6002f11, 3dbb7e7).
Baseline (before any review fix): `:app:compileDebugKotlin :app:testDebugUnitTest` BUILD SUCCESSFUL (up to date).

## Confirmed — fixed (387ea9b, 75be476; build + unit tests passed)
1. `app/src/main/java/kg/forester/sg/video/VideoDriving.kt:30` rememberCarMoving: a GPS fix stops counting after
   GPS_FRESH_MS (5 s), but the new effect re-evaluates only when Repo.live / Repo.gps emit. Old code re-evaluated on
   every recomposition of the caller (TorrentUi.kt:109 / :225 — e.g. a tap bumps `touched`/`controls`, read in the
   caller's scope). GPS lost (garage, tunnel) + no ECU readings → "moving" sticks, torrent seek/next/browse stay locked.
   Plan: `VideoDriving.freshForMs(gps, now)` + `collectLatest` loop that re-checks when the fix gets old; unit test.
2. `app/src/main/java/kg/forester/sg/service/Voice.kt:737` APP_OPEN is now async (IO lookup ~seconds on weak units),
   but a driver's own phrase posts its steps at fixed 1800 ms offsets (Voice.kt:533). Before, the blocked main thread
   kept the order; now step 2 can run before the app opens. Plan: next own-step waits for a running app lookup.

## Plausible — not fixing (reason)
- LabelCache (data/AppLabels.kt): labels kept for the process; a system-locale change or an app renaming itself
  shows the old name until restart. Rare on a head unit; bounded by installed packages; key = package (single user).
- Speech.switchVoice (Speech.kt:182) calls s.shutdown() on main; if the executor is inside s.setLanguage for the
  same instance, shutdown waits on TextToSpeech.mStartLock (AOSP runAction holds it during the binder call). Before
  the change setLanguage itself ran on main, so this is not worse.
- Alerts.languageChanged (Alerts.kt:133): ttsReady stays true while the re-check runs; a speak()/isSpeaking on main
  in that window waits on mStartLock. Before, the whole check ran on main. Not worse.
- AppsHero / AppsPanel labels empty ("") for a frame until appLabelOf loads (MediaScreen.kt:969). Cosmetic.

## Refuted (checked)
- rememberOsmMap (ui/MiniMap.kt:212): provider created on IO is safe — no Handler/Looper in osmdroid 6.1.20
  tileprovider (javap); Configuration.getInstance() is synchronized; setUpOsm has no load(); MapView.onDetach detaches
  the passed provider; cancellation mid-setup detaches it (withContext is prompt-cancelling and waits for the block);
  overlays added after onResume are fine (Polyline/TilesOverlay onResume no-op); dispose order unchanged; ClusterNav
  paths identical to setUpOsm.
- TTS executor: single thread FIFO keeps init check before languageChanged check; daemon + core timeout (no leak);
  onInit runs under mStartLock but only enqueues (no deadlock); Speech task checks `system !== s` under systemLock.
- Media polls: awaitShown (STARTED) resumes when shown again; split-screen keeps STARTED; takeIf on musicApp/mode is
  evaluated after the IO call (no stale chip). MediaSessions calls are thread-safe (no shared mutable caches).
- derivedStateOf uses (Battery/Transmission/ExtraCards/MiniMap) are remembered on the collectAsState State (stable),
  reads move to inner scopes / draw scope correctly; HudBar/Canvas read State in draw.
- Shortcut editor list (LazyColumn keyed by pkg) and MapAppChooser/AppsPanel only append → no wrong click target.
- AppIcons keys: "pkg@64" (appIconOf) vs "pkg/activity" (drawer) vs "pkg" (VideoScreen) — no collision.

## Remaining
- Fix 1 committed as 387ea9b (VideoDriving.freshForMs + collectLatest re-check + distinctUntilChanged, test
  app/src/test/java/kg/forester/sg/VideoDrivingTest.kt). Fix 2 committed as 75be476 (Voice.afterAppLookup).
- DONE: `:app:compileDebugKotlin :app:testDebugUnitTest` BUILD SUCCESSFUL, 1677 tests, 0 failures/errors
  (VideoDrivingTest 2/2). Review complete; nothing left open beyond the "plausible" list.

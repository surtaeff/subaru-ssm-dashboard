# logs2 state (worktree cpwt-logs2, branch wip/logs2, base beta20-int 24a88f4)

Scope (coordinator, round 4): the «not done» items of wip/logs plus the reviewer's PLAUSIBLE items with a safe fix
(docs/handoff/logs-review-state.md, «Plausible»).

| # | item | status | commit |
|---|---|---|---|
| 1 | 2GIS navigation hints (research, NavText/NavGuidance/NavFace/ClusterNav parsing, tests) | done; 2GIS format **unverified** | ec19d61 |
| 3 | tests: item 6 (BtAudio off main), item 14 (MemoryTrim levels) | done | 71b6e6c |
| 4a | CodeWatch: a fragile ROM's first look before the 8 s start-up window | done | d6c987e |
| 2 | StreamCare replay test against real A41009 log timings (+ StreamPlan, first TCU read before the stream) | done | 623968d |
| 4b | ModeScore: RomProbe side reads (and the dyno's short list) not counted | done | c4e7b50 |
| 4c | gpsWatchdog quiet during idle | done | 538d49f |
| 4d | SpeechPipeline q.put interrupt leak | done | bebad77 |
| 4e | muteSeenAt only on real mutes (MuteSeen) | done | 1312ff8 |

The split commits were staged from a fixed base so each one uses only what it and the earlier ones add (checked by a
symbol scan, not built one by one); Logs2FixesTest grows per item. Only the last tree was built and tested.

Last full run (on 1312ff8's tree): `:app:testDebugUnitTest` **2251 tests, 0 failed** (236 classes); `:app:assembleDebug`
green. New: NavTextTest 9, StreamReplayTest 8, Logs2FixesTest 11, MemoryTrimTest 3, BtAudioOffMainTest 3 (34).
I18N coverage 98.74 % (the new matching words are in i18n_allowlist.txt, block «wip/logs2»; no new UI strings, so
no en.tsv lines).

Build: `/private/tmp/claude-501/s/941442678238/tools/gbuild.sh /Users/aleksandrsurtaev/AndroidStudioProjects/cpwt-logs2 :app:testDebugUnitTest :app:assembleDebug`

## 1 — navigation hints, 2GIS

Evidence for 2GIS's guidance notification (ru.dublgis.dgismobile), no APK downloaded or decompiled:
- Web: no published sample of its notification texts. PebbleNTN (github.com/optio/PebbleNTN) lists 2GIS as «capture
  only» with no parse rules; GMapsParser (github.com/3v1n0/GMapsParser) covers Google Maps only; the habr article on
  2GIS's PiP/background guidance (habr.com/ru/articles/881446) shows no notification texts; 2GIS's own docs cover the
  dashboard AIDL (already used: DgisDashboard), not the notification.
- Owner's logs: two `nav hint: ru.dublgis.dgismobile no manoeuvre in it` (V88XSF67, beta19, Android 10, 20:01:56 and
  20:03:58) with an empty view list: a standard template, no digit in title/text, no custom layout. One «2GIS
  dashboard service not bound» (BK7Y68V2). No DgisDashboard JSON samples.
- Conclusion: 2GIS's notification most likely carries no manoeuvre; its turns come via DgisDashboard while a nav
  screen is open (unchanged). NavText reads the shapes navigators use (title/text as Google and Yandex, one line
  with «через», words in the title + distance in the text, big text or lines only) defensively; for 2GIS these shapes
  are unverified. A notification that gives nothing now logs its shape (`title(4) text(17) big(41#) style BigText 2
  actions category navigation`: field names, lengths, # for digits, never the words), so the next 2GIS log shows
  where its turn is, if anywhere.

Code: data/NavText.kt (new), data/NavFace.kt (soft turns, rings, finish words, side from the manoeuvre's head,
`etaOf` for the dashboard's fields, regexes internal), service/NavGuidance.kt (all extras, `shape`, NavHint.street,
the app's own name «2ГИС» never a distance), ui/ClusterNav.kt + ui/HomeWidgets.kt (an arrow from the words when the
hint has no icon; the dashboard distance through DistanceUnits.navText), ui/SceneNav.kt (`etaOf`).

## 2 — replay

StreamReplayTest replays (ms after the ECU init, read off the logs by scratchpad `replay_fixture.py`):
- B73CBUF9 2026-12-01 (MT, 2F04207406): beta19 policy reproduces the code look cutting the stream at 308.3 s;
  StreamCare on: no interruption to the drive's end (679.8 s). Drive one's «ecu sample gaps» windows (668-718 /60 s
  stream, 40-133 /60 s plain) → ModeScore prefers the stream for drive two; two silent restarts → STAYS, not OFF.
- Q5255HMQ 2026-12-17 (MT): the 8 s look's stop and the 308.3 s cut reproduced; none with StreamCare.
- Z259PJUQ 2026-12-03 (AT, 2F04207006): beta19's seven stops in 21 s (TCU every ~3.3 s, codes at 8.7 s) reproduced
  within 400 ms; StreamCare on: codes and the TCU before the stream starts, then one TCU read after ≥ 60 s.
- A source check that EcuService asks StreamPlan / CodeWatch at those points.

StreamPlan (service/StreamCare.kt) holds the loop's decisions; EcuService calls it. One behaviour change from the
reviewer's list: a fragile ECU's due TCU turn is read before the stream starts (`tcuBeforeStart`), not right after
its first frame.

## Risks

- 4a: a fragile ECU with codes at connect stays on plain requests until 8 s after the init (one more code read).
- 2: the TCU is read before the stream's start on fragile AT ROMs (one read while the line is quiet anyway).
- 1: NavText heuristics on unseen 2GIS shapes; Google/Yandex behaviour kept (tests).
- 4b: rounds of neither mode are left out of ModeScore (the dyno's short list too).
- 4e: a failed recovery followed by an init later than 60 s is not a mute (MuteMemory.CONFIRM_MS).

## Not done

- No emulator screenshots: the debug `navHint` extra sets the hint directly (bypasses NavText) and d2-scene already
  shot the nav face from words (shots-v2/d2-scene/05, 05b, 08). The parsing is covered by NavTextTest.
- Other reviewer «Plausible» items not in this round's list (StreamRestarts.silentCount before off(), IdlePolicy BT
  search, generic head unit auto-open, osmdroid tiles at RUNNING_CRITICAL, TraceRing merge, MusicOnStart wait).

# Link agent state (worktree cpwt-link, branch wip/link, base 1.0-beta19): DONE

## Goal (from the brief)
Fix the real-world link bugs of CarPulse:
1. CH340 SIGABRT
2. the A41009 mute loop
3. the ignition off taken for a mute
4. gentle connect on known SSM2 cars
5. ELM327 OBD-II for other makes
6. GPS/Wi-Fi retry spam
7. duplicate log uploads

Extras: a leftover ECU stream, CLEAR_FEATURE(ENDPOINT_HALT) in resetUsb, the SSM poll timing line.

## DONE (commits on wip/link, oldest first)
- f38b75b: USB, one PortReader per open port, released after the port's close (item 1).
- d063eb6: Log upload, a 302 counts as delivered, uid = 16 hex of SHA-256, Code.gs dedupe by uid (item 7).
- 047ec03: ELM327 OBD-II, ATZ, ATSP0, a 20 s search asked twice, firstAnswer() (item 5).
- da3753e: USB write timeouts, usbResetPlan with CLEAR_HALT before the bus reset (coordinator extra).
- 26727fa: GPS (GpsRetry) and Wi-Fi ELM327 (RetryPause) back off, log once (item 6).
- 9d29093: K-line link care (items 2, 3, 4, item 5's message, leftover stream, poll timing).
  - MuteLadder / recoverMute in place
  - UnitPower (ACC / screen)
  - StreamRestarts.forget, engineRanBefore
  - GentleConnect + the setting + kklLines per cable
  - SsmClient: whole-request reprobe, no limit learnt on a mute, a proven size or a partial answer
  - PollTiming, stopLeftoverStream

Backup of the tested pre-split state: branch `backup/link-wip-ee62dc1`; its tree equals 9d29093 apart from this file. It can be deleted.

## Verification
- `gbuild.sh <wt> :app:compileDebugKotlin :app:testDebugUnitTest`: 1696 tests, 0 failures, 0 skipped. After the split Gradle found every task up to date (identical inputs); `:app:testDebugUnitTest --rerun` forces a real re-execution.
- `node tools/log-upload/test.js`: 19/19.
- New tests:
  - LinkCareTest (15)
  - ElmObdOpenTest (4)
  - PortReaderTest (5)
  - LogUploadTest (+1 new, 1 changed)
  - tools/log-upload/test.js (+3)

## Owner actions
- Redeploy tools/log-upload/Code.gs (a new deployment version of the same web app). Without it the app still works, but duplicates are not skipped on the server.
- Field check on an A41009 (KKL/FTDI): the journal shows "ECU mute: … back in N ms" and no reconnect.
- Field check on a unit with ACC broadcasts: after the key goes off, «Зажигание выключено (по сигналу магнитолы): жду ЭБУ», with no line holds, DTR/RTS cycling or SSM1.

## Known risks
- Item 5 has no Toyota log; the fix comes from code review only.
- recoverMute keeps the state CONNECTED for up to about 10 s; the values freeze.
- A screen-off counts as key-off for 2 min at most.
- CLEAR_HALT may cost one packet (the host data toggle is not reset).
- A 302 whose GET fails is counted as sent, even if the 302 was not the receiver's own: a redirect to a login page followed by a network failure.

## Decisions
- Adaptive gap growth was rejected, with evidence: the per-request mute rate is the same at 2-8 ms and at 55 ms.
- Gentle mode keeps DTR/RTS fixed only after this cable has answered on its levels, so chip cables on upgraded installs still find theirs.
- The read-size learning is not gated on rpm: it already needs the shorter requests to answer.

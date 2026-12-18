# Link review state (worktree cpwt-link, branch wip/link, reviewing 7ae1bf9..b59fb1e)

Status: DONE. Commits 56970d6 (1-4), 1030a39 (5 + 8), abc9fa2 (6), f54de37 (7).
Build at f54de37: compileDebugKotlin + testDebugUnitTest BUILD SUCCESSFUL, 1702 tests, 0 failures/errors
(LinkCareTest 20, LogUploadTest 28); `node tools/log-upload/test.js` 20/20. 56970d6 (a strict subset of f54de37's code) was not
built on its own.
Owner action: redeploy tools/log-upload/Code.gs in Apps Script (fix 7 is server side).

## Confirmed and fixed
1. UnitPower: an ACC off (or screen off) never expired while the ECU kept answering. Only ACC on or an *init* answer
   cleared it. A unit that sends ACC off while driving made every later mute "the ignition": no ladder, the
   poll loop breaks, the session sends a quiet init every 5 s. An A41009 mute needs the line held low, so data was gone
   until ACC on. Fix: `UnitPower.ecuAnswered()` clears ACC off and screen off that are >= 2 s older than an answer, and
   onSnapshot calls it on every car sample (not the Link demo).
2. recoverMute could loop for ever. Its proof is a 1-address read; a poll that keeps failing went mute, "came back",
   failures = 0, again and again, with the values frozen and no reconnect (an ECU that takes the short read but
   refuses the whole list). Fix: a second mute with no poll answered since the last recovery
   (`recoveredAtCycle == cycle`) returns false, which means a reconnect as in beta19.
3. MuteLadder learnt from key-offs on units without ACC broadcasts: every step silent, so after two key-offs RESEND
   and INIT were dropped for that ROM for the run. Fix: `MuteLadder.episode()` counts only an episode that one step
   ended.
4. The line held low after an ACC off that came during the cheap steps. Fix: keyOff is checked again before LINE_LOW.
5. Gentle connect locked a known car's cable state for good. kklLines and usbKind are keyed by VID:PID only, so it
   also applied to a new cable on the same chip. Levels were never cycled and SSM1 never probed. A KKL cable on the same
   CH340/FTDI as an ELM327 was never asked ATI, so it never connected. Fix: `GentleConnect.holds(on, noEchoRounds)`. Gentle
   holds back levels, SSM1 and ATI only while the cable is heard on the line (fewer than 2 silent rounds in a row
   with no echo). `noEchoRounds` is reset when the ECU answers. A plain KKL known as one gets one reopen with the quick ATI per
   cable per run (`elmAskAgain`, auto adapter, own line only).
6. LogUpload: a GET after the 302 that answered 3xx (a sign-in redirect), or a 302 to another host, was "delivered". Fix:
   delivered only for a redirect to the receiver's own host or *.googleusercontent.com, and never on a GET 3xx.
8. A car marked as another make (CarKind.other: setting/VIN) never got the K-line OBD-II try on a KKL once a Subaru ROM was
   remembered (obdOk needed lastRomId empty). Fix: obdOk also when CarKind.other.
7. Code.gs hasUpload_ relied on Drive `title contains` (prefix of name terms; search index lags new files). Fix:
   list the folder (at most 20 files each) and look for the uid in the names. The test.js mock now throws on
   searchFiles.

## Checked, no bug (verified against code / library bytecode)
- PortReader: CommonUsbSerialPort.close() (3.8.1 bytecode) cancels mUsbRequest before closeInt and
  connection.close(). That wakes a reader parked in requestWait on any chip. read() checks mUsbRequest first (`Connection
  closed`). One reader per port; release() after close joins up to 500 ms. On a timeout the old thread can only be
  parked on the *old* connection's request (its own UsbRequest object), so it cannot double-queue the new one. The
  attach/failed handshake is volatile Dekker style (at worst onError is called twice). No lock is shared with the poll loop.
- USB reset plan: CLEAR_FEATURE(ENDPOINT_HALT) = bmRequestType 0x02, bRequest 1, wValue 0, wIndex endpoint
  address, as in the USB spec. The host toggle is not reset (documented: at most one packet). A bus reset happens only
  after write timeouts, as before.
- ELM327 open: ATZ 4 s then ATD fallback, echo handled by the ATE0 after it; drain() at every cmd; runs on the
  session coroutine (not UI). The second 20 s search only after UNABLE/ERROR/NO DATA; Subaru K-line ELM never gets
  there with a known ROM (obdOk needs lastRomId empty); CAN ELM pre-existing every-3-rounds OBD try.
- GPS/Wi-Fi backoff: capped at 30 min / 5 min, never stops, resets on fix / provider on / another network.
- SsmClient reprobe maths: 60 s, then doubling to 10 min max; `reprobe=false` for USB-guilty ROMs.

## Plausible, not fixed
- The second 20 s ELM327 protocol search (after UNABLE/ERROR/NO DATA) doubles the stall of an OBD try with the ignition off on
  a CAN ELM327 (pre-existing every-3-rounds OBD try for CAN on a Subaru). It is a coroutine, so the UI does not block and the
  poll does not hang. It is only slower to notice the ignition on.
- PortReader.of() puts the reader in the map before pump.start(); a start() exception would leave a dead entry. Not
  reachable in practice (a new Thread's start on a fresh object).
- Read-size learning no longer halves after a partial answer (lastMissAnswered) or for a size answered before. A cable
  that randomly loses bytes of long answers would not learn a smaller size. Evidence says the CH340 byte loss in the
  logs (DMHB8RKL: echo starts missing) was the two-reader bug PortReader fixes. Fix 2 above bounds the frozen loop.

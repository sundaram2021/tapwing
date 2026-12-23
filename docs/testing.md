# Verification and performance

Use an isolated test emulator. Do not run the device harness against a production account. Its activity starts with a cleared task. No test needs local secrets.

```sh
./gradlew assembleDebug testDebugUnitTest assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w io.github.sundaram2021.tapwing.test/io.github.sundaram2021.tapwing.DeviceChecks
```

The device harness should report `status=PASS`. It checks timer and alarm previews, canceling an approval by editing, and clearing a command. It measures 1,000 warmed command parses, compresses a synthetic high-entropy image under the small-frame budget and checks Android Keystore persistence and removal using a separate test key and record. The parser result excludes speech, drawing, startup, network and launching destination apps.

## Repeat a startup measurement

The PowerShell script measures Android's time to initial display on a test device that reports cold launch state. It closes Tapwing before every sample. Use a disposable emulator or a device without a live session. Install the build first and keep the device unlocked.

```powershell
./tools/Measure-Startup.ps1 -Serial emulator-5554 -Runs 5
```

For comparison, use the same hardware, renderer, Android image and network profile. Stop build jobs, record the guest load and keep the sample order. The script rejects launches that Android does not report as successful and cold. Inspect the `Tapwing.home` trace section for view construction and `Fully drawn` in the Android activity log after a first draw. System launch time also includes process startup, scheduling and rendering.

The device harness now also checks that the result panel is absent at launch. A debug-only editor sends a command-like text selection, opens the offline cleanup dialog and verifies that the corrected text returns only after confirmation. The editor is excluded from release builds.

## Emulator results for 0.1.0

These are local checks on an Android 14 x86_64 emulator with two virtual cores, 2,021,528 kB of RAM reported by Linux, and a 192 MiB app heap limit. Both runs used the debug build. The emulator raised its requested 1,536 MiB RAM allocation to 2,048 MiB. The test forces the low-memory encoding budget separately.

| Profile | Parser median | Parser p95 | Compressed test image | UI and Keystore checks |
| --- | ---: | ---: | ---: | --- |
| Wi-Fi and mobile data disabled | 0.263 ms | 1.324 ms | 19,837 bytes | Passed |
| UMTS, 384 kbps, 35–200 ms configured delay | 0.296 ms | 1.009 ms | 19,837 bytes | Passed |

The parser itself does no network I/O. These numbers illustrate local operation under load. They are not round-trip or end-to-end voice measurements. The host was also running Gradle, and the UMTS run was interrupted by an emulator pause. The separate JVM slow-link test streams fragments from a loopback server, stalls during an action and checks that cancellation closes the socket.

### Optimized preview

The R8-optimized APK signed with a local test key measured 268,874 bytes. It passed Android release lint, signature verification and installation. With Gradle stopped, five cold launches using `adb shell am force-stop io.github.sundaram2021.tapwing` followed by `adb shell am start -W -n io.github.sundaram2021.tapwing/.MainActivity` reported these Android TotalTime values in order.

| Run 1 | Run 2 | Run 3 | Run 4 | Run 5 | Median |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 18,909 ms | 11,579 ms | 12,556 ms | 11,597 ms | 16,417 ms | 12,556 ms |

Startup missed the speed goal in this environment. The guest's one-minute load average reached 20.93 on two virtual CPUs during these checks. Measure again on a physical low-end Android device before setting a launch-time expectation. Compare repeated cold and warm launches and collect a system trace to separate scheduling delays from application work.

After Android received `am send-trim-memory io.github.sundaram2021.tapwing RUNNING_CRITICAL`, a tap on **5 min timer** displayed the correct review screen. This simulates a memory-pressure notification. It does not emulate a smaller physical RAM allocation. Android reported 25,834 kB total PSS at the review screen. After Clear, tapping **Wi-Fi settings** dispatched the expected Android settings intent.

## Test matrix

| Test | Expectation |
| --- | --- |
| Airplane mode and no connected account | Typed timers and settings work. No sign-in or history required. |
| EDGE emulation, 3G and a metered hotspot | The UI accepts Stop. Requests do not silently retry or switch providers. Confirm upload size separately from latency. |
| Low-memory Android, or Android heap class at most 128 MiB | Cap the longer edge at 576 px and compressed JPEG at 24 KiB. The normal maximum is 1,024 px and 88 KiB. Base64 adds about a third to payload size. |
| Capture revoked, screen locked or notification Stop | Release the current projection and discard the in-memory capture buffer. A previously reviewed image is cleared separately. |
| Denied mic, notifications or projection | Keep typed commands and image selection available. |
| Ambiguous or unavailable app | No guessed launch. Let the user correct the app name. |
| Lost connection after a partial action, canceled request, repeated approval | No executable truncated reply. No stale or duplicate launch. |
| Expired or declined authorization | No paid fallback. Sign in again or return to local commands. |

## Provider validation before release

Use an eligible test account in a system browser. Verify cancellation, a fresh registration, the account-specific model list, a text request, an approved non-sensitive image, renewal, removal of the local connection and revocation. Compare the provider usage dashboard before and after a request. Never put credentials or full request bodies in bug reports.

Measure p50 and p95 for cold launch, first meaningful visual response, cancel-to-local-stop and verified task completion on real devices. Track peak memory with `adb shell dumpsys meminfo io.github.sundaram2021.tapwing`. A good parser result alone says nothing about cloud speed. On a 64 kbps uplink, a 24 KiB JPEG alone costs about four seconds after Base64, before round trips and inference. Prefer typed or local voice commands on slow links.

## Scope

This build uses discrete speech commands and reviewed screen frames. It does not continuously stream screen video, observe the entire phone unattended, simulate arbitrary taps or automate purchases. Android may restrict capture on sensitive screens. Automatic projection restart is intentionally unsupported.

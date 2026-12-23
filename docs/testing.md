# Verification and performance

Use an isolated test emulator. Do not run the device harness against a production account. Its activity starts with a cleared task. No test needs local secrets.

```sh
./gradlew assembleDebug testDebugUnitTest assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w io.github.sundaram2021.tapwing.test/io.github.sundaram2021.tapwing.DeviceChecks
```

The device harness should report `status=PASS`. It checks timer and alarm previews, canceling an approval by editing, and clearing a command. It measures 1,000 warmed command parses, compresses a synthetic high-entropy image under the small-frame budget and checks Android Keystore persistence and removal using a separate test key and record. The parser result excludes speech, drawing, startup, network and launching destination apps.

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

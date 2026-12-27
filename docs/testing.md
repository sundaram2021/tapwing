# Verification and performance

## 0.8.0 floating voice

CI verifies the signatures and hashes of two optimized APKs and launches them on Android 15 and 16 (API 35 and 36). The Float smoke test opens a separate application from the main screen and checks the picture-in-picture fallback. A separate Control fixture uses debug instrumentation with the real Accessibility service, operating system windows and an offline test package.

The phone test opts into ordinary apps through the setup dialog. It opens the emulator’s system Clock app from the minimized voice service and checks the selected Stopwatch tab and two cursor arrivals. It then excludes Clock, verifies that the next command stops before a click, and exercises a multi-step edit and voice grid in a separate test app. A disposable Delete button changes only a label. The test requires a mismatched approval to fail, a matching approval to work once and a replay to fail. Timing starts at a supplied final transcript. It excludes recognition, the physical microphone and network work.

The Live fixture exercises typed fields, scrolling, an actual Accessibility service and separate test activities. Speech callbacks are synthetic. It checks tap-to-pause, stale callbacks, spoken pause and stop, Go back, microphone rearming and background launch. The home-screen test accepts the listening disclosure and verifies the full activity becomes invisible outside picture-in-picture. It asks for the time and verifies the on-screen text, then sends one completed utterance to open Test Cinema and search for Golang tutorials. The separate test APK exposes Search after a delay, creates an editor on the first tap, counts real text changes and rejects duplicate submission. At least four cursor arrivals are required. The × must stop the service. No real Google, YouTube, microphone or ChatGPT session is used.

On a physical phone, try both editions. Check the floating icon after granting access, dragging, rotating, locking and returning from a call. Verify microphone privacy indicators on pause and stop. Confirm the text field and search button are still correct when the keyboard changes size. Test overlapping commands, silence, interruptions, loss of the offline speech pack and display permission revocation. Check results in the destination app. A successful Android launch request does not guarantee the target accepted it.

## Packaging

The Float APK uses the preview build type. Its manifest removes both Accessibility services. CI checks the compiled APK for those services, notification listener access and SMS reading or receiving permissions. CI also verifies that the full debug app still includes both services. Float must answer “18x7” locally, with no setup prompt or Calculator activation. Keep Play Protect on during real-device testing. Emulator installation does not test the security decision on a Play-enabled phone.

The full bundle in CI is unsigned. For Play testing, sign it with the publisher’s upload key, complete applicable [accessibility declarations](https://support.google.com/googleplay/android-developer/answer/10964491) and distribute through a Play testing track. Keep the upload key outside this repository.

The Android workflow verifies the preview signature and digest, installs the optimized, non-debuggable build side by side with the debug build, and sends a local help request through its visible controls. Instrumentation uses the **debug** build of the same revision. The separate test APK contains a disposable button and text field. Only the Actions emulator script changes system accessibility settings. Keep that script off personal devices.

- The cross-app fixture allows a synthetic app after observing a denied request. It shows numbers, requests a tap, confirms the tap and looks for the new button label. It checks a blocked label and revokes the app between selection and confirmation. It moves the bar, enters a draft, refuses replacement, scrolls to a new control and back, leaves the app and checks a late command after Stop.
- A separate instrumented timer intercepts Android intents to check that proposals require confirmation and that editing or stopping cancels approval. JVM tests cover expiry, single-use decisions, a different window or app, shifted targets, duplicate labels and unsupported commands.
- The keyboard fixture exercises first launch without an account or a microphone grant. The notification fixture injects speech callbacks and interruptions. No test records real audio or spends a ChatGPT allowance.
- The CI screenshots contain only emulator views with synthetic content. No screenshots are collected in normal use.

### Before calling a build stable

1. On a physical Android 12+ phone, verify the on-device English pack, readback, cold start, speech onset, overlapping voices, quick corrections and muted audio. Verify the system mic indicator after Pause, Stop, lock and process removal.
2. Test Switch Access and large text. Confirm the Stop target stays put during timeout and a late switch press cannot start a new listener.
3. Use a consenting eligible account. Check successful and declined OAuth, choosing a model, a streamed answer, plan metering, token renewal after restart and provider-side revocation. Confirm no screen labels or drafts leave the phone.
4. Test real allowed apps, permission dialogs, IME changes, scrolling, rotation, two similar buttons and foreground changes during confirmation. Repeat with another device manufacturer. Do not test in sensitive apps.
5. Use a stable private release signing key before distributing upgrades. The preview uses a temporary CI debug certificate, with debugging disabled.

## Test harness

Use an isolated test emulator. Do not run the device harness against a production account. Its activity starts with a cleared task. No test needs local secrets.

```sh
./gradlew assembleDebug testDebugUnitTest assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w io.github.sundaram2021.tapwing.test/io.github.sundaram2021.tapwing.DeviceChecks
```

Expect `status=PASS`. The harness checks that **Sign in with ChatGPT** is the only sign-in control, plus **Floating voice**, inline status, optional tools and intercepted Android handoffs.

- `typed_and_simulated_final=PASS` and `distinct_requests_once=PASS` check that submitted text and final callbacks dispatch once per request. Partial, duplicate and canceled results must not launch anything.
- `panel=PASS` checks synthetic layout states, including a model label and compact status and absence of screen sharing. It does not sign in, start screen capture or enter system picture-in-picture.
- `selection=PASS` requires API 29+. A debug-only editor sends command-like text through **Edit on device → Clean up spaces** and receives the replacement only after confirmation. Older versions skip this check.
- `keystore=PASS` checks persistence and removal with a separate test key and record. The harness also compresses a synthetic high-entropy image under the small-frame budget and times 1,000 warmed command parses. Parser timing excludes speech, drawing, startup, network and launching destination apps.

## Authorized changes

On a disposable emulator only, run the opt-in fixture after installing both APKs. It temporarily changes and restores media volume, creates a uniquely named local test calendar, checks ambiguous and stale moves, verifies the moved event and removes the fixture.

```sh
adb shell pm grant io.github.sundaram2021.tapwing android.permission.READ_CALENDAR
adb shell pm grant io.github.sundaram2021.tapwing android.permission.WRITE_CALENDAR
adb shell am instrument -w -e deviceChanges true io.github.sundaram2021.tapwing.test/io.github.sundaram2021.tapwing.DeviceChecks
adb shell pm revoke io.github.sundaram2021.tapwing android.permission.READ_CALENDAR
adb shell pm revoke io.github.sundaram2021.tapwing android.permission.WRITE_CALENDAR
```

Expect volume, calendar_move and status to pass. In split screen, open Sound settings and request “volume 30%”. Compare the media slider with the reported step.

## Keyboard-only setup

On a clean emulator with no saved setup, run the instrumentation command with `-e keyboardOnly true`. It sends Tab and Enter to choose Use offline and confirm Continue with all access off. It then injects a missing-language recognition error and checks that Speech setup opens by keyboard without restarting recognition. Separately verify a real Android 12+ recognizer, language settings and manual Retry on the target device.

Repeat with `-e keyboardOnly true -e missingPack true` to simulate a provider with no installed languages. Speak and Retry must return to Speech setup without a microphone grant or hands-free session. On Android 13+ also test a real provider: only an installed matching command locale should permit the mic prompt. Missing, pending, online-only, unknown or timed-out support must not start listening or download a model. Android 12 can check only the provider before recognition.

## Calculator and interruption fixtures

For fast sleep/wake or microphone revoke/regrant trials, record validation return, Calculator callback entry, inner guard, button dispatch, displayed formula, readback and recorder release separately. Callback entry is not a button click. The fixture injects a lost sample followed by restored access, or a recording AppOp change, including between the simulated display check and dispatch. Confirm no dispatch and no automatic restart. Repeat with OS events and a real Calculator before release.

From speech onset or a partial transcript through voice work and readback, Tapwing checks for loss independently of the main thread at a nominal 25 ms interval. It also watches microphone mute changes and, on Android 10+, silenced voice-recognition recording configurations. Neither scheduling nor event delivery has a hard deadline. A transition entirely between samples with callbacks missing or still pending can escape detection. Android also cannot retract an already dispatched accessibility action.

With runtime permission retained, briefly disable global microphone access after a partial transcript. Restore it, then deliver a delayed final or silence callback. Check for Pause, no validation or key dispatch and no new listener until explicit Resume. Repeat without a recording probe. Separately, four consecutive silence errors with less than one second of ready listening each should pause the session. A normal quiet turn resets this count; Stop must remain terminal.

Do not run `uiautomator dump` during an active Calculator test. In the Android 12 lab it temporarily unbound Tapwing’s accessibility service. Use instrumentation results or passive video for timing; inspect the result tree only after completion. Confirm the service is bound again before the next run.

For connected recovery, run the notification-only fixture with Calculator accessibility disabled. It simulates validation failures and checks that missing models, expired credentials, rejected models, usage limits and temporary errors never dispatch a local calculation. Only explicit offline mode may skip validation for Calculator entry. A new “locally” request never enters keys. The same fixture injects screen-off during validation and playback, then a late response after 100 ms. It does not verify physical microphone release.

Allow up to 10 seconds for the initial Calculator display and a separate 6 seconds for the entire verified key sequence. A live preview with DEL visible is not a final result. Interrupt during startup as well as between keys; no new key should be authorized after cancellation. Revoke after permit claim but before commit: expect no click. After the final atomic commit the platform call may start or return after cancellation; never infer dispatch time from acknowledgement.

Use a fresh, disposable Android SDK emulator without accounts or other accessibility services. Install both APKs as above. Use separate clean app data for each fixture.

- On the official API 26 default x86_64 image, start with an empty system Calculator. Run the instrumentation command above with `-e calculatorOnly true` after `-w`. After Tapwing gains focus, enable its Calculator service within ten seconds from another terminal using `adb shell settings put secure enabled_accessibility_services io.github.sundaram2021.tapwing/.CalculatorAccess` and `adb shell settings put secure accessibility_enabled 1`. This replaces the emulator's enabled services; discard the emulator afterward. Check status, typed_calculator_ms and the independent Calculator result (126). This tests typed input, not live speech.
- For interrupted input on a disposable Android 8 emulator only, grant RECORD_AUDIO, start with empty ExactCalculator and repeat the typed fixture setup with `-e calculatorOnly true -e recoverCalculator true`. Watch `adb logcat -v raw DraftFixture:I '*:S'`. With Calculator focused, on each “resolve N” send N Delete key events from outside Tapwing; on “seed” send 9, 4, plus. These simulate independent user edits, not real Switch Access. Expect correction at 1, terminal Stop at 18× with a new session for Clear, and unrelated 94+ all preserved through explicit local answers. After the last independent edit, only a fresh request should return verified 126. Separately check actual Switch Access and Voice Access with physical speech.
- For the missing-app control on a disposable offline emulator with neither supported Calculator enabled, repeat with `-e calculatorOnly true -e missingCalculator true`, granting RECORD_AUDIO and notifications before launch. Expect the same no-input guidance on typed Send and simulated connected speech, with zero validation calls. Do not disable apps on a personal device.
- Exactly one enabled launchable system Google or Android Calculator is required before validation. Package eligibility does not verify a layout. After launch, check every required key including equals before the first click. A later UI change or timeout can still leave partial or complete input. Never treat a preview as the final answer. Test the actual factory Google Calculator separately.
- On API 35 in airplane mode with Wi-Fi off, grant RECORD_AUDIO and POST_NOTIFICATIONS. Use `-e notificationOnly true`. Expect simulated_readback_interruptions, direct_stop_around_dispatch and notification_ready_stop to pass. The direct fixture injects Stop during support, synchronously during listener setup (a stress case, not a demonstrated user event), and after dispatch before readiness. Late ready, partial, final and error callbacks must leave the session stopped. This exercises synthetic speech callbacks and real notification actions, not physical audio.
- With the same grants and clean setup, use `-e switchTimeout true` for the 30-second hands-free timeout. The fixture focuses Stop four seconds before timeout, checks the listener and service have stopped, then sends an accessibility click seven seconds after timeout. Repeat with `-e droppedSelect true` as well to omit the Stop click and activate the “Listening ended. Dismiss” cue instead. The accessibility tree should offer only Stop and Dismiss as click targets, with no editable field until dismissal. Neither dismissal should start speech. A separate Speak selection should start one direct listener. In the standard direct bar, inspect the Android accessibility tree during the pending support check, before readiness and after readiness: only Stop and Mute should be actionable, with no editable field. Verify Stop via an accessibility click, then Mute on a fresh turn and Unmute through tools without another listener. These are app targets, not a count of switch presses or system controls.
- Repeat with real Switch Access scanning; the fixture uses synthetic speech and does not run a switch service. If delayed Select clears only the highlight, use Next to scan to “Listening ended. Dismiss”, select it, then scan to Speak and select it. Verify a fresh recorder start only after Speak. A highlight change alone does not establish click delivery.
- Leave that direct Speak turn silent. After the first ready callback it has a 30-second deadline, separate from the 8-second startup limit (6 seconds for cross-app hands-free). With `droppedSelect` the fixture also sends duplicate readiness and a partial at 20 seconds. Neither should extend the deadline. Verify the ended cue, no response to late callbacks and no restart until dismissal and deliberate Speak. Direct Speak takes one request; hands-free can rearm on ordinary recognizer silence, not on a stalled turn. The deadline schedules cancellation on the main thread, not a hard guarantee of hardware release time. Once Android accepts a start, a blocked provider may open its recorder before processing cancellation, even after Stop. Measure provider entry, recorder start, cancel and completed release separately. Neither idle UI nor a discarded callback establishes microphone shutdown.

## Check Minimize on Android 14

1. Allow picture-in-picture (PiP) for Tapwing in Android Settings. Open the main Settings page, then launch Tapwing with `adb shell am start -n io.github.sundaram2021.tapwing/.MainActivity` so Settings is behind it.
2. Open Tapwing. Tap **Minimize**. Check that Android pins a status window rather than showing the command editor.
3. Tap a visible Settings row outside the pinned window. Verify that Settings navigates to a different page and Tapwing stays pinned. This is the interaction confirmed on Android 14.
4. Tap the pinned window, choose **Stop**, then expand Tapwing. Check that the session stopped.
5. Disable PiP for Tapwing and repeat from its main window. Check that **Minimize** collapses the panel in place and tapping its title restores it. Re-enable PiP after the test.

## Repeat a startup measurement

The PowerShell script measures Android's time to initial display on a test device that reports cold launch state. It closes Tapwing before every sample. Use a disposable emulator or a device without a live session. Install the build first and keep the device unlocked.

```powershell
./tools/Measure-Startup.ps1 -Serial emulator-5554 -Runs 5
```

For comparison, use the same hardware, renderer, Android image and network profile. Stop build jobs, record the guest load and keep the sample order. The script rejects launches that Android does not report as successful and cold. Inspect the `Tapwing.home` trace section for view construction and `Fully drawn` in the Android activity log after a first draw. System launch time also includes process startup, scheduling and rendering.

## Historical 0.2.0 launch comparison

Both optimized APKs ran on the same Android 14 x86_64 test emulator with two CPU cores, 2 GiB configured RAM, 192 MiB heap limit, 720 × 1,480 display and host graphics. Gradle was stopped. The previous preview was tested first in each pair. All times below are cold launches reported by Android in milliseconds.

| Profile | Version | Samples in order | Median | Guest 1-minute load before → after | Total PSS after series |
| --- | --- | --- | ---: | --- | ---: |
| UMTS configured, system under load | 0.1.0 | 4,808 / 5,991 / 4,613 / 6,450 / 4,802 | 4,808 | 17.55 → 25.77 | 20,413 kB |
| UMTS configured, system under load | 0.2.0 | 5,369 / 15,164 / 9,461 / 18,655 / 9,443 | 9,461 | 27.42 → 29.81 | 19,552 kB |
| Airplane mode, Bluetooth off | 0.1.0 | 2,590 / 2,169 / 2,786 | 2,590 | 10.35 → 9.34 | 19,500 kB |
| Airplane mode, Bluetooth off | 0.2.0 | 1,830 / 2,047 / 1,863 | 1,863 | 10.70 → 9.41 | 19,570 kB |

The first pair encountered an Android Bluetooth service error, unresponsive phone services and a System UI dialog. The newer build was slower in that run. The repeat used a fresh install for each APK after enabling airplane mode and switching off Bluetooth on the isolated emulator. The median dropped 727 ms (28%) in the repeat. The 0.2.0 fully drawn times in that run were 1,830 / 2,230 / 1,907 ms. The sample is small and the order fixed. Do not infer a network effect, a general device speedup or cloud latency from these numbers. The historical run below used software graphics and is separate.

The 277,178-byte APK passed signature verification and installation. Its timer preview worked after the system dialog was dismissed. The Android Quick Settings tile opened Tapwing from the launcher. The 25 JVM tests include simulated recognition and speech completion, stale callbacks, spoken timer correction, silence, cancellation and text transformations. Live microphone, speaker, provider and physical low-end phone latency remain unverified.

On API 34 the offline device harness passed. The debug-only editor selected `open   Camera`, previewed `open Camera` and received the corrected string after a separate confirmation. The check also verified the deferred result panel, timer and alarm reviews, edit cancellation, encrypted test-record removal and a 19,837-byte JPEG. The warmed parser sample measured 0.178 ms median and 0.611 ms p95 over 1,000 iterations.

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

## Manual test matrix

| Test | Expectation |
| --- | --- |
| Airplane mode and no connected account | Typed timers and settings launch immediately without sign-in or a review card. |
| **Settings and help → Use offline commands only** | Appears only with a model selected. Clears the task without forgetting the connection or showing a provider picker. |
| Mute during listening, then unmute | Voice input stops. Typing stays available. Unmuting alone does not restart listening. |
| EDGE emulation, 3G and a metered hotspot | The UI accepts Stop. Requests do not silently retry. Confirm upload size separately from latency. |
| Low-memory Android, or Android heap class at most 128 MiB | Cap the longer edge at 576 px and compressed JPEG at 24 KiB. The normal maximum is 1,024 px and 88 KiB. Base64 adds about a third to payload size. |
| Denied mic or notifications | Keep typing available. |
| Ambiguous or unavailable app | No guessed launch. Let the user correct the app name. |
| Lost connection after a partial action, canceled request, repeated approval | No executable truncated reply. No stale or duplicate launch. |
| Expired or declined authorization | No paid fallback. Sign in again or return to local commands. |

## Hands-free validation before release

Test new and returning accounts. Decline hands-free, then enable foreground only and verify another app suspends recognition. Opt in to background separately and check notification Stop, lock, revocation, Pause/Resume and three consecutive commands. Missing offline language should offer Speech setup and typing without repeated prompts. Verify a disposable Calendar event cannot move by voice without separate voice-write consent, but a typed move succeeds with Calendar access. Even with voice writes enabled, lock, revoked access, ambiguous events, partial speech, shared text and model proposals must not write.

## ChatGPT validation before release

On an isolated Android 15 emulator with no account, airplane mode, hands-free paused and optional access off, run these in order. The first temporarily enables synthetic consent and revokes it via the setup dialog while muted. The second checks the persisted denial after process restart. Both must show the consent gate **before** offline handling, with different PIDs. No request should leave the device.

```sh
adb shell am instrument -w -e consentPhase revoke io.github.sundaram2021.tapwing.test/io.github.sundaram2021.tapwing.DeviceChecks
adb shell am instrument -w -e consentPhase restart io.github.sundaram2021.tapwing.test/io.github.sundaram2021.tapwing.DeviceChecks
```

On an isolated Android 15 emulator with an on-device recognizer, microphone permission, paused hands-free and optional access off, test an eight-second startup stall. This injects callbacks, temporarily changes and restores media volume, checks the remaining date step, and simulates revocation via the setup-required transition. No actual microphone input or OS permission revocation is tested.

```sh
adb shell am instrument -w -e volumeTimeout true io.github.sundaram2021.tapwing.test/io.github.sundaram2021.tapwing.DeviceChecks
```

ChatGPT is the only cloud provider. Test plain chat consent and a follow-up, then **Clear** and confirm the next cloud question has no previous exchange but retains the setup choice. Verify that each attachment needs separate approval and that canceling the prompt sends nothing.

Use an eligible test account in a system browser. Verify cancellation, a fresh registration, the account-specific model list, a text request, an approved non-sensitive image, renewal, removal of the local connection and revocation. Compare the provider usage dashboard before and after a request. Never put credentials or full request bodies in bug reports.

Measure p50 and p95 for cold launch, first meaningful visual response, cancel-to-local-stop and verified task completion on real devices. Track peak memory with `adb shell dumpsys meminfo io.github.sundaram2021.tapwing`. A good parser result alone says nothing about cloud speed. On a 64 kbps uplink, a 24 KiB JPEG alone costs about four seconds after Base64, before round trips and inference. Prefer typed or local voice commands on slow links.

## Physical Calculator release gate

Record phone, Android and Calculator versions. Follow the README setup with an eligible account, offline English recognition and local speech output. Repeat cold and warm voice requests. Verify the actual key sequence, displayed answer and audible readback. Record request-to-result and Stop-to-mic-release separately. Do not count typed or simulated runs.

Interrupt during cloud work, key entry, speech and rearming. Check notification Stop, lock, permission loss, changing apps and repeated identical requests. No extra keys, clicks outside Calculator or speech after Stop. Check Android's microphone indicator and audio diagnostics. Pause must leave the mic off. Return and activate Resume by switch or independent Android voice control without typing into the foreground app. Do not distribute as stable until these checks and upgrade signing pass.

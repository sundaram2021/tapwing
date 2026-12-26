# Tapwing

A voice-first Android assistant for local tasks and limited hands-free Calculator control. Kotlin and native Android views. No Tapwing account, application server, analytics SDK or cloud database.

**Android preview.** Local commands work without an account. ChatGPT is the only cloud provider. Sign-in and plan usage still need end-to-end verification with an eligible account.

## Try it

With JDK 17, Android SDK Platform 36 and Build Tools 35.0.0 installed, open this folder in Android Studio or run the wrapper.

```sh
./gradlew assembleDebug testDebugUnitTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Windows users can run `gradlew.bat`. The minimum Android version is 8.0 (API 26). Tapwing uses Android's on-device speech recognizer on Android 12+ when a suitable offline language is installed. On first launch, **Use offline** skips sign-in. Leave optional access unchecked for basic commands. In setup, use the arrow keys and Space to change choices, then Tab to Continue and Enter to confirm. **Speech setup** opens instructions for Android settings if speech support is missing. Installation and retry are manual; typing remains optional. The local grammar is English.

Enable hands-free in setup, tap the mic for a single request, or type in the same bottom field. Only final speech or a submitted message starts a task. The wing inside the field opens tools, including sign-in. Follow the moving pointer for guidance; it does not tap on your behalf.

Try **“Please tell me the time, then set a timer for five minutes.”** Tapwing handles clear authorized commands immediately. For **“Change the volume”**, answer the inline question with a percentage. **Stop** cancels pending work, not an already launched timer or committed change.

The offline planner understands up to six supported English steps. Use “then” between steps. Message bodies, search queries and event drafts stay literal; submit those separately. With a connected model, plain requests can also return a proposal for several independent Android handoffs. This is not general control over other apps.

| Say or type | Expected action |
| --- | --- |
| `Open Camera` or `Open Calculator` | Open a matching Android app |
| `Open Wi-Fi` or `Bluetooth settings` | Open the relevant settings page |
| `Timer 5 minutes` or `Alarm 7:30 am` | Hand off to Clock |
| `Maps coffee nearby` or `Search for train times` | Open a Maps or browser query |
| `Calendar Dentist` | Prepare a calendar title in the native editor |
| `When is Dentist on my calendar?` then `Move that to tomorrow` | Read one matching local event today; check identity again before moving |
| `Clean up this text then make it uppercase and make a bullet list` | Transform shared text into a draft, not a replacement |
| `Move Dentist to tomorrow` | Move one local event starting today; keep its time and duration |
| `Set media volume to 30%` | Set the device volume and check the result |
| `Dial 5551234` or `Text 5551234 On my way` | Open a dialer or message draft |

There is no routine Tapwing review. After an app launch, return within 30 seconds for any remaining steps. A new request replaces the pending steps. Check the destination app to confirm the action succeeded. Search and map results may require data. Tapwing requests no direct call or send permission.

**Direct changes** come only from typed commands or final speech, not a model, screen or shared text. Tapwing checks the device again and reads back the result. Use Android split screen to keep the destination visible beside Tapwing. Stop cannot undo an already submitted change.

**Voice Calendar writes** are off by default. Even with Calendar access and background listening, a spoken move needs this extra opt-in and an unlocked device. Android does not verify the speaker: nearby people or audio can issue commands. Leave this choice off to restrict moves to typing.

Calendar permission is optional and grants broad read/write access. For a move, Tapwing checks today's exact title locally, rechecks the event, calendar and times, and refuses ambiguous matches, synced calendars, all-day or overnight events, guests and repeats. Many phones have no local calendar; use the native calendar editor instead. Calendar data isn't added to chat.

## Session controls

- **Mute** stops listening and disables voice input. You can still type. Tap **Unmute** to enable the microphone again.
- **Stop** cancels the current request, pending approval and listening. It does not erase the task or sign you out.
- **Clear** removes the current input, result, attachment and chat context. **Quit Tapwing** clears the task and closes the window.

## Use another app while Tapwing is open

Tap **Minimize** in the main window. If your device supports picture-in-picture (PiP) and allows it for Tapwing, Android pins a small status window. You can use the other app outside that window. Minimize pauses voice input.

Tap the pinned window for Android's controls. Choose **Stop** to cancel the task, or expand Tapwing to type, read a reply or review an action. If PiP is unavailable or you opened Tapwing from a text selection, Minimize only collapses the panel. Tap its title (**Restore** when idle) to reopen it.

## Hands-free Calculator preview

1. Use an unlocked Android 12+ phone with offline English recognition, local TTS and a compatible system Calculator. Clear unfinished work yourself. Tapwing does not clear drafts.
2. To test the connected path, sign in first (below) and check a model is selected. Choose **Hands-free** in the wing menu. Enable voice, then separately allow listening in other apps. Select Calculator and, for connected requests, ChatGPT. Enable **Tapwing Calculator** in Android Accessibility and return to Tapwing. Start hands-free again if needed. Grant microphone and notification access. Android may restrict sideloaded accessibility tools.
3. Wait for **Listening** and say “Calculate eighteen times seven.” For connected testing try “Could you find the product of eighteen and seven?” When a model is selected and cloud access is enabled, Tapwing sends only the request, waits for a completed reply and checks the operands and operator locally before opening Calculator. No screen sharing. Verify the displayed result and spoken answer independently.
4. Say **Pause** to close the mic. Return to Tapwing and select **Resume** with an independent switch or Android voice control. Tapwing cannot hear Resume with its mic off. Say **Stop** or use the notification Stop to end the session. Notification Stop remains available while recognition rearms. Stop is not undo. If interrupted, check for a partial expression before asking again.

If Calculator has unfinished input, Tapwing never presses Delete, even if the text matches an interrupted request. To keep using Calculator, use Switch Access or Voice Access if available to finish the expression, or select Delete until blank **only if you want to discard it**. If Voice Access needs the mic, pause Tapwing first. Start listening deliberately after Stop, then ask again.

To keep the draft and get a separate answer instead, say or type **“Locally, three plus two.”** This single request uses neither Calculator nor ChatGPT. It reports “Local answer: 5. Not verified in Calculator.” It never changes your mode or retries a failed request.

Cross-app listening supports arithmetic, time and date only. Use typing or foreground-only voice for the broader planner above. Typed Calculator control requires Calculator access but not a mic. Two nonnegative integers up to three digits are supported, with +, −, × or exact division. Layouts vary: only a single system Google/Android Calculator with known IDs is eligible. An unknown result, changed window or timeout must not be treated as success. Nearby people can issue commands. This is **not** a stable release or general phone control.

## Use Tapwing from another app

- **Quick Settings** — In Tapwing settings choose **Add Quick Settings tile**. On Android 13+ this requests a system prompt. On older phones add Tapwing from the Quick Settings editor. The tile opens Tapwing after unlocking, without turning on the mic or capturing the screen.
- **Selected text** — Select up to 4,000 characters in a compatible editor and choose **Tapwing** from the selection menu. Tap **Edit on device** for spaces, case or a bullet list, or ask a connected ChatGPT model to rewrite it. A writable editor can receive the reviewed result after **Replace selection** and a second confirmation. Read-only selections and ordinary shares cannot write back. Editors decide which selection extensions they offer.
- **Share a result** — Use the share icon on a completed reply or text edit to choose a destination in Android. Only the displayed text is sent to the chooser. Reopening Tapwing from a new share never treats the text as a command.

## Connect ChatGPT

1. Open the wing in the bottom field and tap **Sign in with ChatGPT**. OpenAI hosts the browser page and controls the login methods for your ChatGPT account. Sign-in and permission to use your plan are separate. Tapwing uses your eligible plan or enabled credits, not a developer API key.
2. Return to Tapwing to check the result. A short foreground service keeps the local callback listener responsive while you switch apps. Stop cancels the attempt. If the browser hasn't responded within three minutes, retry in a fresh tab. After connection, choose a model from your account’s list. With ChatGPT enabled, missing or expired access blocks arithmetic until you reconnect or choose a model and submit a fresh request. Choose **Use offline commands only** in Settings to switch back deliberately. Tap its name to switch models or refresh the list. Recognized local commands still run through the on-device parser first.
3. Enable plain ChatGPT questions in optional access. This may include the last eligible plain exchange. Shared material requires approval each time.
4. To return to local commands without deleting the connection, choose **Settings and help → Use offline commands only** while a model is selected.

The integration follows OpenAI's [local client guide](https://developers.openai.com/siwc/token-sharing-open-source/sign-in). See [preview limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations) and [partner eligibility](https://developers.openai.com/siwc/quickstart) before distribution.

[Android Computer Control](https://developer.android.com/ai/computer-control) requires privileged access. Tapwing uses explicit intents and a separately enabled accessibility service for Calculator. Android grants broad window access; the service checks the active package and window before using Calculator nodes. It never injects coordinates or keystrokes. See [Play's automation rules](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en).

## Privacy

- Connection metadata and tokens persist encrypted with an Android Keystore key in no-backup storage. Choose **Settings and help → Forget ChatGPT connection** to remove them. Revocation in ChatGPT is separate.
- Tapwing keeps up to eight eligible plain chat exchanges in memory. A plain follow-up can include up to 320 characters of the previous question and 640 of its answer. Attachment requests do not include this context.
- Except for explicit poster exports and the share cache, Tapwing keeps task content in memory only. No task history or raw content logs. Voice input and read-aloud use on-device engines.
- OpenAI receives the selected questions and approved context directly. Requests set `store: false`. That flag is not a guarantee of zero provider retention. See [OpenAI API data controls](https://developers.openai.com/api/docs/guides/your-data).
- Third-party apps, browsers, OS services and keyboards have independent privacy policies. Do not share passcodes, financial screens or sensitive records.

## Engineering

The local path resolves submitted speech and typed Android commands before any cloud work. The account layer loads lazily. A generation counter invalidates canceled work. Streamed cloud replies and suggested actions never run directly. Only a new user command enters the local planner.

See [verification and performance](docs/testing.md) for repeatable checks and known limitations.

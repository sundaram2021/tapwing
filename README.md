# Tapwing

A voice-first Android assistant for multi-step tasks and help with a screen you choose to share. Kotlin and native Android views. No Tapwing account, application server, analytics SDK or cloud database.

**Android preview.** Local commands work without an account. ChatGPT is the only cloud provider. Sign-in and plan usage still need end-to-end verification with an eligible account.

## Try it

With JDK 17, Android SDK Platform 36 and Build Tools 35.0.0 installed, open this folder in Android Studio or run the wrapper.

```sh
./gradlew assembleDebug testDebugUnitTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Windows users can run `gradlew.bat`. The minimum Android version is 8.0 (API 26). Tapwing uses Android's on-device speech recognizer on Android 12+ when a suitable offline language is installed. Type commands on devices without offline recognition. The local grammar is English.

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
| `Make a poster for Jazz then make it bigger and make it yellow` | Edit a local poster without exporting it |
| `Clean up this text then make it uppercase and make a bullet list` | Transform shared text into a draft, not a replacement |
| `Move Dentist to tomorrow` | Move one local event starting today; keep its time and duration |
| `Set media volume to 30%` | Set the device volume and check the result |
| `Dial 5551234` or `Text 5551234 On my way` | Open a dialer or message draft |

There is no routine Tapwing review. After an app launch, return within 30 seconds for any remaining steps. A new request replaces the pending steps. Check the destination app to confirm the action succeeded. Search and map results may require data. Tapwing requests no direct call or send permission.

**Direct changes** come only from typed commands or final speech, not a model, screen or shared text. Tapwing checks the device again and reads back the result. Use Android split screen to keep the destination visible beside Tapwing. Stop cannot undo an already submitted change.

**Voice Calendar writes** are off by default. Even with Calendar access and background listening, a spoken move needs this extra opt-in and an unlocked device. Android does not verify the speaker: nearby people or audio can issue commands. Leave this choice off to restrict moves to typing.

Calendar permission is optional and grants broad read/write access. For a move, Tapwing checks today's exact title locally, rechecks the event, calendar and times, and refuses ambiguous matches, synced calendars, all-day or overnight events, guests and repeats. Many phones have no local calendar; use the native calendar editor instead. Calendar data isn't added to chat.

## Local poster and action pointer

Share selected chat text or a photo with Tapwing, then choose **Create a poster**, or type “make a poster for …”. Shared text is draft material, never a command. Tapwing looks for a title, date and location locally. For best results put **Title:** and **Location:** on their own lines and use **YYYY-MM-DD HH:mm**. Check the inferred year for dates without one. Edit everything before sharing.

- Choose one image in Android’s picker or keep the gradient. Tapwing center-crops to a portrait poster. It does not search your library or read notifications. Opening the editor stops screen capture and hands-free listening.
- Speak or type “make the title bigger”, “and yellow”, “where do I change the font?” or “undo” (last style change). The pointer distinguishes guidance from applied edits. A pointer alone does not prove success. For volume and event moves, look for the separate verification result.
- “Add this to my calendar and draft a reply” prepares a caption and leaves Calendar ready for review. Open **Calendar** to check a one-hour draft in the phone’s time zone. Android handles saving. Return to edit the reply, then **Take over** to choose a destination. Check the recipient, attachment and caption yourself. Apps can drop captions, and Tapwing can’t verify saving or sending.
- Save exports a 1080 × 1440 JPEG to a location you choose, not an editable draft. Share the original note again after an update or process restart. Shared notes stay in memory; editor fields can survive rotation but are not saved as a project.
- Sharing grants temporary read access to a JPEG in private cache; cached copies older than a day are removed on the next share. The editor itself works offline and does not send anything to ChatGPT. Stop closes it and discards unsaved edits; it cannot recall a handoff.

## Session controls

- **Mute** stops listening and disables voice input. You can still type. Tap **Unmute** to enable the microphone again.
- **Stop** cancels the current request, pending approval and screen capture. It does not erase the task or sign you out.
- **Clear** removes the current input, result, attachment and chat context. **Quit Tapwing** clears the task and closes the window.

## Use another app while Tapwing is open

Tap **Minimize** in the main window. If your device supports picture-in-picture (PiP) and allows it for Tapwing, Android pins a small status window. You can use the other app outside that window. Minimize pauses voice input; it does not start screen sharing.

Tap the pinned window for Android's controls. Choose **Stop** to cancel the task, or expand Tapwing to type, read a reply or review an action. If PiP is unavailable or you opened Tapwing from a text selection, Minimize only collapses the panel. Tap its title (**Restore** when idle) to reopen it.

## Hands-free mode

Use **Hands-free** in the wing menu. New and returning signed-in users are offered setup. Hands-free and cross-app listening require separate opt-ins. Calendar, local screen sharing and plain ChatGPT requests are independent, optional choices. Use **Settings and help → Set up optional access** for typing without continuous speech. Android may still request permissions. Screen sharing requires fresh system consent for each new session, not each command.

- Install an offline speech language and voice on Android 12+. After setup the bar shows readiness when the recognizer is ready. Final utterances, never partial results, run the same local planner as typing. The mic pauses during spoken feedback. Repeated silence backs off and eventually pauses; for a missing language, choose **Speech setup → Settings**, install the offline language, return and retry. Typing still works.
- Use **Pause** and **Resume**, or say “stop” or tap **Stop**. Without background consent the mic pauses outside Tapwing. With consent, including switches through Home and Recents, a microphone foreground service maintains a notification with Stop. The session requires microphone and notification access, an unlocked interactive device and the original Activity. Android activity launches and cloud requests require returning to Tapwing. No wake word, synthetic touch or background app launch.
- Screen sharing never authorizes the microphone. Access changes can interrupt work. Restore access in setup and repeat the request; Tapwing does not replay it. Android or the receiving app controls saving drafts, sending and other destination prompts.

## Use Tapwing from another app

- **Quick Settings** — In Tapwing settings choose **Add Quick Settings tile**. On Android 13+ this requests a system prompt. On older phones add Tapwing from the Quick Settings editor. The tile opens Tapwing after unlocking, without turning on the mic or capturing the screen.
- **Selected text** — Select up to 4,000 characters in a compatible editor and choose **Tapwing** from the selection menu. Tap **Edit on device** for spaces, case or a bullet list, or ask a connected ChatGPT model to rewrite it. A writable editor can receive the reviewed result after **Replace selection** and a second confirmation. Read-only selections and ordinary shares cannot write back. Editors decide which selection extensions they offer.
- **Share a result** — Use the share icon on a completed reply or text edit to choose a destination in Android. Only the displayed text is sent to the chooser. Reopening Tapwing from a new share never treats the text as a command.

## Screen guidance

1. Choose **Share screen → Choose screen**. Allow notifications for the Stop control and approve Android's capture prompt. Prefer a single app when available. If notifications are disabled, use **Add image** instead.
2. **Minimize** for a local PiP preview while using the other app. Tap the pinned window for controls. **Pause** detaches the capture surface and discards frames. **Resume** uses the remaining time. **Stop**, lock, Android revocation or the one-minute timeout ends viewing. Protected surfaces, including Tapwing itself, can appear black.
3. Choose **Review frame** in PiP before expanding, or tap the notification to return. Inspect the still; capture continues separately. Ask a question with a connected ChatGPT model and approve sending that one image. No video or automatic uploads. Use **Clear** to end viewing and discard the task.
4. Ask where to tap. A valid suggestion draws an arrow and callout on the reviewed still only. A changed local preview clears the cue. Tap the still to enlarge it. Verify guidance yourself. Tapwing never taps the indicated spot.
5. Android's Share menu can pass an image or text for review. Tap a shared text snippet to read the full selection before sending. Shared material alone never starts an action.

## Connect ChatGPT

1. Open the wing in the bottom field and tap **Sign in with ChatGPT**. OpenAI hosts the browser page and controls the login methods for your ChatGPT account. Sign-in and permission to use your plan are separate. Tapwing uses your eligible plan or enabled credits, not a developer API key.
2. Return to Tapwing to check the result. A short foreground service keeps the local callback listener responsive while you switch apps. Stop cancels the attempt. If the browser hasn't responded within three minutes, retry in a fresh tab. After connection, Tapwing selects the first model in your account's list. Tap its name to switch models or refresh the list. Recognized local commands still run through the on-device parser first.
3. Enable plain ChatGPT questions in optional access. This may include the last eligible plain exchange. An image or shared text requires approval each time.
4. To return to local commands without deleting the connection, choose **Settings and help → Use offline commands only** while a model is selected.

The integration follows OpenAI's [local client guide](https://developers.openai.com/siwc/token-sharing-open-source/sign-in). See [preview limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations) and [partner eligibility](https://developers.openai.com/siwc/quickstart) before distribution.

[Android Computer Control](https://developer.android.com/ai/computer-control) requires privileged access. The app uses explicit intents, with no accessibility service, synthetic touches, phone rooting or overlay privileges. See [Play's automation rules](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en).

## Privacy

- Connection metadata and tokens persist encrypted with an Android Keystore key in no-backup storage. Choose **Settings and help → Forget ChatGPT connection** to remove them. Revocation in ChatGPT is separate.
- Tapwing keeps up to eight eligible plain chat exchanges in memory. A plain follow-up can include up to 320 characters of the previous question and 640 of its answer. Attachment requests do not include this context.
- Except for explicit poster exports and the share cache above, Tapwing keeps task content in memory only. No task history or raw content logs. Voice input and read-aloud use on-device engines.
- OpenAI receives the selected questions and approved context directly. Requests set `store: false`. That flag is not a guarantee of zero provider retention. See [OpenAI API data controls](https://developers.openai.com/api/docs/guides/your-data).
- Third-party apps, browsers, OS services and keyboards have independent privacy policies. Do not share passcodes, financial screens or sensitive records.

## Engineering

The local path resolves submitted speech and typed Android commands before any cloud work. The account layer loads lazily. Screen capture keeps one latest preview, discards superseded frames and bounds JPEG size before encoding for transport. A generation counter invalidates canceled work. Streamed cloud replies and suggested actions never run directly. Only a new user command enters the local planner.

See [verification and performance](docs/testing.md) for repeatable checks and known limitations.

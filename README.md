# Tapwing

[![Android checks](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml/badge.svg)](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml)

Tapwing is an Android voice control tool for people with limited hand mobility. A draggable microphone stays above the current app. Give it an app name and a visible control to operate. A cursor shows the target before Tapwing acts. Tap the mic to pause or resume. Tap × or say **Stop** to finish.

**0.8.0 is a test candidate.** Hands-free mode needs Android 12 or later with on-device recognition. Typed commands work on Android 8 or later. Tapwing is an independent app. It uses Android for local phone control and ChatGPT for questions.

## Installing the full app

Use the publisher’s Google Play internal testing link with a tester account when available. Keep Play Protect on. Google may [block an internet download](https://developers.google.com/android/play-protect/warning-dev-guidance) because Phone control uses Accessibility. Another APK link can trigger the same decision. The [release instructions](docs/play-internal.md) explain signing, tester access and checks before distribution.

## Start floating voice

1. Open **Phone control**. Optionally use **Exclude apps** for anything private. Choose **Allow ordinary apps** once. This covers installed and future ordinary launcher apps. Old selections remain limited until you opt in.
2. Enable **Tapwing Phone control** in Android Accessibility. Return to Tapwing, tap **Floating voice**, review the listening disclosure and grant microphone and notification access. Once recognition is ready, the main screen moves into the background.
3. Say **“Open”** followed by the name shown on the app icon. Say **“Tap”** followed by a visible label. You can combine steps such as **“Open Clock then tap Stopwatch”**. The app must provide usable Android controls. Tapwing stops when it cannot identify a target.
4. To change access, go back to **Phone control**. Changing exclusions ends the active session. **Turn off** removes the local grant. You can also disable the service in Android Accessibility.

Listening resumes between commands. Android recognition can have short gaps. Anyone nearby can give commands. Locking the phone or losing access ends the session. Avoid private screens. App and label checks cannot identify every sensitive action. Stop prevents later steps but cannot undo one already delivered to Android.

## Voice and replies

Use **Settings → Voice and replies** to choose English, Hindi or Hinglish. Install the appropriate on-device language packs. Hinglish requests automatic language switching on Android 14+ where available. Recognition depends on the provider. Hindi and Hinglish cover common commands, including “Clock kholo”, “Maps pe cafes search karo”, “पीछे जाओ” and “नीचे जाओ”.

Connect ChatGPT, select a model and enable plan usage for questions. Say **“Ask ChatGPT why the sky is blue”**. The response appears above the current app. Say **“Read that”** for offline readback, or enable **Read answers aloud**. **Clear answer** removes the note and previous voice conversation. Sending ordinary spoken questions without the “Ask ChatGPT” prefix requires separate opt-in.

## What to say

| Request | What happens |
| --- | --- |
| “Open Photos then tap Albums” | Launch the exact installed app, wait for its window, then locate the named control. |
| “Tap Journal then scroll down” | Use up to five steps in a single app. A later step waits for an observable change. |
| “Long press Favorites” | Use Android’s long-click action if the target exposes it. |
| “Scroll right”, “Swipe up” | Move in one supported region. Swiping up scrolls down. |
| “Show numbers”, “Tap two” | Number up to 20 controls for 30 seconds. Say “Confirm tap” if asked. |
| “Show grid”, “Grid five”, “Tap two” | Narrow the controls to the middle cell of a 3×3 grid, then pick a numbered target. Empty cells never trigger blind taps. |
| “Point to Search”, “Read controls” | Highlight a unique control or read available labels. |
| “Search here for Dune”, “Search in Maps for cafes” | Find a search field in the active or named app. Submit only through an identifiable search action. |
| “Type see you soon” | Fill an empty focused text field. Dictated text ends the sequence, including words like “then tap Send”. |
| “Tap Send”, then “Confirm send” | Review the active screen. Speak the exact requested approval within 15 seconds. The approval can be used once. |
| “Go home”, “Go back”, “Recent apps” | Use Android navigation. |
| “Move bar” | Move the mic to the other end of the screen. |

Supported labels such as Send, Call, Post, Share, Save and Delete need a separate approval in floating voice. Review the recipient, contents and action in the destination app. A different app, changed layout, changed draft, wrong approval, pause or timeout cancels the request. A UI click alone cannot prove delivery to another person. Tapwing stops on recognized credential, payment and other protected screens. Individual apps can hide or mislabel controls. Some commands will need manual interaction.

### In Tapwing

- Choose **Floating voice** to keep listening across requests. After setup, the mic shortcut returns to this mode. Use the bottom bar for typed commands. Open **Settings → Hands-free setup** to change where listening is allowed.
- With Switch Access, a single microphone request keeps **Mute** and **Stop** together. If a selection arrives late, Stop stays in place. Choose **Dismiss** to get the normal controls back. Dismiss and Unmute leave the microphone off.
- Try “Tell me the time then set a timer for five minutes”. Up to six local steps are supported. Return within 30 seconds of a handoff to continue. A new request cancels remaining steps.
- Ask for a new volume, or try “When is Lunch on my calendar?” followed by “Move that to tomorrow”. Calendar moves require a single matching local event today. Voice writes require a separate opt-in.
- Share a still image or selected text from Android. Review the item before sending it to ChatGPT. A point on an image is guidance only. Writable selections require a second confirmation before replacement.
- For arithmetic, use “Locally, eighteen times seven” or enable the separate **Tapwing Calculator** service to enter an expression in a compatible system Calculator. Unfinished input is preserved. Connected Calculator requests require an exact match between the local expression and the model response.
- Add the Quick Settings tile for quick access. It opens Tapwing without starting a recording.

## ChatGPT and privacy

ChatGPT is the only sign-in provider. Tapwing has no backend, account database, analytics SDK or API key field. [OpenAI’s open-source sign-in flow](https://developers.openai.com/siwc/token-sharing-open-source) uses the system browser, PKCE, an installation ID and a local callback. Sign-in and permission to use your plan are separate. Select an available model and allow plan usage. Eligible AI requests use your allowance or credits. Manage usage and revoke access in ChatGPT settings.

- Credentials are encrypted using Android Keystore and stored in the app’s no-backup directory. Settings and app exclusions stay on the phone. **Forget ChatGPT connection** removes local credentials and resets preferences.
- Speech recognition and screen inspection run locally. Voice questions can be sent as described above. Search terms go to the app you use. Accessibility grants broad access. The service inspects app controls only on request during an active session. Disable it in Android Accessibility to remove the system grant.
- Questions, one bounded previous exchange when relevant, and explicitly approved attachments go directly to OpenAI. Requests use streaming with `store: false`. This does not guarantee zero provider retention. [API data controls](https://developers.openai.com/api/docs/guides/your-data)
- Model proposals are limited to supported Android handoffs. Review each step and choose **Run suggestion** or say “Run suggestion” within 30 seconds. Shared material and partial replies cannot trigger actions. Android phone control uses local commands because the [plan integration](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations) excludes native computer use.
- Task context lives in memory. Explicit exports, temporary share files and third-party apps have their own storage behavior. Avoid banking, login and payment screens.

## Build and verify

Use JDK 17, Android SDK 36 and Build Tools 35.0.0.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assemblePreview assembleControl
adb install -r app/build/outputs/apk/control/app-control.apk
```

Windows users can use `gradlew.bat`. The Float preview uses a separate app ID, release shrinking and a temporary development signature. Build the full bundle with `./gradlew bundleRelease`. Use a stable upload key for Play distribution. Keep signing keys private.

The [test guide](docs/testing.md) covers JVM regressions, emulator fixtures and manual release checks. Live ChatGPT authorization, real speech, switch access, physical microphone shutdown and device compatibility need verification before a stable release.

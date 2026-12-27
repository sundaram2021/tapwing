# Tapwing

[![Android checks](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml/badge.svg)](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml)

Tapwing helps people with limited hand mobility use an Android phone by voice. Open an app, ask what controls are available, point to a button, tap it or dictate into an empty field. Use the floating voice bar to pause or stop without returning to Tapwing.

**Android test preview.** Typed commands require Android 8 or later. Hands-free mode needs Android 12 or later, an installed on-device English speech recognizer and offline text-to-speech. Device support varies. Tapwing is independent of OpenAI. It does not run the desktop Skydive engine.

## Choose a build

| Build | How to test | What it supports |
| --- | --- | --- |
| **Tapwing Mini 0.5.0** | Download the signed APK in the `Tapwing-preview` artifact of a green [Android run](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml). | ChatGPT, speech, local arithmetic, opening apps from Tapwing, timers, drafts and optional calendar access. No Accessibility service, screen reading, or tapping and typing in other apps. |
| **Tapwing with Phone control** | Use Google Play testing after signing the full app bundle, completing the relevant declarations and enrolling testers. | Includes phone navigation and control, screen labels and Calculator integration. |

Keep Play Protect enabled. Google [explains why downloaded apps that declare Accessibility services can be blocked](https://developers.google.com/android/play-protect/warning-dev-guidance). The Mini edition removes both services. The CI bundle is unsigned and requires a developer upload key and Play Console setup. It cannot be installed as an APK.

### Try the mini window

1. Download and extract the **Tapwing-preview** ZIP. Install **app-preview.apk**. Mini installs alongside Voice 0.4.1, so your existing installation stays intact. Sign in separately in Mini if you use ChatGPT.
2. Say or type “Go to Google and search for Jaipur trains”, “Open Clock” or “Maps Delhi”. The pointer enters the query in Tapwing’s own field and activates the launch button. The destination app handles the request. Tapwing cannot verify its result.
3. On phones with picture-in-picture enabled, drag the small window to move it. Tap it for Android’s expand and Stop controls. Stop cancels Tapwing activity and listening. It cannot undo a request already sent to another app.
4. In Settings, choose **Pointer and mini window** for two instant modes with or without the window. Reduced motion and touch exploration skip the pointer. With picture-in-picture disabled, commands still open normally.

In **Tapwing Mini**, open **Hands-free** and choose **Not now** when asked about listening in other apps to keep listening inside Tapwing. Try “Open Camera”, “18 times 7” or “Set a timer for five minutes”. If you enable background listening, the notification provides Stop. While another app is open, you can ask for the time, date, arithmetic or ChatGPT.

A previous preview installed with a different test key cannot be updated in place. Preserve any existing app data before changing installations.

## Set up the full Phone control build

1. Install the full Tapwing build from the Play test track when available. These Phone control steps require the full build.
2. Choose **Use offline** for local commands or **Sign in with ChatGPT** for AI assistance. Try typing “Tell me the time” before enabling the microphone.
3. Open **Phone control** and choose a non-sensitive app to practice with. Save your choice. Enable **Tapwing Phone control** in Android Accessibility and return. Android may restrict accessibility for sideloaded apps.
4. Choose **Hands-free**, allow listening in other apps, and grant microphone and notification access. Keep media volume audible for spoken feedback. Other permissions are optional.
5. Wait for **Listening**. Say “Open Clock”, then “Show numbers” if you selected Clock. Try “Tap two” followed by “Confirm tap”. Use the number shown on your own screen. Say “Move bar” or tap its label to move it between the top and bottom edges.

Initial Android permissions require a deliberate choice. A helper or Switch Access can assist with setup. Speech recognition cannot identify who is speaking. Anyone nearby may give commands. Test in a quiet place with a non-sensitive app.

## What to say

| Request | What happens |
| --- | --- |
| “Go home”, “Go back”, “Recent apps” | Navigate without touching the display. |
| “Show notifications”, “Quick settings” | Open the system panel. |
| “Show numbers”, “Read controls”, “Hide numbers” | Mark up to 20 eligible controls or hear the first six labels. Numbers expire after 30 seconds. |
| “Move bar” | Move the voice bar out of the way without touching the screen. |
| “Point to Search” | Move the pointer to a unique control without activating it. |
| “Tap Search” or “Tap two” | Review the target. Say “Confirm tap” within 15 seconds to activate it. |
| “Type see you soon” | In one focused, empty field, say “Confirm typing” to enter text. Tapwing leaves existing drafts alone. |
| “Scroll down”, “Scroll up” | Scroll one supported region in an allowed app. |
| “Open Google and search for Delhi trains” | Open one Google results page. Extra words in the search stay in the query. |
| “Open Camera”, “Timer five minutes”, “Maps Delhi” | Hand the request to Android. Check the result in the destination app. |
| “Text 5551234 On my way” | Open a message draft. Tapwing has no direct SMS or calling permission. |
| “Ask ChatGPT how to add a clock widget” | During cross-app listening, send this question to the connected model. No screen labels are attached. |
| “Pause” or “Stop” | Close the mic or end the session. Resume requires a separate action because the mic is off. Stop cannot undo an action already delivered to Android. |

Phone navigation and cross-app handoffs require Phone control. Numbering, scrolling, tapping and typing also require an app on your local allowed list. Android must expose accessible controls. Tapwing rejects ambiguous matches and unsupported layouts. A changed window, changed visible controls or expired confirmation prevents the action. Review labels yourself. Filters cannot identify every sensitive button or detect a change that occurs after the final check.

### In Tapwing

- Tap the microphone for one request, type in the bottom bar, or enable continuous speech. Open **Settings → Hands-free setup** to change where listening is allowed.
- With Switch Access, a single microphone request keeps **Mute** and **Stop** together. If a selection arrives late, Stop stays in place. Choose **Dismiss** to get the normal controls back. Dismiss and Unmute leave the microphone off.
- Try “Tell me the time then set a timer for five minutes”. Up to six local steps are supported. Return within 30 seconds of a handoff to continue. A new request cancels remaining steps.
- Ask for a new volume, or try “When is Lunch on my calendar?” followed by “Move that to tomorrow”. Calendar moves require a single matching local event today. Voice writes require a separate opt-in.
- Share a still image or selected text from Android. Review the item before sending it to ChatGPT. A point on an image is guidance only. Writable selections require a second confirmation before replacement.
- For arithmetic, use “Locally, eighteen times seven” or enable the separate **Tapwing Calculator** service to enter an expression in a compatible system Calculator. Unfinished input is preserved. Connected Calculator requests require an exact match between the local expression and the model response.
- Add the Quick Settings tile for quick access. It opens Tapwing without starting a recording.

## ChatGPT and privacy

ChatGPT is the only sign-in provider. Tapwing has no backend, account database, analytics SDK or API key field. [OpenAI’s open-source sign-in flow](https://developers.openai.com/siwc/token-sharing-open-source) uses the system browser, PKCE, an installation ID and a local callback. Sign-in and permission to use your plan are separate. Select an available model and allow plan usage. Eligible AI requests use your allowance or credits. Manage usage and revoke access in ChatGPT settings.

- Credentials are encrypted using Android Keystore and stored in the app’s no-backup directory. Settings and your chosen app list stay on the phone. **Forget ChatGPT connection** removes local credentials and resets preferences.
- Local speech, navigation, control labels and field contents stay on the phone. Accessibility grants broad access. The service inspects app controls only on request during an active session. Disable it in Android Accessibility to remove the system grant.
- Questions, one bounded previous exchange when relevant, and explicitly approved attachments go directly to OpenAI. Requests use streaming with `store: false`. This does not guarantee zero provider retention. [API data controls](https://developers.openai.com/api/docs/guides/your-data)
- Model proposals are limited to supported Android handoffs. Review each step and choose **Run suggestion** or say “Run suggestion” within 30 seconds. Shared material and partial replies cannot trigger actions. Android phone control uses local commands because the [plan integration](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations) excludes native computer use.
- Task context lives in memory. Explicit exports, temporary share files and third-party apps have their own storage behavior. Avoid banking, login and payment screens.

## Build and verify

Use JDK 17, Android SDK 36 and Build Tools 35.0.0.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assemblePreview
adb install -r app/build/outputs/apk/preview/app-preview.apk
```

Windows users can use `gradlew.bat`. The Voice preview uses a separate app ID, release shrinking and a temporary development signature. Build the full bundle with `./gradlew bundleRelease`. Use a stable upload key for Play distribution. Keep signing keys private.

The [test guide](docs/testing.md) covers JVM regressions, emulator fixtures and manual release checks. Live ChatGPT authorization, real speech, switch access, physical microphone shutdown and device compatibility need verification before a stable release.

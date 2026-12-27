# Tapwing

[![Android checks](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml/badge.svg)](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml)

Tapwing helps people with limited hand mobility use an Android phone by voice. Open an app, ask what controls are available, point to a button, tap it or dictate into an empty field. Drag the floating microphone out of the way. Tap it for voice controls, say “Pause” to close the mic or “Stop” to end the session.

**Android test preview.** Typed commands require Android 8 or later. Hands-free mode needs Android 12 or later, an installed on-device English speech recognizer and offline text-to-speech. Device support varies. Tapwing is independent of OpenAI. It does not run the desktop Skydive engine.

## Test 0.6.0

Download an artifact from a passing [Android run](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml) and extract its ZIP. The two packages install separately from Mini. Each has independent permissions and ChatGPT sign-in.

| Edition | Artifact | Use it for |
| --- | --- | --- |
| **Tapwing Control** | `Tapwing-Control` → `app-control.apk` | Floating voice, app launches, Google searches, navigation and a cursor that taps, scrolls and types in approved apps. Requires Android Accessibility for phone control. |
| **Tapwing Float** | `Tapwing-preview` → `app-preview.apk` | Floating voice, opening apps and Google or Maps searches. Optional **Display over other apps** draws the mic and launch field. Float cannot inspect or operate a third-party screen. |

Keep Play Protect enabled. Android may [block downloaded apps that request Accessibility](https://developers.google.com/android/play-protect/warning-dev-guidance). If Control is blocked, try Float for voice features. Full testing on that device needs a trusted distribution path such as Google Play internal testing. The publisher needs to sign the full bundle and complete the required declarations. The CI bundle is unsigned. Never install a signing key from a public repository.

## Start floating voice

1. Choose **Floating voice**. In Control, pick a non-sensitive app such as Clock and save. Enable **Tapwing Phone control** in Android Accessibility if Android permits it. In Float, grant **Display over other apps** if you want the mic above other apps.
2. Return to Tapwing and choose **Floating voice** again. Allow listening across apps, microphone access and notifications. Once speech is ready, Tapwing moves to the background. A single mic remains. Drag it or say “Move bar”.
3. Try “Open Clock”, then “Search for Jaipur trains”. No extra tap is needed between commands. The launch field belongs to Tapwing. Android opens the destination app. Loading results depends on that app and the network.
4. In Control, open an allowed app and try “Show numbers”, “Tap two”, then “Confirm tap”. Use a number visible on your own screen. For in-app search, focus a supported empty search box, say “Search here for Dune” and “Confirm search”.
5. Say “Pause” to close the microphone. Tap the paused icon to resume. Say “Stop” or use Stop in the expanded controls or notification to end the session and remove the mic. Locking the phone, revoking access or losing the speech provider can also end a session.

Speech turns use Android’s on-device recognizer. Expect a brief gap when the provider rearms. Anyone nearby may issue commands. Test in a quiet place. A helper or Switch Access can assist with initial Android permissions. The APKs use temporary test certificates. Preserve local data before changing installations.

## What to say

| Request | What happens |
| --- | --- |
| “Go home”, “Go back”, “Recent apps” | Navigate without touching the display. |
| “Show notifications”, “Quick settings” | Open the system panel. |
| “Show numbers”, “Read controls”, “Hide numbers” | Mark up to 20 eligible controls or hear the first six labels. Numbers expire after 30 seconds. |
| “Move bar” | Move the microphone out of the way without touching the screen. |
| “Point to Search” | Move the pointer to a unique control without activating it. |
| “Tap Search” or “Tap two” | Review the target. Say “Confirm tap” within 15 seconds to activate it. |
| “Type see you soon” | In one focused, empty field, say “Confirm typing” to enter text. Tapwing leaves existing drafts alone. |
| “Search here for Dune” | Say “Confirm search” to fill an empty focused Search field and press one matching Search button. A changed layout can leave a draft. |
| “Scroll down”, “Scroll up” | Scroll one supported region in an allowed app. |
| “Open Google and search for Delhi trains” | Open one Google results page. Extra words in the search stay in the query. |
| “Open Camera”, “Timer five minutes”, “Maps Delhi” | Hand the request to Android. Check the result in the destination app. |
| “Text 5551234 On my way” | Open a message draft. Tapwing has no direct SMS or calling permission. |
| “Ask ChatGPT how to add a clock widget” | During cross-app listening, send this question to the connected model. No screen labels are attached. |
| “Pause” or “Stop” | Close the mic or end the session. Resume requires a separate action because the mic is off. Stop cannot undo an action already delivered to Android. |

Phone navigation requires Control. Launching apps and web searches from the floating mic works in both editions. Numbering, scrolling, tapping and typing also require an app on your local allowed list. Android must expose accessible controls. Tapwing rejects ambiguous matches and unsupported layouts. A changed window, changed visible controls or expired confirmation prevents the action. Review labels yourself. Filters cannot identify every sensitive button or detect a change that occurs after the final check.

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

- Credentials are encrypted using Android Keystore and stored in the app’s no-backup directory. Settings and your chosen app list stay on the phone. **Forget ChatGPT connection** removes local credentials and resets preferences.
- Local speech, navigation, control labels and field contents stay on the phone. Accessibility grants broad access. The service inspects app controls only on request during an active session. Disable it in Android Accessibility to remove the system grant.
- Questions, one bounded previous exchange when relevant, and explicitly approved attachments go directly to OpenAI. Requests use streaming with `store: false`. This does not guarantee zero provider retention. [API data controls](https://developers.openai.com/api/docs/guides/your-data)
- Model proposals are limited to supported Android handoffs. Review each step and choose **Run suggestion** or say “Run suggestion” within 30 seconds. Shared material and partial replies cannot trigger actions. Android phone control uses local commands because the [plan integration](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations) excludes native computer use.
- Task context lives in memory. Explicit exports, temporary share files and third-party apps have their own storage behavior. Avoid banking, login and payment screens.

## Build and verify

Use JDK 17, Android SDK 36 and Build Tools 35.0.0.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assemblePreview assembleControl
adb install -r app/build/outputs/apk/preview/app-preview.apk
```

Windows users can use `gradlew.bat`. The Float preview uses a separate app ID, release shrinking and a temporary development signature. Build the full bundle with `./gradlew bundleRelease`. Use a stable upload key for Play distribution. Keep signing keys private.

The [test guide](docs/testing.md) covers JVM regressions, emulator fixtures and manual release checks. Live ChatGPT authorization, real speech, switch access, physical microphone shutdown and device compatibility need verification before a stable release.

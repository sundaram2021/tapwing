# Tapwing

[![Android checks](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml/badge.svg)](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml)

Tapwing helps people with limited hand mobility use Android by voice. A small, movable microphone and an × stay on screen while you work. Say **“Open YouTube and search for Golang tutorials”** to try the live cursor.

**Android test build.** Hands-free mode needs Android 12 or later and on-device recognition. Typed commands work on Android 8 or later. Tapwing is an independent app. It uses local Android controls and ChatGPT for answers.

## Test 0.7.0

Sign in to GitHub, open a passing [Android run](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml) and extract the APK from the artifact ZIP. These test editions install beside 0.6.0 with their own settings and sign-in. Stop the old session before switching. The test signing key can change between CI runs.

| Edition | Artifact | Function |
| --- | --- | --- |
| **Tapwing Live** | `Tapwing-Control` → `app-control.apk` | Floating voice, on-screen answers and a cursor for supported controls in apps you choose. Requires Android Accessibility. |
| **Tapwing Float** | `Tapwing-preview` → `app-preview.apk` | Floating voice, answers, app launches and Google or Maps handoffs. Uses Display over other apps. Cannot inspect, tap or type inside other apps. |

Keep Play Protect enabled. Android may [block downloaded apps that request Accessibility](https://developers.google.com/android/play-protect/warning-dev-guidance). A publisher can distribute Live through Google Play internal testing after signing a release bundle and completing the required declarations. The CI bundle is unsigned.

## Start floating voice

1. In **Tapwing Live**, tap **Floating voice**, choose apps such as YouTube, and save. If prompted, enable **Tapwing Phone control** in Android Accessibility.
2. Return to Tapwing. Choose **Floating voice**, enable listening in other apps and allow the microphone and notifications. The full app moves into the background when the speech provider is ready.
3. Try **“Open YouTube and search for Golang tutorials”**. A launcher appears with the installed app icon. The cursor activates it, waits for the foreground app, finds Search, types in the real field and looks for the results. Keep the phone unlocked. An unsupported layout, a protected field or an existing draft can stop the sequence.
4. Tap the mic or say **“Pause”**. Tap it again to resume. Tap **×**, use the notification or say **“Stop”** to end listening and remove the overlay. An action already delivered to Android cannot be undone by Stop.

Tapwing listens again after commands. There is a short gap when Android restarts recognition. Anyone within microphone range may give commands. Locking the screen or losing permissions ends the session. Do not enable sensitive apps.

## Voice and replies

Use **Settings → Voice and replies** to choose English, Hindi or Hinglish. Install the appropriate on-device language packs. Hinglish requests automatic language switching on Android 14+ where available. Recognition depends on the provider. Hindi and Hinglish cover common commands, including “यूट्यूब खोलो”, “YouTube pe cricket search karo”, “पीछे जाओ” and “नीचे जाओ”.

Connect ChatGPT, select a model and enable plan usage for questions. Say **“Ask ChatGPT why the sky is blue”**. The response appears above the current app. Say **“Read that”** for offline readback, or enable **Read answers aloud**. **Clear answer** removes the note and previous voice conversation. Sending ordinary spoken questions without the “Ask ChatGPT” prefix requires separate opt-in.

## What to say

| Request | What happens |
| --- | --- |
| “Open YouTube and search for baking” | In Live, activate the app, open Search, enter the query and submit it where supported. |
| “Search YouTube for baking and play the first video” | Attempt the first identifiable video on a supported results screen. Results and playback depend on YouTube’s layout. |
| “Search here for Dune” | Use the current approved app’s search controls. A changed screen may leave a partial draft. |
| “Show numbers”, “Tap two” | Mark up to 20 controls for 30 seconds. Say “Confirm tap” within 15 seconds if asked. |
| “Point to Search”, “Read controls” | Highlight a unique match or read the first controls. |
| “Type see you soon” | Dictate into a focused, empty, ordinary text field. This does not send the draft. |
| “Go home”, “Go back”, “Recent apps” | Use Android navigation. |
| “Scroll down”, “Scroll up” | Scroll one supported region in an allowed app. |
| “Open Clock”, “Search for Delhi trains”, “Maps Delhi” | Launch the app or hand a web or map query to Android. |
| “Move bar” | Move the mic to the other end of the screen. |

Live performs explicit routine requests in approved apps. Other taps require review. Sensitive labels and ambiguous targets are blocked. Android must expose usable controls. Labels alone cannot identify all sensitive actions. Tapwing never simulates a successful result when it cannot verify a live search. Web links, system settings and other intent handoffs have no general result verification.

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

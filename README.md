# Tapwing

A small Android assistant for voice commands, typed requests, and help with a screen you choose to share. Kotlin and native Android views. No Tapwing account, application server, analytics SDK or cloud database.

**Android preview.** Local actions work without an account. ChatGPT plan integration needs an eligible account and an end-to-end check. Claude and Gemini open their own apps or websites. Cross-app actions are limited to supported Android intents.

## Try it

With JDK 17, Android SDK Platform 36 and Build Tools 35.0.0 installed, open this folder in Android Studio or run the wrapper.

```sh
./gradlew assembleDebug testDebugUnitTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Windows users can run `gradlew.bat`. The minimum Android version is 8.0 (API 26). Tapwing uses Android's on-device speech recognizer on Android 12+ when a suitable offline language is installed. Type commands on devices without offline recognition. The local grammar is English.

| Say or type | Expected action |
| --- | --- |
| `Open Camera` or `Open Calculator` | Open a matching Android app |
| `Open Wi-Fi` or `Bluetooth settings` | Open the relevant settings page |
| `Timer 5 minutes` or `Alarm 7:30 am` | Review, then hand off to Clock |
| `Maps coffee nearby` or `Search for train times` | Review a Maps or browser query |
| `Calendar Dentist` | Prepare a calendar title in the native editor |
| `Dial 5551234` or `Text 5551234 On my way` | Open a dialer or message draft after review |

Apps installed on the device determine which handoffs succeed. Search and map results may require data. Tapwing reports a handoff separately from the user completing an operation. No direct call or send permission is requested.

## Hands-free mode

On Android 12 or later, install an offline speech language and an offline system voice. Tap **Hands-free mode** and approve a session. The microphone listens for one request, pauses during the spoken answer and then listens again. The blue microphone and send buttons turn into Stop controls.

- Try “timer five minutes”, then “make that ten minutes”. The preview updates. Tap **Review in Android** to proceed. Voice alone cannot confirm the action.
- Ask “what time is it” or “what day is it” without a connection. Say “stop” while listening or tap Stop at any time.
- With a ChatGPT model selected, the session confirmation explains plan use. Follow-up requests include at most 320 characters of the preceding question and 640 of its answer. The context is held in memory for that session. Use the single microphone button for questions about attachments.
- Leaving the foreground, two minutes elapsing, silence or an unavailable voice ends the session. There is no background wake word.

## Use Tapwing from another app

- **Quick Settings** — In Tapwing settings choose **Add Quick Settings tile**. On Android 13+ this requests a system prompt. On older phones add Tapwing from the Quick Settings editor. The tile opens Tapwing after unlocking, without turning on the mic or capturing the screen.
- **Selected text** — Select up to 4,000 characters in a compatible editor and choose **Tapwing** from the selection menu. Tap **Edit on device** for spaces, case or a bullet list, or ask a connected ChatGPT model to rewrite it. A writable editor can receive the reviewed result after **Replace selection** and a second confirmation. Read-only selections and ordinary shares cannot write back. Editors decide which selection extensions they offer.
- **Share a result** — Use the share icon on a completed reply or text edit to choose a destination in Android. Only the displayed text is sent to the chooser. Reopening Tapwing from a new share never treats the text as a command.

## Screen guidance

1. Choose **Share screen**. Prefer a single app. Switch to the desired view.
2. Use the Tapwing foreground notification to review the most recent frame, or stop. Capture ends after one minute. Protected surfaces may appear blank.
3. Inspect the preview, then ask a question with a connected ChatGPT model. Approve sending the displayed frame. Use **Clear** to discard it. For small text, crop an image before sharing it into Tapwing.
4. Ask where to tap. If the model returns a valid location, a ring marks the suggestion in the preview. Tap the preview to enlarge it. Verify guidance yourself. Tapwing never taps the indicated spot.
5. Android's Share menu can pass an image or text for review. Tap a shared text snippet to read the full selection before sending. Shared material alone never starts an action.

## Provider support

| Choice | What happens | Who pays |
| --- | --- | --- |
| On device | Deterministic local intent parsing. No inference call. | No AI charge |
| Continue with ChatGPT | System browser, OAuth with PKCE and an installation-specific registration, signed ID token verification, account model catalog, and streaming Responses API. No developer key. | Eligible users who grant plan usage spend their own allowance and any credits they enable in ChatGPT. |
| Claude | Launch the official app or website. Sign in and choose a model there. | The user's arrangement with Claude |
| Gemini | Launch the official app or website. Sign in and choose a model there. | The user's arrangement with Google |

Tap the provider picker at the top of the screen. For Claude or Gemini, **Open** sends no question or attachment. If the official Android app accepts plain text and the editor has a question, **Share text** lets you review and send that question explicitly. Tapwing cannot read the reply from another app.

The ChatGPT flow follows the [local client guide](https://developers.openai.com/siwc/token-sharing-open-source/sign-in). Test on-device sign-in, consent, model listing, image eligibility, renewal and plan accounting before distribution. The [current preview](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations) does not cover native computer use, video, audio or transcription. Review [partner eligibility](https://developers.openai.com/siwc/quickstart) before commercial distribution. Sign-in with [Claude](https://support.claude.com/en/articles/19079180-let-people-sign-in-to-your-app-with-claude) grants identity. [Linked billing](https://platform.claude.com/docs/en/manage-claude/oauth-apps/linked-billing) needs a qualifying API organization. Google's [Gemini OAuth flow](https://ai.google.dev/gemini-api/docs/oauth) relies on [project quota and billing](https://ai.google.dev/gemini-api/docs/billing). Tapwing has no hidden API fallback or token extraction.

[Android Computer Control](https://developer.android.com/ai/computer-control) requires privileged access. The app uses explicit intents, with no accessibility service, synthetic touches, phone rooting or overlay privileges. See [Play's automation rules](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en).

## Privacy

- Only connection metadata and tokens persist in the app, encrypted with an Android Keystore key in no-backup storage. Choose **Settings → Forget ChatGPT connection** to remove them. Revocation in ChatGPT is separate.
- Screens, questions, replies and shared text stay in process memory until discarded or the activity ends. No task history or raw content logs. Voice input and read-aloud use on-device engines.
- OpenAI receives the selected questions and approved context directly. Requests set `store: false`. That flag is not a guarantee of zero provider retention. See [OpenAI API data controls](https://developers.openai.com/api/docs/guides/your-data).
- Third-party apps, browsers, OS services and keyboards have independent privacy policies. Do not share passcodes, financial screens or sensitive records.

## Engineering

The local path resolves typed Android commands before any cloud work. The account layer loads lazily. Screen capture keeps one latest preview, discards superseded frames and bounds JPEG size before encoding for transport. A generation counter invalidates canceled work. Cloud replies are streamed but cannot become executable previews until completion. Even then, a user must approve the handoff.

See [verification and performance](docs/testing.md) for repeatable checks and known limitations.

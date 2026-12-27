# Desktop reference and Android verification

**Historical comparison through 0.3.** This ledger predates the Phone control service and the new voice workspace. For the current setup, scope, app permissions and limitations, read the [README](../README.md) and [test guide](testing.md). Current cross-app navigation, numbering, taps and dictation require explicit user commands. OpenAI's plan integration does not expose native computer use.

## What survives an update

Android 8 offline on f6acb4f: the earlier shared note was absent after upgrade and did not seed a new poster. This is expected: Tapwing keeps passive shared text in memory across configuration changes, not in a draft store. Share it again after a process restart. A fresh note and poster fields survived Activity recreation; the editor uses Android saved state, not a durable editable file. **Save** exports a JPEG to a user-selected destination. The separate Android 15 synthetic poster retention check does not establish retention of editable drafts, private shared text or live login.

**Skydive in ChatGPT** is the [official name](https://openai.com/index/meet-skydive/). The [launch film](https://x.com/OpenAI/status/2132557293476823050/video/1) shows the name at 00:39 and the Mac desktop end card at 02:17. Additional sources: [Photoshop demo](https://player.vimeo.com/video/1254654048?h=2fd66cbc22) and [Premiere demo](https://player.vimeo.com/video/1255223692?h=1bc8d5f2d1). Approximate timestamps reflect the edit, not latency. This review used sampled frames from all three clips and the team's timed playback notes; it was not a frame-by-frame or independent audio review.

The important difference is whether the pointer **explains**, the user **approves**, or the target **changes**. At 00:17–19 the event itself moves; in Photoshop 00:04–08 the arrow only points. At Premiere 00:53–01:01 the question waits for a value. Tapwing keeps the phone input stationary, points at its own views, waits at approval boundaries and reads back supported device changes. Android [app intents](https://developer.android.com/guide/components/intents-common) hand off to the destination; [projection](https://developer.android.com/media/grow/media-projection) is not control. No permission to click through other apps or inspect protected screens is requested.

## Case ledger

The last column identifies the scope of available tests or a missing capability. An analogue is not a desktop pass. No test here proves end-to-end speech recognition, cloud model behavior or third-party delivery.

| ID · film time | Desktop observation | Tapwing equivalent and boundary |
|---|---|---|
| L01 00:04–09 | Listen and open Calendar | Final transcript and typed request enter the same planner. Calendar launches directly; an intent does not prove foreground. |
| L02 00:09–14 | Select and explain Creative review | Exact-title lookup on today's local calendar, not live visual selection. Ambiguous matches fail closed. |
| L03 00:15–20 | Move Crit to tomorrow | Authorized move and provider readback, including stale and duplicate checks. Keeps wall time, unlike the film. |
| L04 00:20–30 | Read a paper recipe | Selected still with upload review; compression check only, no live camera extraction verification. |
| L05 00:27–35 | Order and start music | Search or launch only. No checkout or verified playback. Film shows no receipt. |
| L06 00:43–54 | Prioritize mail and retain two people | Explicitly shared text or approved still, not inbox access. Plain chat memory tests do not verify named mail follow-ups. |
| L07 00:54–01:11 | Follow link, change map and scroll | Maps and search handoffs, not arbitrary link clicks, terrain or scrolling. |
| L08 01:11–16 | Draw itinerary bands | No elevation overlay or alignment. |
| L09 01:16–26 | Include chart in reply | Local poster JPEG and caption via chooser; no thread-specific crop or insertion. |
| L10 01:26–33 | Request snap to send | No ambient trigger. Chooser return cannot establish delivery. |
| L11 01:33–54 | Iteratively edit live code and preview | Local poster styling and undo on one draft, not code, rotation or grid editing. |
| L12 01:54–02:07 | Record region and return to Kate | No video or mail thread routing. A reviewed still is not a recording. |
| L13 02:08–20 | Logo and end card | Excluded: not evidence of an editing feature. |
| A01 00:00–04 | Compact input, mic and Stop | Home controls and injected partial/final callbacks. Input modality in clip uncertain. |
| A02 00:04–08 | Point without activating Quick Selection | In-app target pointer and reviewed still. No automatic tap. |
| A03 00:08–15 | Change callout to green | No conversational recoloring of annotations; poster edits change content. |
| B01 00:17–32 | Open editor and locate playhead | App launch only; no timeline navigation. |
| B02 00:31–41 | Cut and refer back to that item | Calendar reference identity and multi-step poster draft are analogues, not sequence editing. |
| B03 00:41–52 | Relative zoom adjustment | Poster size increments, not arbitrary “10 more” property binding. |
| B04 00:53–01:01 | Ask for missing saturation value | Volume question, validation and readback; no saturation control. |
| B05 01:01–14 | Undo exposure and adjust audio | Single poster style undo, not system Back, track mixing or external undo. |
| B06 01:16–30 | Name, export and reopen clip | JPEG generation and sharing only. No video identity or export/reopen proof. |

## Hands-free revision

Final speech and submitted text run supported actions directly. Speaker identity is not verified. Calendar voice writes need a separate default-off opt-in beyond Calendar access, even for hands-free or cross-app sessions. Return from a destination within 30 seconds for remaining steps. Model plans are suggestions only.

**f6acb4f:** 50 JVM tests and both Android 15 instrumentation suites passed. The single bar, intercepted repeated timer requests, simulated partial/final callbacks, Stop, Calendar denial, volume and Calendar provider fixtures, note restoration, offline login recovery, poster and selection were exercised. Warmed planner median 124 µs, p95 2,208 µs (1,000 samples, not UI latency). A separate Android 15 run showed first-time voice setup, separate background choice and microphone denial with typing available on an existing install. Not a fresh install, signed-in run or microphone accuracy test.

**Distribution hold:** Do not distribute f077096 or f6acb4f. Muted setup could leave an earlier ChatGPT choice active in memory after revocation. The fix checks persisted consent before offline handling and again before sending, and cancels pending work. Synthetic Android 15 checks passed while muted, after unmuting and after process restart. This was not a network or live-account test.

**Constrained Android 11, f6acb4f:** One of six offline Stops took 1,535 ms to display Stopped, alongside 1,246 and 1,420 ms frames. Other Stops took 39–112 ms. No crash or ANR was reported. This is distinct from the earlier Android 15 keyboard warning.

## Historical Android integration evidence (review UI, not current performance)

Android 15 x86_64 emulator, 2 vCPUs, software graphics, 720 × 1480 at 320 dpi, 192 MiB app heap. Airplane mode, disposable fixtures. Both DeviceChecks runs in [testing](testing.md) passed at aca9c7e.

### Upgrade evidence by signer

- **Original-signed distribution pair** (certificate SHA-256 prefix `9f34342b`): the original build environment reported Android 15 in-place upgrades **0009cc5 → aca9c7e → f90ecb2 → f077096 → f6acb4f**. Both installed hashes matched the intended files, app IDs and first-install times remained unchanged, and the synthetic poster survived relaunch. This verifies upgrade continuity, **not live login retention**. API 26/27 signature checks alone are not upgrade tests.
- **Locally rebuilt instrumentation pair** (certificate prefix `6b01371f`): isolated test emulator only. This warning does not apply to the original-signed pair above. Do not uninstall, clear data or transfer signing keys to resolve a mismatch.

Original-signed SHA-256 values reported by the upgrade tester:

| Revision | App | Test |
|---|---|---|
| aca9c7e | `e52bf956e3fc512f1f4a706ce364916cd004b02edf8162ca69f9714222e42348` | `1656205ff415ea7b9cfed615788e7ba3690dee520d68713942dd94160add936f` |
| f90ecb2 | `3f712516deee6983c8e85cfb267a17700afa1036a1909c8cb922330854bd7a22` | `1656205ff415ea7b9cfed615788e7ba3690dee520d68713942dd94160add936f` |
| f6acb4f | `ffcc4cfeef2b3bac82a182e85046158d77b6fc2be09017203c2ddfb80d6fc349` | `6014e1ac566fceac20eaf0b89b907ca653ba8c31fd292cb7a350081dc4a0c900` |

### Task and recovery checks

**Independent Android 11 run (f90ecb2, 1 GB, single core):** All 12 Send/Stop cycles passed. Accessibility events, not displayed pixels, gave these timings:

| Median (ms) | Offline | Slow cellular |
|---|---:|---:|
| Review cue | 70 | 90 |
| Actionable review | 308 | 302 |
| Stop | 138 | 102 |

Worst cellular feedback took 1,847 ms and Stop took 1,072 ms. Workload CPU was 8.1–8.9% of one core and PSS snapshots were about 43–53 MiB. Battery and app traffic were not measured. On a warm guest Wi-Fi Settings responded to Back on all three direct and three approved launches; controls appeared after 1.30–3.88 s direct and 3.39–4.94 s after approval. A first-boot timeout remains unexplained.

**Keyboard checks on f90ecb2:** On Android 15 one recorded correction stalled in key dispatch (5,147 ms timeout). Independent runs reached the ten-minute review with Gboard closed and open at Send; the latter had no ANR warning over the next 12.1 seconds. This does not establish the cause or rule out recurrence. On Android 11 at 320×640 dp the keyboard returned after Calendar permission, leaving only 22 of 48 px of the confirmation visible. No event moved. The runtime now moves focus off the editor on submit and on Calendar permission return, without approving the review.


| Cases | Measured or asserted on Android, not a desktop pass |
|---|---|
| L01, A01, B03 | Typed and simulated final transcript reached identical timer reviews. No partial execution. Late result after Stop ignored. Correcting a timer dropped the later Calendar step at f39eb8e; the regression failed there and passed for injected speech and typing at aca9c7e. Pixel comparison checked the guide stayed within the review button without covering its text. |
| L02, L03, B02 | Disposable local calendar fixture: lookup, stale reference refusal, duplicate rejection, movement and provider readback passed. No live external calendar UI test. |
| L04, A02 | Synthetic constrained frame 19,837 bytes; local pointer, short still marker invalidation and no automatic click passed. No protected-window capture test. |
| L06, L09, L10, L11, B05, B06 | Shared note visible after Home recreation and editor return, absent after Clear and recreation. Poster edits, JPEG and chooser interception passed. Not inbox memory, delivery, external undo or video export. |
| B04 | Invalid volume answers re-prompted. Separate opt-in volume fixture changed and restored volume. |
| L05, L07, L08, L12, A03, B01 | No end-to-end equivalent verified. L13 is a title card. |

**Recovery and security:** ChatGPT-only entry, offline retry, local browser callback checks and isolated Keystore record passed. Live OpenAI login, real microphone/TTS, service interruptions, physical-device battery and independent privacy review are not established by these runs.

**Speed and efficiency:** On aca9c7e, 1,000 warmed two-step planner calls took 118 µs median / 4,080 µs p95, excluding speech, network, display and actions. Earlier paired debug samples (0009cc5 locally rebuilt → f39eb8e, not final release numbers): five force-stopped launches after warmup, median Android TotalTime 2,602 → 2,413 ms, one post-launch PSS 47,069 → 44,302 KiB, process CPU 10 → 25 ticks over about 10 s at 100 Hz. Startup jank was high (7/8 → 4/5 frames) under emulation. These small noisy samples cannot establish a performance improvement or battery impact.

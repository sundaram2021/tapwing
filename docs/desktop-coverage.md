# Desktop reference and Android verification

**Skydive in ChatGPT** is the [official name](https://openai.com/index/meet-skydive/). The [launch film](https://x.com/OpenAI/status/2132557293476823050/video/1) shows the name at 00:39 and the Mac desktop end card at 02:17. Additional sources: [Photoshop demo](https://player.vimeo.com/video/1254654048?h=2fd66cbc22) and [Premiere demo](https://player.vimeo.com/video/1255223692?h=1bc8d5f2d1). Approximate timestamps reflect the edit, not latency. This review used sampled frames from all three clips and the team's timed playback notes; it was not a frame-by-frame or independent audio review.

The important difference is whether the pointer **explains**, the user **approves**, or the target **changes**. At 00:17–19 the event itself moves; in Photoshop 00:04–08 the arrow only points. At Premiere 00:53–01:01 the question waits for a value. Tapwing keeps the phone input stationary, points at its own views, waits at approval boundaries and reads back supported device changes. Android [app intents](https://developer.android.com/guide/components/intents-common) hand off to the destination; [projection](https://developer.android.com/media/grow/media-projection) is not control. No permission to click through other apps or inspect protected screens is requested.

## Case ledger

The last column identifies the scope of available tests or a missing capability. An analogue is not a desktop pass. No test here proves end-to-end speech recognition, cloud model behavior or third-party delivery.

| ID · film time | Desktop observation | Tapwing equivalent and boundary |
|---|---|---|
| L01 00:04–09 | Listen and open Calendar | Final transcript and typed request enter the same planner. Calendar launch requires review; an intent does not prove foreground. |
| L02 00:09–14 | Select and explain Creative review | Exact-title lookup on today's local calendar, not live visual selection. Ambiguous matches fail closed. |
| L03 00:15–20 | Move Crit to tomorrow | Confirmed move and provider readback, including stale and duplicate checks. Keeps wall time, unlike the film. |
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
| B01 00:17–32 | Open editor and locate playhead | Reviewed app launch only; no timeline navigation. |
| B02 00:31–41 | Cut and refer back to that item | Calendar reference identity and multi-step poster draft are analogues, not sequence editing. |
| B03 00:41–52 | Relative zoom adjustment | Poster size increments and timer correction, not arbitrary “10 more” property binding. |
| B04 00:53–01:01 | Ask for missing saturation value | Volume question, validation, separate approval and readback; no saturation control. |
| B05 01:01–14 | Undo exposure and adjust audio | Single poster style undo, not system Back, track mixing or external undo. |
| B06 01:16–30 | Name, export and reopen clip | JPEG generation and sharing only. No video identity or export/reopen proof. |

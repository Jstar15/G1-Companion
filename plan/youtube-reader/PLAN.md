# YouTube Caption Reader for G1 Glasses — Plan

## Goal
Add a key-free **YouTube** page accessible from the Home dashboard that searches YouTube videos (with pagination), fetches timestamped captions/transcripts, and streams them live to the G1 glasses following the video's timestamps — with playback speed (`0.5×–2.5×`), width centering, seek/skip, resume history, and pocket-lock background playback.

## Architecture
1. **Key-Free YouTube InnerTube Client (`youtube/YouTubeInnerTubeClient.kt` & `YouTubeModels.kt`):**
   - Search + pagination via `POST https://www.youtube.com/youtubei/v1/search?prettyPrint=false` (WEB client, extracts `videoRenderer` + `continuationCommand` token).
   - Caption tracks via `POST https://www.youtube.com/youtubei/v1/player?prettyPrint=false` (ANDROID client, falls back to IOS/WEB), preferring manual captions over auto-generated ASR for the selected language.
   - Pure JVM-testable XML parser (`YouTubeParsers.parseTimedTextXml`) supporting both manual `<p t d>text</p>` and ASR `<p t d><s>word</s>...</p>` plus legacy `<text start dur>` formats, HTML entity decoding, and cue merging into readable timestamped screens.
2. **Background Pocket-Lock Playback (`service/YouTubePlaybackService.kt`):**
   - Foreground service (`FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` on API 34+, `PARTIAL_WAKE_LOCK`) keeps timed caption streaming running while the phone is locked in the user's pocket.
3. **Native FW `1.6.6` Glasses Output (`0x09 / 0x24 / 0x25`):**
   - Drives `G1DisplayManager.startNativeTelepromptMode` / `enqueueNativeTelepromptWindow` / `setNativeTelepromptPaused` / `stopNativeTelepromptMode` with live `0..100%` video progress, optical width centering, 2 s heartbeat, and temple TouchBar L/R cue skip.
4. **UI2 Screens (`ui2/screens/G1YouTubeScreen.kt`, `G1HomeScreen.kt`, `G1App.kt`):**
   - Home **YouTube** tile → Search page (description, search bar, quick topic chips, recent resume list, paginated results with Load More) → Reader/Player page (5-line live lens highlight card, full clickable transcript with timestamps, scrubber, `-15s / Play-Pause / +15s`, Pocket-Lock toggle, Track switcher, and Settings sheet for Speed `0.5×–2.5×` and Width).
5. **Verification:**
   - Unit tests (`YouTubeParsersTest.kt`) + live ADB search, caption load, and G1 glasses BLE playback verification on Pixel 7.

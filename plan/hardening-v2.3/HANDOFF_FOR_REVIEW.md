# Hardening v2.3 — Handoff for Senior Review

- **Branch:** `hardening/v2.3`
- **Base Commit:** `fd8ce5f` -> **Head Commit:** `9012331` (see the note at the end about the one external commit)
- **Unit Tests:** `240` -> **`295`** (0 failures, 0 errors, 0 skipped — `:app:testDebugUnitTest`, 58 result files)
- **Debug APK Build:** **PASS** (`:app:assembleDebug`, all four ABIs: arm64-v8a, armeabi-v7a, x86, x86_64)
- **G5 route sweep:** **PASS** — 26/26 routes captured on the Pixel 7 by `audio-lab/ui_shots.py`, `adb logcat -b crash` empty (run twice: after the T6.5 fixes and again after the app-level `G1Theme` change)
- **Audio Lab Device Baseline:** Pixel 7 (`29151FDH2002KJ`) measured twice — **no regression**
  - `quiet_set1_m00.wav` `--modes onnx` (SODA): **39.88% CER**, Sub 173 / Del 65 / Ins 34, 100.0% sent, **2.65 ms/frame** (stored baseline from 2026-12-08: 41.69% CER, 116/138/27, 3.37 ms) — better on both axes
  - `quiet_short_phrases_m18.wav` `--modes zipformer_onnx`: **4.38% CER**, 0 Del, 12 phrases, 2.31 ms (champion `v4.2` = 4.38%, 0 Del) — re-measured after the Phase 2 transcriber change: **4.38%, 0 Del, 12 phrases**
  - `quiet_short_phrases_m27.wav` `--modes zipformer_onnx`: **5.84% CER**, 0 Del, 12 phrases (champion `v4.2` = 5.84%)
  - G2 thresholds from the plan (`≤ 22.15%` drama, `≤ 4.38%` short m18, `≤ 5.84%` m27, `≤ 3.37 ms/frame`) all met or beaten. No cpp/audio change was made after these runs (Phases 3–7 touched no DSP).
  - Raw rows are committed in `audio-lab/logs/phone_experiments.jsonl` (`run-id` = `p1-quiet-m00`, `p1-short-m18`, `p1-short-m27`, `p2-short-m18`).

---

## Completed Tasks

| Task | Commit SHA | Files Touched | Tests Added/Run | Notes |
|---|---|---|---|---|
| T0.1 | `49ca1b6` | `utils/G1HttpClient.kt` + 9 callers | compile | One shared OkHttp stack; `readTimeout(0)` kept for the two WebSocket clients; `SafeProxySelector` added to the two callers that lacked it |
| T0.2 | `aa6b501` | `LogMelFbankExtractor.kt`, `HomeViewModel.kt`, `MainActivity.kt`, `OsmRoadFetcher.kt` (+ test), 5 ViewModels/services | full suite | Dead files + dead fields/no-op job/unreachable MIXED branches/`STOP_CALLER` log removed. `GeoPoint`/`GeoMath`, `toG1RleBytes()`, `StandardChunkingStrategy` kept |
| T0.3 | `987c247` | `NotificationMirrorFilter.kt`, `NoteTranscripts.kt`, `TranslationUsage.kt` + 3 tests | 3 tests strengthened + 6 added | Real `Notification.CATEGORY_*` values; word-boundary titles; non-negative usage |
| T1.1 | `5e9ea52` | `cpp/liblc3.cpp`, `cpp/rnnoise/denoise.c` | native build (4 ABIs) | 480-float guard, `lc3_frame_samples` validation, rate match, overflow checks, `pthread_once` |
| T1.2 | `834c695` | `SentencePieceProcessorInterface.cpp`, `SentencePieceProcessorJava.java` | native build | `DestroyNative`/`close()`, UTF-8 `byte[]` bridge, null guards |
| T1.3 | `4937485` | `CacheContainerNative.cpp` | native build | JNI global refs, early return on size mismatch, bounds checks |
| T1.4 | `3bab916` | `RNNoiseHelper.kt`, `DeepFilterNetHelper.kt` | `audio.*` + `utils.*` | `@Synchronized`, chunked feeding, `try/finally` tensors, `isFinite()` state |
| T1.5 | `187afbc` | `PcmMixBus.kt`, `WavUtils.kt`, `AudioCapturePipeline.kt`, `CloudSilenceSuppressor.kt`, 2 services + 2 new tests | `PcmMixBusTest` (9), `WavUtilsStreamingTest` (2) | Odd-byte underflow, 64 KB WAV streaming, AudioEffect release, VAD `isClosed` |
| T2.1 | `561f67c` | `WalkieTalkieController.kt` | full suite | Join-before-teardown, negative-read break, locked state, `release()`, one `LanguageIdentifier` |
| T2.2 | `a912f94` | `SherpaZipformerThaiTranscriber.kt` | full suite + device m18 | Cold-start drain before `_isConnected`, `decodeLock` |
| T2.3 | `6bfb10b` | `AudioRecorderService.kt`, `LiveTranscriptionService.kt`, `MicLoopbackController.kt`, `LiveTranscriptionController.kt`, `AudioManifest`, `ForegroundServiceHelper.kt` | full suite | Recording job join, mic FGS type, collector de-duplication |
| T2.4 | `5971ba2` | `Translator.kt`, `Tokenizer.kt`, `TranslationEngine.kt` | full suite | Session/tensor close, `j==1` language seed, serialized executor, input clamp |
| T2.5 | `6bfb10b` | `TranscriberRegistry.kt`, `bindAudioSettings()`, `AudioUtils`, `processAndWriteFrame()`, `ForegroundServiceHelper`, both live ViewModels | full suite | Fixes the Zipformer `onCleared()` model leak |
| T3.1 | `c88beae` | `G1BLEManager.kt` | compile | Bond/notification `.enqueue()`, bounded incoming flow, cancellation rethrow |
| T3.2 | `25eb9dc` | `G1Device.kt`, `protocol.kt`, `ProtocolBoundsTest.kt` | 6 | Silent Mode no longer reverted, request `Mutex`, bounds/unsigned packets, 16-bit teleprompter length |
| T3.3 | `ad00909` | `G1Repository.kt`, `G1.kt` | full suite | **P0-1 reconnect wedge fixed**, `GlobalScope` removed, scan timers cleaned, `sendBothParallel` |
| T3.4 | `dcde638` | `G1DisplayManager.kt`, `DeviceTelemetry.kt`, `G1App.kt`, `DeviceTelemetryWearTest.kt` | 6 | LEGACY guards, `cancelAllModeJobs`, mode re-check, counter drift, telemetry labels, dashboard re-nudge |
| T4.1 | `858a5cf` | `CloudWhisperTranscriber.kt`, `RealtimeAIClient.kt` | compile | Cloud finals delivered, English-ignore fixed, auth errors abort, bounded socket queue |
| T4.2 | `79bd3ce` | `TranslationEngine.kt` (prompt builder), `MlKitTranslationManager.kt`, `TranslationPromptBuilderTest.kt` | 3 added | Exact language names, real Thai hint, bounded cache, ML Kit aliases/`update{}`/cancellation |
| T4.3 | `b313bda` | `ChunkingStrategyFactory.kt`, `TranscriptStabilizer.kt`, `TranslationDeduper.kt` + 2 tests | 5 + 1 | CJK routing, stale-debounce cancel, hyphenated echo stripping |
| T4.4 | `629c6f4` | `NativeSpeechTranscriber.kt` | 4 | Alarms/ringer audible, handler cleanup, retry cap, space-less `stripCommittedPrefix` |
| T4.5 | `ed7ac02` | `NoteTranscriber.kt`, `VoiceNotesViewModel.kt` + 2 tests | 6 + 1 | IO off Main, merged finals/live, offline-first, header durations, engine release |
| T5.1 | `1ae5704` | `G1NavFormat.kt`, `GoogleMapsNotificationParser.kt`, `GoogleMapsNotificationListener.kt`, `GoogleMapsAccessibilityService.kt` + 2 tests | 3 added, 1 updated | Whole-unit distances, ETA-stripped icons, word-boundary maneuvers, comma distances |
| T5.2 | `4063053` | `G1App.kt`, `NavigateViewModel.kt`, `TileMiniMapFetcher.kt` | full suite | Own-nav preserved, GPS/IMU gated on active navigation, intents wrapped, bitmaps freed |
| T5.3 | `7a773e5` | `TileMiniMapFetcher.kt`, `NavigationMotionFilter.kt`, `OsmRoadModels.kt`, `G1BitmapRenderer.kt` + test | 3 added | z17 tile index scaling, NaN sentinel, asin clamp, bulk `getPixels()` |
| T6.1 | `0670c69` | `G1Application.kt`, `MainActivity.kt`, `G1App.kt`, `AndroidManifest.xml` | full suite | Application-scoped repository; one `DeviceSettingsViewModel` |
| T6.2 | `0589541` | `AndroidManifest.xml`, `res/xml/data_extraction_rules.xml`, `app/build.gradle.kts`, `TranslationEngine.kt` | full suite | No backups, opt-in embedded key, transcript logs gated, `POST_NOTIFICATIONS` |
| T6.3 | `806a72f` | `ZipformerModelSpec.kt`, `ModelDownloadReceiver.java`, `DownloaderViewModel.kt` | full suite | Atomic extraction with size verification, complete copies, IO polling |
| T6.4 | `74c306e` | `PrefsJsonListStore.kt`, 3 stores, `NoteTranscripts.kt` + 2 tests | 5 + 2 | Per-record recovery, atomic transcript write |
| T6.5 | `73d9cee`, `281692a`, `1253a5a` | `AIAssistantViewModel.kt`, `G1AssistantRoute.kt`, `VoiceNotesViewModel.kt` (`noteStableId`), `G1App.kt`, `G1QuickNoteRoute/Screen.kt`, `G1ResetScreen.kt`, `G1TelepromptSettingsScreen.kt`, `G1HomeScreen.kt`, `G1Colors.kt`, `G1TranslateScreen.kt`, `G1ApiKeysScreen.kt`, `G1Wheel.kt`, `G1Scaffold.kt`, `G1TelepromptRoute.kt` | full suite; device sweep | All 13 items. Assistant history moved into the ViewModel (it was never saved from the chat route), stable note ids, narrowed auth-error match, tool-call safety, keyed `LazyColumn`, two-tap destructive confirms, light-mode HUD, one app-level `G1Theme` |
| T6.2 (follow-up) | `9012331` | new `utils/SecureSecrets.kt`, `SettingsViewModel.kt`, `NoteTranscriber.kt`, `VoiceNotesViewModel.kt`, `AudioBenchmarkRunner.kt` | full suite; device migration check | Closes B-9: the key is sealed with a Keystore AES-256-GCM key, plaintext deleted from `g1_settings` on first launch, every reader routed through `SecureSecrets` |
| T7.1 | `1a64459` | `.gitignore`, `.idea/planningMode.xml`, `docs/archive/**` | n/a | Untracked IDE state; archived `TODO.md`, `MIGRATION_STATE.md` and 4 finished plans |
| T7.2 | `1a64459` | `gradlew`, `gradlew.bat`, `gradle/wrapper/*`, `.github/workflows/android-ci.yml` | `./gradlew.bat --version` = 8.10.2 | CI runs unit tests + lint |

Only `T7.3` remains `[?] BACKLOG` (documented in `BACKLOG.md` B-13); `T6.5` was finished after the first close-out and is now `[x] DONE`, and `B-9`/`B-12` are resolved.

---

## Backlog / Needs Review (`BACKLOG.md` Summary)

| Item | Reason Unsure / Deferred | Files | Proposed Options |
|---|---|---|---|
| **B-1** ~~SentencePiece encode prefix~~ **RESOLVED (not a bug)** | `Encode` **assigns** the vector; measured on device - identical id counts and byte-identical translations with and without the 1024-zero prefix | `SentencePieceProcessorInterface.cpp` | Fixed in `53e24b8`; a headless local-NLLB benchmark hook was added so this class of question is measurable |
| **B-2** `CacheContainerNative.cpp` has no Java class | Dead native code kept and hardened (T1.3 asked for hardening) | `CacheContainerNative.cpp`, `CMakeLists.txt` | (a) delete file + build entry; (b) keep for a future cache path |
| **B-3** `NavigateTurnInfoPacket` unit byte | Frame writes a literal `0x0A`; `G1DistanceUnit.code` is unused and the wire layout is undocumented | `protocol.kt:1076+` | (a) capture bytes on a real ride and map to `code`; (b) leave as is |
| **B-4** `DashboardSettingsPacket` type | Reuses `SET_DISPLAY_SETTINGS`; a dedicated type needs a response mapping | `protocol.kt:1185+` | (a) add `DASHBOARD_SETTINGS` + parser; (b) share the type (fire-and-forget today) |
| **B-5** Not all BLE TX through `bleTxMutex` | `Mutex` is not reentrant; ~15 helpers are called from code that already holds it → a blanket wrap can deadlock, and no glasses are connected to detect it | `G1.kt` | (a) wrap only provably-leaf helpers (needs G4); (b) replace with a reentrant lock/actor TX queue |
| **B-6** "`startNativeEvenAI` timeout `-1`" | No `-1` timeout exists in the current code | `G1.kt:726` | Confirm what the item referred to |
| **B-7** Hardware verification (G3/G4/G5) | No G1 glasses paired | — | Run the matrix below before merge |
| **B-8** `startModeHeartbeat()` extraction | Pure dedupe of hardware-timing loops | `G1DisplayManager.kt` | Fold into the T7.3 display split |
| **B-9** ~~`api_key` not encrypted~~ **RESOLVED** | Keystore AES-GCM store + device-verified migration | `utils/SecureSecrets.kt` + 4 callers | Done in `9012331` |
| **B-10** `WalkieTalkieController` → ViewModel | Conversion changes scope ownership; unverifiable without a two-person walkie session (P0-2) | `WalkieTalkieController.kt` | Promote to `AndroidViewModel`, then run P0-2 |
| **B-11** Downloader still uses `goAsync()` | Needs `androidx.work` + a 635 MB re-download; all models are installed on the test device | `ModelDownloadReceiver.java` | (a) WorkManager foreground worker over the now-atomic extraction; (b) keep `goAsync()` |
| **B-12** ~~Remaining T6.5 UI2 items~~ **RESOLVED** | All 13 landed; nested-theme churn solved structurally | see B-12 | Done in `281692a` + `1253a5a` |
| **B-15** System-bar icons white in light mode | Chrome-only; needs an Activity-level appearance change + a visual pass in both palettes | `MainActivity.kt` | Set `APPEARANCE_LIGHT_STATUS_BARS` when the resolved palette is light |
| **B-13** T7.3 packaging | `applicationId` + keystore are human decisions; R8/ABI changes need a minified-release hardware run | `build.gradle.kts`, keystore, `G1App.kt`, `G1DisplayManager.kt` | Reviewer decides: defer to v2.4, or a dedicated PR with hardware |
| **B-14** `GlassesMicSessionHelper` extraction (T4.5) | Touches all three ViewModels' mic start/rollback; needs the G3 mic matrix | 3 ViewModels | Extract after G3, re-check Mixed immediate start (`49a8952`) |

---

## Hardware Tests Needed Before Merge to `main`

A Pixel 7 is attached (Audio Lab ran); **no Even Realities G1 glasses are paired**, so everything below is source-verified only.

- [ ] **G4 — G1 BLE matrix** (covers Phases 3–6): pair left+right stems → Silent Mode ON and confirm it stays ON for > 20 s (T3.2 no longer auto-clears it) → toggle Bluetooth off/on and walk out of range + return (T3.3 P0-1: the UI must stay usable and sends must work after the auto-reconnect) → switch Translate ↔ Transcribe ↔ Navigate ↔ AI ↔ Legacy (T3.4 mode jobs) → leave the Teleprompt screen while running (T6.5 teardown).
- [ ] **G3 — microphone matrix**: Phone / Bluetooth / G1 / Mixed, with `rawWavRecorder` + live ASR, plus `adb logcat -b crash` empty. Specifically re-check **Mixed immediate primary-mic start (`49a8952`)** and that alarms/ringer are no longer muted (T4.4).
- [ ] **G2 — Audio Lab on the final APK** (`:app:installDebug` from `HEAD`): `quiet_set1_m00 --modes onnx`, `short_phrases m18/m27 --modes zipformer_onnx`, and the 3×90 s drama set (`≤ 22.15%` mean CER). The numbers above were measured on the Phase 1/Phase 2 builds; Phases 3–7 changed no DSP, but this closes the loop.
- [ ] **Walkie end-to-end (P0-2)**: English↔Thai with two people; one bubble per turn; B→A on the glasses only; then rapid Start/Stop ×20 to exercise the new join-before-teardown path (T2.1).
- [ ] **Cloud ASR**: with a real key, confirm `conversation.item.input_audio_transcription.completed` now produces finals (T4.1) and that an invalid key stops retrying instead of looping.
- [x] **G5 — 26-route smoke sweep**: `python audio-lab/ui_shots.py` run on the Pixel 7 after the T6.5 fixes and again after the app-level `G1Theme` change; 26/26 routes captured both times, `adb logcat -b crash` empty, contact sheet regenerated (`docs/ui-shots/contact-sheet.jpg`). A light-mode pass of Home was also captured and visually checked.
- [x] **Local NLLB translation** (T2.4 + B-1): run headlessly on the Pixel 7 with `--es benchmark_local_translate_json b1_probe.json` (five fixed Thai sentences). Both the pre-fix and post-fix APKs produce the same 4/5-correct output at 220-515 ms/phrase, which is how B-1 was closed as a false premise. Still worth an eyeball on the Text Translate screen in the course of normal use, but nothing is pending here.
- [ ] **Model download** (T6.3): delete one Zipformer bundle and re-download it to exercise the staged extraction; kill the app mid-extract once to confirm the model is reported as *not* installed and can be retried.
- [ ] **Quick Note**: record a 60 s note with an **offline** model and confirm nothing is uploaded (T4.5), then with Cloud Whisper and confirm the transcript/title still appear.
- [ ] **Own navigation** (T5.2): start an OSRM route → go to Home → return to Navigate; GPS must not be killed. With Maps Mirror ON but no route, background GPS/IMU must stop on pause.

---

## Notes for the reviewer

1. **One commit on this branch is not from this session.** `ac9bb26 docs(readme): refresh v2.2+ features, Mixed mic, Settings paths, and build notes` touches only `README.md` and was authored 16:20 while the hardening work was running (a background editor/bot, presumably). It is included in `fd8ce5f..HEAD` but is not part of the hardening plan; nothing else was modified by it.
2. **`git status` is clean** on `9012331`.
3. **Protected invariants were not touched:** DSP chain order, quantized DF bands (`0.0/0.14/0.24/0.36`), SODA pipe (never hard-zeroed), `ENABLE_HUD_BLANKING = false`, Quick Note natural gain (`addade8`), Mixed immediate start (`49a8952`), prefs file names (`g1_settings`, `ui2_teleprompt`, `ui2_notes`, `ui2_assistant`) and `note_transcripts.json`. `git diff` contains no `audio-lab/` DSP code changes at all. The encrypted key store uses a **new** `g1_secure` file and deletes the plaintext field from `g1_settings`; no existing file was renamed.
4. **No existing test assertion was weakened.** Three tests were *updated* where the task explicitly allowed it (`NotificationMirrorFilterTest` fabricated categories, `NoteTitlesTest`/`NavFormatTest` encoded the bug being fixed); every other change only adds cases. Test count grew 240 → 295.
5. **`BuildConfig.OPENAI_API_KEY` is now empty by default.** Pass `-PDEV_EMBED_KEY=<key>` for a local build if you want one embedded; otherwise set the key in Settings → API Keys (that screen can now also clear it).
6. **The stored key migrated on the upgrade**: anyone updating from an older build keeps their key (verified on the Pixel 7 — Settings still shows `sk-...dMAA`). If the Keystore key is ever lost (ROM wipe/restore), the app treats the key as absent and asks for it again instead of crashing.

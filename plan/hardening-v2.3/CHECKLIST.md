# Hardening v2.3 — Atomic Task Checklist

**Branch:** `hardening/v2.3`
**Base commit:** `fd8ce5f` (main, clean tree)
**Baseline unit tests:** **240 tests, 0 failures, 0 errors** (`:app:testDebugUnitTest`, exit 0, 51 result files)
**Rule:** one atomic commit per task; `[x] DONE (<sha>, <test result>)` or `[?] BACKLOG` (documented in `BACKLOG.md`).
No `[ ] TODO` may remain at the exit condition.

---

## Phase 0 — Safety Net, Shared HTTP Client & Dead Code

- [x] DONE T0.1 Create `utils/G1HttpClient.kt` singleton with `SafeProxySelector()` and migrate all 9 active `OkHttpClient` callers (keep `readTimeout(0)` for WebSockets). — `49ca1b6`, `:app:compileDebugKotlin` BUILD SUCCESSFUL
- [x] DONE T0.2 Delete confirmed dead files (`LogMelFbankExtractor.kt`, `HomeViewModel.kt` + `MainActivity` wiring, `OsmRoadFetcher.kt` + `OsmRoadFetcherTest.kt`) and remove dead fields/unreachable `MIXED` branches/leftover `STOP_CALLER` stacktrace log. *(Keep `GeoPoint`/`GeoMath`, `MiniMapRenderer.toG1RleBytes()`, and `StandardChunkingStrategy.kt`!)* — `aa6b501`, `compileDebugKotlin` + `compileDebugUnitTestKotlin` BUILD SUCCESSFUL
- [x] DONE T0.3 Fix `NotificationMirrorFilter.SKIPPED_CATEGORIES` (`"transport"`, `"progress"`, `"service"`, `"sys"`) + test; fix `NoteTitles.fromTranscript` dead mid-word guard + test; fix `UsageMath.accumulate` negative-delta guard + test. — `987c247`, targeted `notification.*` + `ui2.*` BUILD SUCCESSFUL

## Phase 1 — C++ JNI & Audio DSP Native Safety

- [ ] T1.1 Harden `app/src/main/cpp/liblc3.cpp` (`rnNoise` length `>= 480` check, `lc3_frame_samples > 0` check before `uint16_t`, sample-rate/size overflow validation, null check on `NewByteArray`, eliminate redundant `outBuf` copy) + `rnnoise/denoise.c` (`pthread_once` for `check_init`).
- [ ] T1.2 Harden `SentencePieceProcessorInterface.cpp` & `SentencePieceProcessorJava.java` (add `DestroyNative` + `close()`, replace `NewStringUTF` with UTF-8 `ByteArray` bridge, add null/empty checks).
- [ ] T1.3 Harden `CacheContainerNative.cpp` (retain JNI global refs for direct buffers + delete in destructor, return early on size mismatch, bounds-check `index` & `indexes`, use `size_t`).
- [ ] T1.4 Synchronize `RNNoiseHelper` & `DeepFilterNetHelper` (`@Synchronized` on `reset`/`release`, chunk >19,200B inputs to avoid `BufferOverflowException`, `try/finally` close ONNX tensors/`SessionOptions`, `isFinite()` guard on `stateArray`).
- [ ] T1.5 Fix `PcmMixBus.kt` odd-byte underflow (`i + 1 < available`, trim trailing odd byte, `System.arraycopy`) + add `PcmMixBusTest.kt`; fix `WavUtils.writeWavHeader()` to stream in 64 KB chunks; fix `AudioCapturePipeline` `AudioEffect` leak; add `isClosed` guard in `CloudSilenceSuppressor`.

## Phase 2 — Native Lifecycle Races, ONNX Leaks & Audio Consolidation

- [ ] T2.1 Fix `WalkieTalkieController.stop()` native UAF/CME (join `captureJob` or release `AudioRecord`/LC3/`channels` inside `captureShared`'s `finally`), break on negative `rec.read()`, lock `seenKeys`/`pendingFinals`, call `channel.transcriber.release()`, reuse single `LanguageIdentifier`.
- [ ] T2.2 Fix `SherpaZipformerThaiTranscriber` (drain `pendingInitFrames` BEFORE setting `_isConnected = true`; guard `recognizer`/`sileroVad` release against active `decodeJob`).
- [ ] T2.3 Fix `AudioRecorderService` (`recordingJob` join before re-start/`onDestroy` native helper release; add `FOREGROUND_SERVICE_TYPE_MICROPHONE` in manifest + code; `MicLoopbackController` `startForegroundService` + cancel duplicate collectors on rebind; same collector fix in `LiveTranscriptionController`).
- [ ] T2.4 Fix local NLLB `Translator.kt` & `Tokenizer.kt` (add `Translator.close()` wired to `TranslationEngine.release()`, close all per-step ONNX tensors/`Result` in `try/finally`, fix step `j==1` first-token corruption, serialize calls instead of raw `Thread`s, clamp long inputs in `Tokenizer.tokenize()`).
- [ ] T2.5 Consolidate `TranscriberRegistry` (shared by `LiveTranslationVM` & `LiveTranscriptionVM` — fixes Zipformer `onCleared()` leak), `LiveTranscriptionController.bindAudioSettings()`, `AudioUtils.computePeakAmplitude()`, `ForegroundServiceHelper`, and `AudioRecorderService.processAndWriteFrame()`.

## Phase 3 — BLE Core, Reconnect (`P0-1`), Silent Mode & Display State Machine

- [ ] T3.1 Fix `G1BLEManager.kt` (`.enqueue()` on `createBondInsecure()` & `enableNotifications()`, buffered `writableIncoming` with `tryEmit`, rethrow `CancellationException` in `send()`, null `deviceGatt`).
- [ ] T3.2 Fix `G1Device.kt` & `protocol.kt` (`SilentModeResponsePacket` completes `currentRequest` and stops reverting user Silent Mode; `Mutex` on `queuedRequests`/`currentRequest` + cancellation cleanup; cancel collector/battery jobs & `manager.close()` in `disconnect()`; packet bounds checks on `BatteryLevelResponsePacket`/`MicDataPacket`; signed-byte `and 0xFF`; `NavigateTurnInfoPacket` `distanceUnit.code`; `TeleprompterWindowPacket` 2-byte length; `DashboardSettingsPacket` type) + add `ProtocolBoundsTest.kt`.
- [ ] T3.3 Fix `G1Repository.kt` & `G1.kt` (reconnect wedge `P0-1`: cancel collectors on disconnect, restore `connectedG1` + `displayManager` on auto-reconnect, `try/finally` on `_isConnecting`, `@Volatile connectedG1`; replace `GlobalScope` in `G1.kt` with instance scope; route all TX through `bleTxMutex`; fix `startNativeEvenAI` timeout `-1`; fix `find()`/`discoverStems()` Handler leaks; extract `sendBothParallel` & `sendNavigateChunked`).
- [ ] T3.4 Fix `G1DisplayManager.kt` & `DeviceTelemetry.kt` (guard legacy loop & `setG1()` on `DisplayMode.LEGACY`; `cancelAllModeJobs()` on every `startNative*Mode()`; re-check mode in `stopNativeMode()`; fix `queuedTranslateCount` negative drift; delegate `splitIntoLines()` to `TranslateHudBuffer.formatLines()`; extract `startModeHeartbeat()`; fix `DeviceTelemetry.reduce`/`wearLabel`/`chargingLabel`; send `DashboardContentFrame` + `nudge` on reconnect) + add unit tests.

## Phase 4 — Walkie-Talkie, Translation, Speech & Voice Notes

- [ ] T4.1 Fix `CloudWhisperTranscriber` (handle `.completed` -> `onFinalPhrase`, fix line 234 English-ignore contradiction, sync `stop()`/`clearLive()`, no retry on 401/403) & `RealtimeAIClient` (sync `currentResponse`, backoff + retry cap + 401/403 abort, close old socket, check `queueSize()`).
- [ ] T4.2 Fix `TranslationEngine` (UTF-8 mojibake on line 642, exact-key `resolveLanguageName`, `removePendingPhrase` on failure/timeout, bounded sync cache) & `MlKitTranslationManager` (rethrow `CancellationException`, `.update {}`, ISO aliases `"iw"/"in"/"nb"/"fil"`, avoid per-phrase `refreshDownloadedModels()`).
- [ ] T4.3 Fix `ChunkingStrategyFactory` (route CJK/non-Thai/non-EN to `StandardChunkingStrategy`), `TranscriptStabilizer` (cancel debounce on empty + sync), and `TranslationDeduper` (exact-tail repeats + hyphenated words) + add unit tests.
- [ ] T4.4 Fix `NativeSpeechTranscriber` (stop muting `STREAM_ALARM`/`STREAM_RING`, cancel `mainHandler` callbacks in `stopInternal()`, cap `onError` retries, Thai/CJK `stripCommittedPrefix`).
- [ ] T4.5 Fix `NoteTranscriber` & `VoiceNotesViewModel` (move file I/O & WAV-header duration off Main, `try/finally` on `_transcribing`, clean up `liveNoteEngine` on failure/`onCleared()`, fix `best` sentence merging, respect offline model choice instead of silent cloud upload, fix `WavPcm` overflow) + extract `GlassesMicSessionHelper` (and wire `MIXED` in `AIAssistantViewModel`).

## Phase 5 — Navigation, Maps Mirror & HUD Rendering

- [ ] T5.1 Fix `G1NavFormat.distance` (stop dividing whole km/mi by 10), `GoogleMapsNotificationParser` (strip ETA before `inferTurnIcon`, word-boundary maneuver regex, comma-decimal / thousands-separator distances), `GoogleMapsNotificationListener` (channel-agnostic removal), `GoogleMapsAccessibilityService` (clear `lastPublishedDest`, `flattenToShortString`) + add unit tests.
- [ ] T5.2 Fix GPS/IMU battery drain & Own-Nav preservation (`G1App.kt` `isOwnNavigating` guards + active-nav GPS gating instead of `isMapsMirrorEnabled` pref; `NavigateViewModel` unregister IMU when unused, fix `isLocationActive` latch, `runCatching` external intents, recycle `lensBmp` & clear tile cache in `onCleared()`).
- [ ] T5.3 Fix `TileMiniMapFetcher` (zoom-17 `x`/`y` scaling or default zoom 16, `try/finally` bitmap recycle), `NavigationMotionFilter.shortestAngleDelta` (remove `-100f` sentinel bug), `GeoMath.offset` (`coerceIn(-1.0, 1.0)`), cooperative OkHttp cancellation + Nominatim rate limit, and `G1BitmapRenderer` bulk `getPixels()` + `yPos >= 0f`.

## Phase 6 — App Lifecycle, Security, Downloads & UI2 Polish

- [ ] T6.1 Add `G1Application : Application()` owning `G1Repository` (fixes config-change split-brain), hoist `DeviceSettingsViewModel` once, and promote `WalkieTalkieController` to a `ViewModel`.
- [ ] T6.2 Security hardening: `EncryptedSharedPreferences` for `api_key` (with migration), `android:allowBackup="false"` + `POST_NOTIFICATIONS` in manifest, invert `BuildConfig.OPENAI_API_KEY` to opt-in `-PDEV_EMBED_KEY`, gate transcript/speech `Log.*` behind `BuildConfig.DEBUG`.
- [ ] T6.3 Downloads hardening: replace `BroadcastReceiver.goAsync()` BZip2 extraction with `WorkManager` `CoroutineWorker` (atomic `.tmp` extract + rename, `FileChannel.transferFrom()` loop, size/hash check) + move `DownloaderViewModel` polling off Main & `.use {}` on `Cursor`.
- [ ] T6.4 Extract `PrefsJsonListStore<T>` with per-element `runCatching` (no full-store wipe on 1 corrupt record) + atomic `@Synchronized` `NoteTranscripts` + add corruption-recovery unit tests.
- [ ] T6.5 UI2 bug fixes: `G1AssistantRoute` history persistence in ViewModel + tool `try/catch` + narrow `"invalid"` match; `UiNoteDetail` stable key on rename; `UiNoteDetailLatest` `popUpTo`; `UiTouchBar` collect `shortcutActions`; `UiNotification`/`UiNavigationSettings` `ON_RESUME` refresh; `G1TelepromptRoute` IO import cap + reset `running = false` + cleanup on dispose + `onDelete` + `"Aa"` slider; `G1Scaffold` nav-bar/IME insets; `G1Wheel` settle-only emit; `G1ApiKeysScreen` allow clearing key; `G1HomeScreen` light-mode HUD; `G1TranslateScreen` `LazyColumn`; confirmation dialogs on `G1ResetScreen` & Quick Note delete; remove redundant nested `G1Theme {}` wrappers.

## Phase 7 — Packaging, Repo Hygiene & Safe Structural Cleanup

- [ ] T7.1 Repo hygiene: untrack `.idea/planningMode.xml` + add to `.gitignore`, archive obsolete docs (`TODO.md`, `MIGRATION_STATE.md`, completed `plan/*`) into `docs/archive/`.
- [ ] T7.2 Add `gradlew` / `gradlew.bat` (Gradle 8.10.2) and `.github/workflows/android-ci.yml` (`:app:testDebugUnitTest` + `:app:lintDebug`).
- [ ] T7.3 *(Evaluate / Backlog if manual input needed)*: ABI splits (`arm64-v8a`), `proguard-rules.pro` + R8 release config, release signing config (`BUG-013`), `G1App.kt` nav-graph split, `G1DisplayManager.kt` split. *(Put `applicationId` rename and keystore creation in `BACKLOG.md` for Jordan's sign-off.)*

---

## Phase Verification Log

| Phase | Gate | Result |
|---|---|---|
| 0 | Full `:app:testDebugUnitTest` + `:app:assembleDebug` | ✅ **243 tests, 0 failures**; `assembleDebug` BUILD SUCCESSFUL |

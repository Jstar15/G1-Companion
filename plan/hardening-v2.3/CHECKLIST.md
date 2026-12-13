# Hardening v2.3 - Atomic Task Checklist

**Branch:** `hardening/v2.3`
**Base commit:** `fd8ce5f` (main, clean tree)
**Baseline unit tests:** **240 tests, 0 failures, 0 errors** (`:app:testDebugUnitTest`, exit 0, 51 result files)
**Rule:** one atomic commit per task; `[x] DONE (<sha>, <test result>)` or `[?] BACKLOG` (documented in `BACKLOG.md`).
No `[ ] TODO` may remain at the exit condition.

---

## Phase 0 - Safety Net, Shared HTTP Client & Dead Code

- [x] DONE T0.1 Create `utils/G1HttpClient.kt` singleton with `SafeProxySelector()` and migrate all 9 active `OkHttpClient` callers (keep `readTimeout(0)` for WebSockets). - `49ca1b6`, `compileDebugKotlin` BUILD SUCCESSFUL
- [x] DONE T0.2 Delete confirmed dead files (`LogMelFbankExtractor.kt`, `HomeViewModel.kt` + `MainActivity` wiring, `OsmRoadFetcher.kt` + `OsmRoadFetcherTest.kt`) and remove dead fields/unreachable `MIXED` branches/leftover `STOP_CALLER` stacktrace log. *(Keep `GeoPoint`/`GeoMath`, `MiniMapRenderer.toG1RleBytes()`, and `StandardChunkingStrategy.kt`!)* - `aa6b501`, compile GREEN
- [x] DONE T0.3 Fix `NotificationMirrorFilter.SKIPPED_CATEGORIES` (`"transport"`, `"progress"`, `"service"`, `"sys"`) + test; fix `NoteTitles.fromTranscript` dead mid-word guard + test; fix `UsageMath.accumulate` negative-delta guard + test. - `987c247`, targeted `notification.*` + `ui2.*` GREEN

## Phase 1 - C++ JNI & Audio DSP Native Safety

- [x] DONE T1.1 Harden `cpp/liblc3.cpp` (`rnNoise` `>= 480` check, `lc3_frame_samples > 0` before `uint16_t`, rate/overflow validation, null `NewByteArray`, no redundant `outBuf`) + `rnnoise/denoise.c` (`pthread_once`). - `5e9ea52`, arm64 native build OK
- [x] DONE T1.2 Harden `SentencePieceProcessorInterface.cpp` & `SentencePieceProcessorJava.java` (`DestroyNative` + `close()`, UTF-8 `ByteArray` bridge, null/empty checks). - `834c695`, native build OK. Encode-prefix bug logged as B-1
- [x] DONE T1.3 Harden `CacheContainerNative.cpp` (JNI global refs, early return on size mismatch, bounds checks, `size_t`). - `4937485`, native build OK. Dead-code status logged as B-2
- [x] DONE T1.4 Synchronize `RNNoiseHelper` & `DeepFilterNetHelper` (`@Synchronized` reset/release, chunk >19,200B, `try/finally` tensors, `isFinite()` state guard). - `3bab916`, `audio.*` + `utils.*` GREEN
- [x] DONE T1.5 `PcmMixBus` odd-byte underflow + `PcmMixBusTest`; `WavUtils` 64 KB streaming; `AudioCapturePipeline` AudioEffect leak; `CloudSilenceSuppressor` `isClosed`. - `187afbc`, `PcmMixBusTest` (9) + `WavUtilsStreamingTest` (2) GREEN

## Phase 2 - Native Lifecycle Races, ONNX Leaks & Audio Consolidation

- [x] DONE T2.1 `WalkieTalkieController.stop()` joins capture before teardown, release transcribers, negative `read()` break, locked `seenKeys`/`pendingFinals`, single `LanguageIdentifier`. - `561f67c`
- [x] DONE T2.2 `SherpaZipformerThaiTranscriber`: drain `pendingInitFrames` before `_isConnected`, `decodeLock` around decode vs release. - `a912f94`, device `short_phrases` m18 4.38% / 0 Del
- [x] DONE T2.3 `AudioRecorderService` job join + onDestroy ordering, `FOREGROUND_SERVICE_TYPE_MICROPHONE` in manifest+code, `startForegroundService`, duplicate collector fix. - `6bfb10b`
- [x] DONE T2.4 NLLB `Translator.close()` wired to `TranslationEngine.release()`, per-step tensors closed, `j==1` first token seeded with the target language id, serialized executor, `Tokenizer` clamp + `-1` language guard. - `5971ba2`
- [x] DONE T2.5 `TranscriberRegistry`, `bindAudioSettings()`, `AudioUtils.computePeakAmplitude()`, `ForegroundServiceHelper`, `processAndWriteFrame()`. - `6bfb10b`

## Phase 3 - BLE Core, Reconnect (`P0-1`), Silent Mode & Display State Machine

- [x] DONE T3.1 `G1BLEManager`: `.enqueue()` on bond/notifications, bounded `writableIncoming` + `tryEmit`, `CancellationException` rethrow, null `deviceGatt`. - `c88beae`. Hardware check deferred (B-7)
- [x] DONE T3.2 `G1Device` + `protocol.kt`: Silent Mode no longer reverted, request `Mutex`, collector/job cleanup + `manager.close()`, packet bounds/unsigned, teleprompter 16-bit length, `ProtocolBoundsTest`. - `25eb9dc`. `distanceUnit.code` (B-3) and dashboard packet type (B-4) deferred
- [x] DONE T3.3 `G1Repository`/`G1`: P0-1 auto-reconnect restores `connectedG1`+`displayManager`, `try/finally` `_isConnecting`, `@Volatile`, collector cancellation, instance scope (no `GlobalScope`), scan Handler cleanup, `sendBothParallel`. - `ad00909`. Blanket `bleTxMutex` wrap (B-5) and the non-existent `-1` timeout (B-6) deferred
- [x] DONE T3.4 `G1DisplayManager`/`DeviceTelemetry`: LEGACY-guarded `setG1`, `cancelAllModeJobs()`, mode re-check in `stopNativeMode()`, `queuedTranslateCount` drift, `splitIntoLines` delegation, telemetry labels, dashboard content+nudge on reconnect, `DeviceTelemetryWearTest`. - `dcde638`. `startModeHeartbeat()` extraction deferred as pure dedupe (B-8)

## Phase 4 - Walkie-Talkie, Translation, Speech & Voice Notes

- [ ] T4.1 Fix `CloudWhisperTranscriber` (handle `.completed` -> `onFinalPhrase`, fix line 234 English-ignore contradiction, sync `stop()`/`clearLive()`, no retry on 401/403) & `RealtimeAIClient` (sync `currentResponse`, backoff + retry cap + 401/403 abort, close old socket, check `queueSize()`).
- [ ] T4.2 Fix `TranslationEngine` (UTF-8 mojibake on line 642, exact-key `resolveLanguageName`, `removePendingPhrase` on failure/timeout, bounded sync cache) & `MlKitTranslationManager` (rethrow `CancellationException`, `.update {}`, ISO aliases `"iw"/"in"/"nb"/"fil"`, avoid per-phrase `refreshDownloadedModels()`).
- [ ] T4.3 Fix `ChunkingStrategyFactory` (route CJK/non-Thai/non-EN to `StandardChunkingStrategy`), `TranscriptStabilizer` (cancel debounce on empty + sync), and `TranslationDeduper` (exact-tail repeats + hyphenated words) + add unit tests.
- [ ] T4.4 Fix `NativeSpeechTranscriber` (stop muting `STREAM_ALARM`/`STREAM_RING`, cancel `mainHandler` callbacks in `stopInternal()`, cap `onError` retries, Thai/CJK `stripCommittedPrefix`).
- [ ] T4.5 Fix `NoteTranscriber` & `VoiceNotesViewModel` (move file I/O & WAV-header duration off Main, `try/finally` on `_transcribing`, clean up `liveNoteEngine` on failure/`onCleared()`, fix `best` sentence merging, respect offline model choice instead of silent cloud upload, fix `WavPcm` overflow) + extract `GlassesMicSessionHelper` (and wire `MIXED` in `AIAssistantViewModel`).

## Phase 5 - Navigation, Maps Mirror & HUD Rendering

- [ ] T5.1 Fix `G1NavFormat.distance` (stop dividing whole km/mi by 10), `GoogleMapsNotificationParser` (strip ETA before `inferTurnIcon`, word-boundary maneuver regex, comma-decimal / thousands-separator distances), `GoogleMapsNotificationListener` (channel-agnostic removal), `GoogleMapsAccessibilityService` (clear `lastPublishedDest`, `flattenToShortString`) + add unit tests.
- [ ] T5.2 Fix GPS/IMU battery drain & Own-Nav preservation (`G1App.kt` `isOwnNavigating` guards + active-nav GPS gating instead of `isMapsMirrorEnabled` pref; `NavigateViewModel` unregister IMU when unused, fix `isLocationActive` latch, `runCatching` external intents, recycle `lensBmp` & clear tile cache in `onCleared()`).
- [ ] T5.3 Fix `TileMiniMapFetcher` (zoom-17 `x`/`y` scaling or default zoom 16, `try/finally` bitmap recycle), `NavigationMotionFilter.shortestAngleDelta` (remove `-100f` sentinel bug), `GeoMath.offset` (`coerceIn(-1.0, 1.0)`), cooperative OkHttp cancellation + Nominatim rate limit, and `G1BitmapRenderer` bulk `getPixels()` + `yPos >= 0f`.

## Phase 6 - App Lifecycle, Security, Downloads & UI2 Polish

- [ ] T6.1 Add `G1Application : Application()` owning `G1Repository` (fixes config-change split-brain), hoist `DeviceSettingsViewModel` once, and promote `WalkieTalkieController` to a `ViewModel`.
- [ ] T6.2 Security hardening: `EncryptedSharedPreferences` for `api_key` (with migration), `android:allowBackup="false"` + `POST_NOTIFICATIONS` in manifest, invert `BuildConfig.OPENAI_API_KEY` to opt-in `-PDEV_EMBED_KEY`, gate transcript/speech `Log.*` behind `BuildConfig.DEBUG`.
- [ ] T6.3 Downloads hardening: replace `BroadcastReceiver.goAsync()` BZip2 extraction with `WorkManager` `CoroutineWorker` (atomic `.tmp` extract + rename, `FileChannel.transferFrom()` loop, size/hash check) + move `DownloaderViewModel` polling off Main & `.use {}` on `Cursor`.
- [ ] T6.4 Extract `PrefsJsonListStore<T>` with per-element `runCatching` (no full-store wipe on 1 corrupt record) + atomic `@Synchronized` `NoteTranscripts` + add corruption-recovery unit tests.
- [ ] T6.5 UI2 bug fixes: `G1AssistantRoute` history persistence in ViewModel + tool `try/catch` + narrow `"invalid"` match; `UiNoteDetail` stable key on rename; `UiNoteDetailLatest` `popUpTo`; `UiTouchBar` collect `shortcutActions`; `UiNotification`/`UiNavigationSettings` `ON_RESUME` refresh; `G1TelepromptRoute` IO import cap + reset `running = false` + cleanup on dispose + `onDelete` + `"Aa"` slider; `G1Scaffold` nav-bar/IME insets; `G1Wheel` settle-only emit; `G1ApiKeysScreen` allow clearing key; `G1HomeScreen` light-mode HUD; `G1TranslateScreen` `LazyColumn`; confirmation dialogs on `G1ResetScreen` & Quick Note delete; remove redundant nested `G1Theme {}` wrappers.

## Phase 7 - Packaging, Repo Hygiene & Safe Structural Cleanup

- [ ] T7.1 Repo hygiene: untrack `.idea/planningMode.xml` + add to `.gitignore`, archive obsolete docs (`TODO.md`, `MIGRATION_STATE.md`, completed `plan/*`) into `docs/archive/`.
- [ ] T7.2 Add `gradlew` / `gradlew.bat` (Gradle 8.10.2) and `.github/workflows/android-ci.yml` (`:app:testDebugUnitTest` + `:app:lintDebug`).
- [ ] T7.3 *(Evaluate / Backlog if manual input needed)*: ABI splits (`arm64-v8a`), `proguard-rules.pro` + R8 release config, release signing config (`BUG-013`), `G1App.kt` nav-graph split, `G1DisplayManager.kt` split. *(Put `applicationId` rename and keystore creation in `BACKLOG.md` for Jordan's sign-off.)*

---

## Phase Verification Log

| Phase | Gate | Result |
|---|---|---|
| 0 | Full `:app:testDebugUnitTest` + `:app:assembleDebug` | PASS - 243 tests, 0 failures; `assembleDebug` BUILD SUCCESSFUL |
| 1 | Full `:app:testDebugUnitTest` + `:app:assembleDebug` | PASS - 254 tests, 0 failures; all 4 ABIs built |
| 1 | Audio Lab device baseline (Pixel 7) | PASS - `quiet_set1_m00` onnx 39.88% CER / 2.65 ms / 100% sent (baseline 41.69% / 3.37 ms); `short_phrases` zipformer m18 4.38% CER, 0 Del, 12 phrases; m27 5.84% CER, 0 Del, 12 phrases (champion parity) |
| 2 | Full `:app:testDebugUnitTest` + `:app:assembleDebug` | PASS - 254 tests, 0 failures |
| 2 | Audio Lab device baseline (Pixel 7) | PASS - `short_phrases` zipformer m18 4.38% CER, 0 Del, 12 phrases after the transcriber change |
| 3 | Full `:app:testDebugUnitTest` + `:app:assembleDebug` | PASS - 266 tests, 0 failures; all 4 ABIs built |
| 3 | G4 real G1 BLE check | NOT RUN - no G1 glasses paired; see B-7 and HANDOFF hardware matrix |

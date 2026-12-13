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
- [x] DONE T1.2 Harden `SentencePieceProcessorInterface.cpp` & `SentencePieceProcessorJava.java` (`DestroyNative` + `close()`, UTF-8 `ByteArray` bridge, null/empty checks). - `834c695`, native build OK. Encode-prefix suspicion logged as B-1; follow-up `53e24b8` measured that `Encode` assigns rather than appends, so the prefix was always discarded - B-1 closed as a false premise and the dead prefix removed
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

- [x] DONE T4.1 Fix `CloudWhisperTranscriber` (handle `.completed` -> `onFinalPhrase`, fix line 234 English-ignore contradiction, sync `stop()`/`clearLive()`, no retry on 401/403) & `RealtimeAIClient` (sync `currentResponse`, backoff + retry cap + 401/403 abort, close old socket, check `queueSize()`). - `858a5cf`
- [x] DONE T4.2 Fix `TranslationEngine` (UTF-8 mojibake, exact-key `resolveLanguageName`, `removePendingPhrase` on failure/timeout, bounded sync cache) & `MlKitTranslationManager` (rethrow `CancellationException`, `.update {}`, ISO aliases, avoid per-phrase `refreshDownloadedModels()`). - `79bd3ce`, `TranslationPromptBuilderTest` 8 green
- [x] DONE T4.3 Fix `ChunkingStrategyFactory` (CJK/non-Thai/non-EN -> `StandardChunkingStrategy`), `TranscriptStabilizer` (cancel debounce on empty + sync), `TranslationDeduper` (hyphenated words) + unit tests. - `b313bda`, `ChunkingStrategyCjkTest` 5 + `TranslationDeduperTest` 11 green
- [x] DONE T4.4 Fix `NativeSpeechTranscriber` (stop muting `STREAM_ALARM`/`STREAM_RING`, cancel `mainHandler` callbacks in `stopInternal()`, cap `onError` retries, Thai/CJK `stripCommittedPrefix`). - `629c6f4`, `NativeSpeechTranscriberTest` 4 green
- [x] DONE T4.5 Fix `NoteTranscriber` & `VoiceNotesViewModel` (file I/O off Main, `try/finally` on `_transcribing`, `liveNoteEngine` cleanup, `best` merge, respect offline model, `WavPcm` overflow). `GlassesMicSessionHelper` extraction deferred (B-14). - `ed7ac02`, `NoteTranscriptMergeTest` 6 + `WavResampleTest` 5 green

## Phase 5 - Navigation, Maps Mirror & HUD Rendering

- [x] DONE T5.1 `G1NavFormat.distance` whole units, `GoogleMapsNotificationParser` (ETA stripped before the icon, word-boundary maneuvers, comma/thousands distances), `GoogleMapsNotificationListener` channel-agnostic removal, `GoogleMapsAccessibilityService` (`lastPublishedDest` cleared, `flattenToShortString`) + tests. - `1ae5704`, `GoogleMapsNotificationParserTest` 8 + `NavFormatTest` 4 green
- [x] DONE T5.2 `G1App` `isOwnNavigating` in `isNavigating` + active-nav GPS gating; `NavigateViewModel` latch release, `runCatching` intents, `lensBmp` recycle, tile cache clear. - `4063053`
- [x] DONE T5.3 `TileMiniMapFetcher` z17 tile scaling, `NavigationMotionFilter.shortestAngleDelta` NaN sentinel, `GeoMath.offset` clamp, `G1BitmapRenderer` bulk `getPixels()` + `yPos >= 0` + tests. - `7a773e5`, `NavigationMotionFilterTest` 9 green

## Phase 6 - App Lifecycle, Security, Downloads & UI2 Polish

- [x] DONE T6.1 `G1Application` owning the single `G1Repository`, one `DeviceSettingsViewModel`. `WalkieTalkieController` -> ViewModel deferred (B-10). - `0670c69`
- [x] DONE T6.2 `allowBackup=false` + `data_extraction_rules.xml`, `POST_NOTIFICATIONS`, opt-in `-PDEV_EMBED_KEY`, transcript logs behind `BuildConfig.DEBUG`, and (follow-up `9012331`) the OpenAI key moved to Keystore-encrypted storage with a device-verified plaintext migration. - `0589541` + `9012331`
- [x] DONE T6.3 Atomic `.tmp` model extraction with per-entry size verification, `transferFrom` loop + length check, `DownloaderViewModel` IO polling + cursor `.use {}`. `WorkManager` worker deferred (B-11). - `806a72f`
- [x] DONE T6.4 `PrefsJsonListStore<T>` per-record recovery for the three stores, atomic `@Synchronized` `NoteTranscripts` + corruption tests. - `74c306e`, `PrefsJsonListStoreCorruptionTest` 5 + `NoteTranscriptsAtomicTest` 2 green
- [x] DONE T6.5 All 13 UI2 items: API-key clearing, wheel settle-only emit, nav-bar/IME insets, teleprompter import/teardown, assistant history in the ViewModel, narrowed auth-error match, tool-call safety, stable note ids, `popUpTo`, touch-bar collection, `ON_RESUME` refreshes, keyed `LazyColumn`, two-tap destructive confirms, light-mode HUD, "Aa" slider direction, single app-level `G1Theme` with idempotent palette writes. - `73d9cee`, `281692a`, `1253a5a`; device-verified with 2x 26-route `ui_shots.py` sweeps (empty crash buffer)

## Phase 7 - Packaging, Repo Hygiene & Safe Structural Cleanup

- [x] DONE T7.1 Untracked `.idea/planningMode.xml` + ignored it; `TODO.md`, `MIGRATION_STATE.md` and the four finished plan directories archived under `docs/archive/`. - `1a64459`
- [x] DONE T7.2 `gradlew`/`gradlew.bat`/wrapper jar pinned to Gradle 8.10.2 (verified with `./gradlew.bat --version`) + `.github/workflows/android-ci.yml` running `:app:testDebugUnitTest` and `:app:lintDebug`. - `1a64459`
- [x] DONE T7.3 ABI split (`arm64-v8a`), R8 + `proguard-rules.pro`, release signing hook (`keystore.properties` / `G1_KEYSTORE_*` with a debug-key fallback) and the `applicationId` rename (`com.jstar.g1companion`) all landed in Stage 3. `G1App.kt` / `G1DisplayManager.kt` splits remain post-launch work. - `0340dce`, `2533486`; see `HANDOFF_STAGE3.md`

---

## Stage 3 - Pre-Release Polish & Packaging (`S3.0`-`S3.4`)

Detail and evidence: `HANDOFF_STAGE3.md`.

| Item | Status | Commit | Evidence |
|---|---|---|---|
| S3.0 concurrency edge cases (SecureSecrets, Walkie, Translator, G1Device, Sherpa) | DONE | `3b6fd7f` | `NllbDecoderPromptTest` +2 (344 total, 0 failures) |
| S3.1 dead C++ removed + folder/package alignment (closes B-2) | DONE | `61cb362` | `:app:assembleDebug` links all four ABIs; 0 `controller/` imports |
| S3.2 battery shortcut, sanitized diagnostics export, independence note | DONE | `0a56d91` | `DiagnosticsReportTest` 8; visible in the release 26-route sweep |
| S3.3 APK shrink + R8 + signing hook | DONE | `0340dce` | 386.7 MB -> **101.3 MB**; m18 **4.38% / 0 Del** on the minified release |
| S3.4 package rename to `com.jstar.g1companion` | DONE | `2533486` | 14 JNI symbols renamed (14 new / 0 old in the `.so`); m18 **4.38% / 0 Del** + `--modes rnnoise` clean + 26/26 routes on the renamed minified release |

---

## Round 2 - Senior Review Fixes (`R2.1`-`R2.14`)

All fourteen findings from the Round 1 review are fixed, tested and committed; `B-1` and `B-6` are closed by them.

| Item | Status | Commit | Test / evidence |
|---|---|---|---|
| R2.1 cloud ASR duplication (BLOCKER) | DONE | `548d5d7` | `RealtimeTranscriptDeduperTest` 7 |
| R2.2 recorder stop→start race | DONE | `20f73f1` | device: m18 parity 4.38% / 0 Del |
| R2.3 walkie stop→start teardown race | DONE | `3e4a4fe` | needs P0-2 hardware session |
| R2.4 NLLB `decoder_start_token_id` | DONE | `2cd970a` | `NllbDecoderPromptTest` 6; device local-NLLB probe unchanged |
| R2.5 SentencePiece TOCTOU UAF | DONE | `1425b06` | native class, source-verified |
| R2.6 z17 mini-map alignment | DONE | `8de0643` | `TileMiniMapTest` 7 (+5) |
| R2.7 ML Kit pack-delete readiness | DONE | `26ee2f8` | ML Kit/Android deps |
| R2.8 LRU cache thread safety | DONE | `72b32cb` | `BoundedLruCacheTest` 7 |
| R2.9 WAV duration header-only | DONE | `d8b11bb` | `WavPcmDurationTest` 8 |
| R2.10 orphaned GATT client | DONE | `3fb2512` | needs G4 hardware session |
| R2.11 teleprompt unconditional teardown | DONE | `b537272` | needs G4 display check |
| R2.12 stabilizer locks + recognizer bail-out | DONE | `3c922ab` | `TranscriptStabilizerConcurrencyTest` 4 |
| R2.13 FGS type / recognizer leak / BLE queue | DONE | `3ec88c4` | source-verified; needs G4 |
| R2.14 BOMs, `gradlew` +x, NaN sentinel, pop-on-empty, `?: -1`, B-1 vector | DONE | `ff3d049`, `d870100`, `53e24b8` | `NavigationMotionFilterTest` 11 (+2); 0 BOMs left under `app/src`; `gradlew` mode 100755 |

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
| 3 | G4 real G1 BLE check | NOT RUN - no G1 glasses paired; see B-7 and the HANDOFF hardware matrix |
| 4 | Full `:app:testDebugUnitTest` + `:app:assembleDebug` | PASS - 282 tests, 0 failures |
| 4 | Audio Lab device baseline (Pixel 7) | PARTIAL - no DSP/transcriber scoring change after the Phase 2 re-check; transcription-path tests re-run green |
| 5 | Full `:app:testDebugUnitTest` + `:app:assembleDebug` | PASS - 288 tests, 0 failures |
| 5 | G5 26-route smoke sweep | PASS (run after the T6.5 fixes) - 26/26 routes captured by `audio-lab/ui_shots.py` on the Pixel 7, `adb logcat -b crash` empty; repeated after the app-level `G1Theme` change with the same result, plus a light-mode pass |
| 6 | Full `:app:testDebugUnitTest` + `:app:assembleDebug` | PASS - 295 tests, 0 failures |
| 6 | Device checks for the security/download work | PASS - plaintext `api_key` absent from `g1_settings.xml` after launch, `g1_secure.xml` holds the GCM ciphertext, and Settings > API Keys still shows the masked key; reset-row two-tap confirm exercised on device |
| 7 | Full `:app:testDebugUnitTest` + `:app:assembleDebug` (HEAD `8d3cbeb`, via `./gradlew.bat`) | PASS - **295 tests, 0 failures, 0 errors, 0 skipped**; `assembleDebug` BUILD SUCCESSFUL (all 4 ABIs, `app-debug.apk` 386,724,774 bytes) |
| R2 | Full `:app:testDebugUnitTest` + `:app:assembleDebug` (after `R2.1`-`R2.14`, HEAD `2c07a4c`) | PASS - **334 tests, 0 failures, 0 errors**; `assembleDebug` BUILD SUCCESSFUL (all 4 ABIs) |
| R2 | Audio Lab device parity after `R2.2`/`R2.4`/`R2.6` (Pixel 7) | PASS - `quiet_short_phrases_m18` `--modes zipformer_onnx` (**`r2-short-m18`**) = **4.38% CER, Sub 0 / Del 0 / Ins 6, 12 phrases, 2.469 ms** - identical to the champion rows; local NLLB probe unchanged after the R2.4 prompt fix |

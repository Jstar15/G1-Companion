# Hardening v2.3 — Backlog / Deferred Items

Anything discovered but **not** fixed in the current atomic commit lives here: bugs, refactor
opportunities, risky/ambiguous changes, and items that require manual human input (keystore,
`applicationId` rename, physical G1 glasses / Pixel 7 hardware).

Format per entry:

```
## [B-n] <short title>
- **Discovered during:** T<x.y>
- **Severity:** critical / high / medium / low
- **Files:** path:line
- **Why deferred:** unsure / needs hardware / needs sign-off / out of scope for atomic task
- **Options:** ...
```

---

## [B-1] RESOLVED (`53e24b8`) - the 1024-element encode prefix was a false premise
- **Discovered during:** T1.2, resolved after T7 close-out
- **Severity:** none (was recorded as high)
- **Files:** `app/src/main/cpp/sentencepiece/src/SentencePieceProcessorInterface.cpp` (`encodeNative`)
- **Original claim:** `SentencePieceProcessor::Encode` appends, so `std::vector<int> ids(1024, 0)` put 1024 zero tokens in front of every sentence fed to the local NLLB encoder.
- **Measured:** `Encode` **assigns** the vector. A probe that encodes the same string twice (into a 1024-zero vector and into an empty one) reports the same id count every time (7/4/4/8/5 for a five-phrase Thai batch), and two full APKs built with and without the prefix produce byte-identical NLLB translations on the Pixel 7:
  - `ฉันต้องการไปสถานีรถไฟ` → "I want to go to the train station."
  - `ราคาเท่าไหร่` → "How much is it?"
  - `ช่วยเปิดไฟหน่อย` → "Please open the file." *(model limitation, identical in both builds)*
  - `พรุ่งนี้ฝนจะตกไหม` → "Will it rain tomorrow?"
  - `ขอบคุณมากสำหรับความช่วยเหลือ` → "Thank you very much for your help."
- **Action taken:** the vector is empty (cheaper than 1024 zeros) with a comment recording the measurement, plus a DEBUG log of the id count.
- **New tooling:** `AudioBenchmarkRunner.runLocalTranslateBatch()` + `--es benchmark_local_translate_json <file>` give the Audio Lab a headless local-NLLB path, so future tokenizer/decoder/cache-mode questions are measurable instead of requiring manual UI tapping.
- **Options:** (a) `std::vector<int> ids; ids.reserve(...)` — one-line fix, needs the A/B above. (b) Leave it and disable local NLLB if the output is confirmed unusable.

## [B-2] `CacheContainerNative.cpp` has no Java counterpart (dead native code)
- **Discovered during:** T1.3
- **Severity:** low
- **Files:** `app/src/main/cpp/sentencepiece/src/CacheContainerNative.cpp`
- **Detail:** The JNI symbols target `com.jstar.g1companion.translator.CacheContainerNative`, which does not exist in `app/src/main/java`. The file is compiled into `liblc3.so` but can never be called. It was hardened in T1.3 as instructed, but deleting it would remove ~200 lines of unreachable code.
- **Why deferred:** Deleting compiled native code was out of scope for T1.3 (hardening) and the file is referenced by `CMakeLists.txt`.
- **Options:** Delete the file and its `CMakeLists.txt` entry, or keep it if a future NLLB cache path needs it.

## [B-3] `NavigateTurnInfoPacket` distance-unit byte is hand-written
- **Discovered during:** T3.2
- **Severity:** medium
- **Files:** `app/src/main/java/com/example/fahrplan/core/protocol.kt:1076-1110`
- **Detail:** The frame writes a literal `0x0A` at byte 8 and `0x00` at byte 9. `G1DistanceUnit` carries a `code` (`METERS 0x0001`, `KILOMETERS 0x0002`, `FEET 0x0003`, `MILES 0x0004`) that is never used. The plan asked for `distanceUnit.code`, but the wire layout is not documented anywhere in the repo and guessing would change what the lens renders.
- **Why deferred:** needs hardware + a protocol capture (the current literal works on FW 1.6.6 for all units, so the field may not be the unit at all).
- **Options:** (a) Capture a ride with Google Maps with km and mi cues and diff the bytes. (b) Leave as-is.

## [B-4] `DashboardSettingsPacket` reuses `OutgoingPacketType.SET_DISPLAY_SETTINGS`
- **Discovered during:** T3.2
- **Severity:** low/medium
- **Files:** `app/src/main/java/com/example/fahrplan/core/protocol.kt:1185+`
- **Detail:** The dashboard settings packet is typed as `SET_DISPLAY_SETTINGS` (0x26), so its response is matched against a pending display-height request. There is no dedicated `DASHBOARD_SETTINGS` enum value.
- **Why deferred:** adding the value also needs an `IncomingPacketType` mapping and a response parser; without hardware to confirm the response opcode this would create an unmatched-response path.
- **Options:** (a) Add `DASHBOARD_SETTINGS` + a response type once a capture exists. (b) Leave the shared type (responses are fire-and-forget today).

## [B-5] Not every BLE TX path goes through `bleTxMutex`
- **Discovered during:** T3.3
- **Severity:** medium
- **Files:** `app/src/main/java/com/example/fahrplan/core/G1.kt`
- **Detail:** `sendBothSequential`/`sendRightAck`/`displayBitmap`/the teleprompter/navigate chunk paths take `bleTxMutex`, but ~15 one-shot helpers (`stopDisplaying`, `setSilentMode`, `setMicrophoneHeadLift`, dashboard sends, teleprompter page/tick, …) send directly. Wrapping them is *not* a mechanical change: `kotlinx.coroutines.sync.Mutex` is not reentrant, and several of these helpers are called from inside parts of `wakeAndInitSession`/`startNativeTeleprompt` that already hold it, so a blanket wrap would deadlock on hardware.
- **Why deferred:** no G1 glasses are connected, so a deadlock or dropped-packet regression could not be detected. `sendBothParallel` was extracted, which makes a later, careful pass much smaller.
- **Options:** (a) Wrap only the leaf helpers that are provably never called under the lock (audit each call site; needs hardware for G4). (b) Replace the Mutex with a reentrant lock/actor-based TX queue.

## [B-6] RESOLVED (`d870100`) - `startNativeEvenAI` timeout fallback
- **Discovered during:** T3.3, resolved in Round 2
- **Severity:** low (was)
- **Files:** `app/src/main/java/com/example/fahrplan/core/G1.kt:738-740`
- **Original claim:** a `-1` timeout default was missing in `startNativeEvenAI`. No `-1` literal appeared there; the actual defect was the opposite — `lState`/`rState` fell back to `0` when a `WakeSync` request timed out.
- **Why it mattered:** `0` is the clean-state value, so a stem that never answered looked "already clean" and the loop skipped `setSilentMode(false)`/`stopDisplaying()`, leaving the glasses in a stale state (often Silent Mode) when the Even AI session started.
- **Fix:** both fall back to `-1` now, matching `startNativeTeleprompt()`, which already encoded "no answer" that way. Verified by source review; the confirmation needs the G4 hardware matrix.

## [B-7] Hardware verification deferred (G3/G4/G5)
- **Discovered during:** T3.x (and applies to Phase 1–3 changes)
- **Severity:** high (merge gate, not a code defect)
- **Files:** `HANDOFF_FOR_REVIEW.md` → "Hardware Tests Needed Before Merge"
- **Detail:** A Pixel 7 is connected (Audio Lab baselines were run), but **no Even Realities G1 glasses are paired**. Every Phase 3 change (Silent Mode, reconnect, mode switching, FGS microphone type) is therefore source-verified only.
- **Why deferred:** needs the physical G1 pair.
- **Options:** Run the G4 matrix from `HANDOFF_FOR_REVIEW.md` before merging to `main`.

## [B-8] `startModeHeartbeat()` extraction not done
- **Discovered during:** T3.4
- **Severity:** low
- **Files:** `app/src/main/java/com/example/fahrplan/core/G1DisplayManager.kt`
- **Detail:** Pure dedupe of the three keep-alive loops inside `startNativeTranslateMode` / `Transcribe` / `Navigate`. The functional fixes for T3.4 landed (`cancelAllModeJobs`, mode re-checks, LEGACY guards).
- **Why deferred:** cosmetic refactor of hardware-timing code with no test coverage; not worth the risk without the glasses.
- **Options:** Extract in the T7.3 `G1DisplayManager` split, where the per-mode controllers own their heartbeat anyway.

## [B-9] RESOLVED (`9012331`) - `api_key` now Keystore-encrypted
- **Discovered during:** T6.2, resolved after T7 close-out
- **Severity:** high (was)
- **Files:** new `utils/SecureSecrets.kt`; `SettingsViewModel.kt`, `NoteTranscriber.kt`, `VoiceNotesViewModel.kt` (2 sites), `AudioBenchmarkRunner.kt`
- **Resolution:** AES-256-GCM key in the Android Keystore seals the key into a new `g1_secure.xml`. `migrateLegacyApiKey()` moves a plaintext `api_key` out of `g1_settings` and deletes it there (no existing prefs file renamed, so the plan's invariant holds). Every reader goes through `SecureSecrets`; a decryption failure degrades to "no key" instead of crashing.
- **Device evidence (Pixel 7, upgrade in place):** before - `g1_settings.xml` held the plaintext key; after launch - plaintext absent, `g1_secure.xml` holds `api_key_cipher` (`<b64 iv>:<b64 ciphertext>`), and Settings > API Keys still renders `sk-...dMAA`, i.e. decryption works.
- **Remaining:** none. A future optional hardening is `setUserAuthenticationRequired(true)`, which would break headless cloud transcription after a reboot until unlock.

## [B-10] `WalkieTalkieController` is still a plain controller, not a ViewModel
- **Discovered during:** T6.1
- **Severity:** medium
- **Files:** `app/src/main/java/com/example/fahrplan/viewmodel/WalkieTalkieController.kt`
- **Detail:** T6.1's `G1Application` + application-scoped repository landed, and the controller's teardown is now safe (T2.1), but converting it into a ViewModel changes who owns its scope and how the walkie screen keeps it across configuration changes.
- **Why deferred:** the conversion cannot be validated without a real two-person walkie session (P0-2), and a mistake would strand the microphone or the glasses translation session.
- **Options:** Promote to `AndroidViewModel` with `viewModelScope`, keep the teardown scope, then run the P0-2 walkie test from PRODUCTION_READINESS.

## [B-11] Model download finalisation still uses `BroadcastReceiver.goAsync()` - **confirmed ANR (S3.3)**
- **Discovered during:** T6.3, reproduced on a real download in S3.3
- **Severity:** HIGH (raised from medium - now measured, not theoretical)
- **Files:** `app/src/main/java/com/example/fahrplan/download/ModelDownloadReceiver.java`
- **Detail:** The extraction runs against a staging directory, verifies every entry and swaps atomically (so a kill cannot leave a corrupt model), but it still runs inside `goAsync()` rather than a `WorkManager` `CoroutineWorker`. **Measured on the Pixel 7 with the minified release APK (S3.3):** downloading `sherpa-onnx-zipformer-thai-2024-06-20.tar.bz2` (149.8 MB) produced `ANR in com.jstar.g1companion / Reason: Broadcast of Intent { act=android.intent.action.DOWNLOAD_COMPLETE ... ModelDownloadReceiver }` while the archive decompressed. The extraction still finished ("Extracted Offline Thai (Zipformer ONNX) INT8 bundle") and the model shows "Ready", so it is recoverable, but the user sees an "app isn't responding" dialog on a normal action.
- **Why deferred:** needs the `androidx.work` dependency plus a device run; this was explicitly out of scope for S3.0-S3.4 (the review's triage kept B-11 for v2.4).
- **Options:** (a) **Recommended for v2.4:** `androidx.work` foreground `CoroutineWorker` that runs the (already atomic) extraction, with a notification channel; the receiver just enqueues. (b) Move the work into a foreground service using the existing `ForegroundServiceHelper`. (c) Keep `goAsync()` and accept the ANR dialog.

## [B-12] RESOLVED (`281692a`, `1253a5a`) - T6.5 UI2 polish
- **Discovered during:** T6.5, resolved after T7 close-out
- **Severity:** medium (was)
- **Detail:** All 13 sub-items are done:
  1. `AIAssistantViewModel` owns assistant history (session start on listen, persist on stop and in `onCleared`, `assistantHistory` StateFlow) - chats started from the chat route now appear in the list.
  2. Tool calls wrapped in `runCatching` and always answered (`{"error":...}`), so a failed search no longer leaves the model waiting.
  3. `friendlyError` matches `invalid_api_key` / `invalid api key` / `incorrect api key` / `401` instead of a bare `contains("invalid")`.
  4. Quick-note identity is `noteStableId()` (file mtime), applied to rows, the detail lookup, the latest redirect and play/delete; a rename no longer pops the user out of the detail screen.
  5. `UiNoteDetailLatest` uses `popUpTo(inclusive)` + `launchSingleTop`.
  6. `UiTouchBar` collects `shortcutActions` (picked actions re-render).
  7. `ON_RESUME` refresh for `UiNotification` and `UiNavigationSettings` (`rememberResumeTick`).
  8. `G1TranslateScreen` uses a keyed `LazyColumn` with `animateScrollToItem`.
  9. Destructive reset rows and the Quick Note delete icon require a second tap (armed state, 4 s auto-disarm).
  10. `G1HomeScreen` resolves the HUD artwork through `G1Appearance.isLight()` (system mode now gets light artwork on a light phone).
  11. Teleprompt "Aa" slider inverted so right = larger type.
  12. Teleprompt import off Main + 256 K cap, `running = false` at script end, dispose teardown (earlier commit `73d9cee`).
  13. Nested `G1Theme` churn addressed structurally: one app-level `G1Theme` in `G1App` plus idempotent `G1Colors.apply*()` (the 36 per-screen wrappers remain but are now no-ops). The purely textual removal of those wrappers was not worth 36 files of churn.
- **Device evidence (Pixel 7):** 26/26 routes captured by `audio-lab/ui_shots.py` twice (before and after the theme change), `adb logcat -b crash` empty both times, contact sheet regenerated; the armed reset row was tapped on device (shows "Confirm", auto-disarms after 4 s); light system mode renders the whole app light with the light HUD artwork.

## [B-13] T7.3 packaging items need sign-off
- **Discovered during:** T7.3
- **Severity:** high (release gate)
- **Files:** `app/build.gradle.kts`, new `app/proguard-rules.pro`, keystore, `applicationId`
- **Detail:**
  - **`applicationId` rename** (`com.jstar.g1companion` → e.g. `com.g1companion.app`) — the plan itself says to put this in BACKLOG for Jordan's sign-off; it invalidates installed test data and every deep link.
  - **Keystore + release signing** (`BUG-013`) — needs the keystore file and its passwords, which must never be committed.
  - **ABI splits / `abiFilters arm64-v8a`** — removes ~250 MB from the APK but drops x86/x86_64 emulator support; harmless for the Pixel 7, so it needs a decision on whether an emulator build is still wanted.
  - **R8 minify + `proguard-rules.pro`** — the keep rules for JNI (`Cpp`, `SentencePieceProcessorJava`, Sherpa-ONNX, ONNX Runtime, ML Kit, Nordic BLE) can only be validated by running the **release** APK on hardware (G2/G3/G4 on a minified build). A missed rule breaks audio or BLE only in release.
  - **`G1App.kt` (1,799 LOC) nav-graph split** and **`G1DisplayManager.kt` (1,136 LOC) per-mode controller split** — large mechanical refactors of hardware-timing code that need the same hardware matrix.
- **Why deferred:** signing material and the `applicationId` are human decisions, and R8/ABI changes are unverifiable without a release-hardware run.
- **Options:** Reviewer decides: (a) ship v2.3 as an internally-tested hardening build, keep packaging for v2.4; (b) do ABI splits + R8 in a dedicated PR with a hardware session; (c) schedule the two god-class splits separately.

## [B-14] `GlassesMicSessionHelper` extraction (T4.5)
- **Discovered during:** T4.5
- **Severity:** medium
- **Files:** `viewmodel/LiveTranslationViewModel.kt`, `viewmodel/LiveTranscriptionViewModel.kt`, `viewmodel/AIAssistantViewModel.kt`
- **Detail:** The four-times-duplicated glasses-mic start / first-packet / rollback flow is still inline in the three ViewModels. T4.5's correctness fixes landed (`ed7ac02`), including the MIXED/mic ordering already fixed in `49a8952`.
- **Why deferred:** the helper owns the mic start/rollback path for every audio source; extracting it touches all three ViewModels and can only be validated with the glasses streaming (G3 mic matrix: Phone / Bluetooth / G1 / Mixed).
- **Options:** Extract after a G3 hardware session, then re-run the Mixed immediate-start check (`49a8952`) explicitly.

## [B-15] RESOLVED (`0bb2329`) - status-bar icons are readable in Bright Mode
- **Discovered during:** T6.5 verification (light-mode screenshot)
- **Severity:** low (was)
- **Files:** `app/src/main/java/com/example/fahrplan/MainActivity.kt`
- **Detail:** In Bright Mode the status-bar clock/battery stayed white on a near-white background because nothing set the system-bar appearance.
- **Fix:** `applySystemBarAppearance()` resolves the palette (explicit light/dark, or the phone's night-mode configuration for `"system"`) and sets `isAppearanceLightStatusBars` / `isAppearanceLightNavigationBars`; it runs in `onCreate` and on every `onResume`, so a change made on the Theme screen or by the phone's dark-mode toggle is picked up.
- **Evidence:** Pixel 7 with night mode off renders dark, readable status-bar icons (`docs/ui-shots/ui_home_light_sysbars.png`); dark mode still shows light icons.
## [B-16] Third-party native libraries are still 4 KB page aligned
- **Discovered during:** post-Stage-3 device testing (Android's "This app isn't 16 KB-compatible" dialog)
- **Severity:** medium (blocks Android 15/16 devices configured with 16 KB pages; the Pixel 7 only warns)
- **Files:** `app/build.gradle.kts` dependencies, `app/src/main/cpp/CMakeLists.txt`
- **Detail:** Our own libraries (`liblc3.so`, `libsentencepiece*.so`) are now linked with `-Wl,-z,max-page-size=16384` - verified in the release APK: every LOAD segment of `liblc3.so` is `0x4000`. The prebuilt `.so` files inside third-party AARs are still 4 KB aligned: `libonnxruntime.so`, `libonnxruntime4j_jni.so`, `libonnxruntime_extensions4j_jni.so`, `libsherpa-onnx-jni.so`, `libtask_audio_jni.so`, `libvad_jni.so`, `liblanguage_id_l2c_jni.so`, `libtranslate_jni.so`, `libandroidx.graphics.path.so`.
- **Why deferred:** each needs a dependency bump to a version whose AAR ships 16 KB-aligned binaries (ONNX Runtime >= 1.20, newer sherpa-onnx, newer TensorFlow Lite, ML Kit). That is an upgrade with its own ASR/translation regression risk, so it belongs in a dedicated change with an Audio Lab re-baseline.
- **Options:** (a) upgrade ONNX Runtime + sherpa-onnx first (both are pinned by us), then TFLite/ML Kit; (b) verify on a 16 KB emulator image before merging.
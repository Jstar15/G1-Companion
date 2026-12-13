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

## [B-1] SentencePiece encode appends to a pre-filled 1024-element vector
- **Discovered during:** T1.2
- **Severity:** high (local NLLB translation input)
- **Files:** `app/src/main/cpp/sentencepiece/src/SentencePieceProcessorInterface.cpp` (`encodeNative`), `app/src/main/java/com/example/fahrplan/translator/Tokenizer.kt`
- **Detail:** `SentencePieceProcessor::Encode(input, std::vector<int>*)` **appends**; it does not clear. `encodeNative` passes `std::vector<int> ids(1024, 0)`, so every encode returns 1024 zeros followed by the real token ids, and `Tokenizer.tokenize()` then adds 1 and remaps `1 -> 3`. The local NLLB encoder is therefore fed ~1024 bogus BOS-like tokens before the sentence.
- **Why deferred:** Removing the prefix changes the token stream that the local NLLB path feeds to the model. It needs a device A/B (translate a fixed sentence with both builds and compare output) before shipping; T1.2 was a pure safety change.
- **Options:** (a) `std::vector<int> ids; ids.reserve(...)` — one-line fix, needs the A/B above. (b) Leave it and disable local NLLB if the output is confirmed unusable.

## [B-2] `CacheContainerNative.cpp` has no Java counterpart (dead native code)
- **Discovered during:** T1.3
- **Severity:** low
- **Files:** `app/src/main/cpp/sentencepiece/src/CacheContainerNative.cpp`
- **Detail:** The JNI symbols target `com.example.fahrplan.translator.CacheContainerNative`, which does not exist in `app/src/main/java`. The file is compiled into `liblc3.so` but can never be called. It was hardened in T1.3 as instructed, but deleting it would remove ~200 lines of unreachable code.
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

## [B-6] "`startNativeEvenAI` timeout `-1`" — no such timeout exists
- **Discovered during:** T3.3
- **Severity:** low
- **Files:** `app/src/main/java/com/example/fahrplan/core/G1.kt:726`
- **Detail:** The plan asks to fix a `-1` timeout default in `startNativeEvenAI`; the current code uses explicit `400L`/`250L` timeouts and no `-1` appears anywhere under `core/`. Either the item was already fixed before `fd8ce5f` or it referred to a different symbol.
- **Why deferred:** nothing to change without guessing at intent.
- **Options:** Confirm with the reviewer whether this referred to `wakeAndInitSession`'s `initTimeoutMs` or an older revision.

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

## [B-9] `api_key` is not yet in EncryptedSharedPreferences
- **Discovered during:** T6.2
- **Severity:** high
- **Files:** `app/src/main/java/com/example/fahrplan/viewmodel/SettingsViewModel.kt:147,524`, `app/src/main/java/com/example/fahrplan/note/NoteTranscriber.kt:177`, `CloudWhisperTranscriber.kt:327`, `VoiceNotesViewModel.kt:204,407`
- **Detail:** The key still lives in the `g1_settings` SharedPreferences file. It is now excluded from backups (`allowBackup=false` + `data_extraction_rules.xml`) and cannot be embedded by accident, but on a rooted/backed-up device it is plain text.
- **Why deferred:** needs either `androidx.security:security-crypto` (alpha line; adds Tink) or a hand-rolled Keystore AES-GCM layer, **plus** a migration of existing keys. The prefs file name is protected by the plan's invariants, so the migration must read the old key, write the encrypted one and delete the plaintext — and it has to be verified on a device that already has a key stored.
- **Options:** (a) `security-crypto:1.1.0-alpha06` + one-time migration (preferred). (b) Keystore AES-GCM helper, no new dependency. Either way: run the migration on the Pixel 7 with an existing key before merging.

## [B-10] `WalkieTalkieController` is still a plain controller, not a ViewModel
- **Discovered during:** T6.1
- **Severity:** medium
- **Files:** `app/src/main/java/com/example/fahrplan/viewmodel/WalkieTalkieController.kt`
- **Detail:** T6.1's `G1Application` + application-scoped repository landed, and the controller's teardown is now safe (T2.1), but converting it into a ViewModel changes who owns its scope and how the walkie screen keeps it across configuration changes.
- **Why deferred:** the conversion cannot be validated without a real two-person walkie session (P0-2), and a mistake would strand the microphone or the glasses translation session.
- **Options:** Promote to `AndroidViewModel` with `viewModelScope`, keep the teardown scope, then run the P0-2 walkie test from PRODUCTION_READINESS.

## [B-11] Model download finalisation still uses `BroadcastReceiver.goAsync()`
- **Discovered during:** T6.3
- **Severity:** medium
- **Files:** `app/src/main/java/com/example/fahrplan/download/ModelDownloadReceiver.java`
- **Detail:** The extraction work now runs against a staging directory, verifies every entry and swaps atomically (so a kill cannot leave a corrupt model), but it still runs inside `goAsync()` rather than a `WorkManager` `CoroutineWorker`. A process death during extraction now fails safely instead of corrupting, but the receipt is not resumable.
- **Why deferred:** needs the `androidx.work` dependency and a real 635 MB re-download to verify; every model is already installed on the connected Pixel 7, so this path cannot be exercised in this session.
- **Options:** (a) Add WorkManager + a foreground `CoroutineWorker` that re-runs the (now atomic) extraction. (b) Keep `goAsync()` and accept that a kill requires a manual re-import.

## [B-12] Remaining T6.5 UI2 polish items
- **Discovered during:** T6.5
- **Severity:** medium
- **Files:** see the individual bullets
- **Detail:** Landed: API-key clearing, wheel settle-only emit, navigation-bar/IME insets, teleprompter import off Main + cap + end-of-script reset + dispose teardown. Still open:
  - `G1AssistantRoute` history persistence in `AIAssistantViewModel` + tool `try/catch` + narrower `"invalid"` match.
  - `UiNoteDetail` stable key on rename; `UiNoteDetailLatest` `popUpTo`.
  - `UiTouchBar` collecting `shortcutActions`; `ON_RESUME` refresh for `UiNotification` / `UiNavigationSettings`.
  - `G1TranslateScreen` `LazyColumn` (currently a `Column` + `verticalScroll`, so every phrase row is composed).
  - Confirmation dialogs on `G1ResetScreen` and Quick Note delete.
  - `G1HomeScreen` light-mode HUD (`isSystemInDarkTheme()` for `"system"`), teleprompter `"Aa"` slider inversion, removing the ~36 nested `G1Theme {}` wrappers.
- **Why deferred:** each is a Compose behaviour change that needs the 26-route device sweep (`audio-lab/ui_shots.py` + deep-link walk, gate G5) to verify visually; batching them without that sweep risks shipping a broken screen.
- **Options:** Do them in one UI2 pass with the Pixel 7 attached and `ui_shots.py` run before/after.

## [B-13] T7.3 packaging items need sign-off
- **Discovered during:** T7.3
- **Severity:** high (release gate)
- **Files:** `app/build.gradle.kts`, new `app/proguard-rules.pro`, keystore, `applicationId`
- **Detail:**
  - **`applicationId` rename** (`com.example.fahrplan` → e.g. `com.g1companion.app`) — the plan itself says to put this in BACKLOG for Jordan's sign-off; it invalidates installed test data and every deep link.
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

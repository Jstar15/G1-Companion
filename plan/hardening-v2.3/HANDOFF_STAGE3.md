# Stage 3 — Pre-Release Polish & Packaging — Handoff

- **Branch:** `hardening/v2.3`
- **Base:** `1341f05` (end of Round 2) -> **Head:** `52ea74a`
- **Unit tests:** **344 passing, 0 failures** (`./gradlew.bat :app:testDebugUnitTest`)
- **Release build:** `./gradlew.bat :app:assembleRelease -PPUBLIC_BUILD` **BUILD SUCCESSFUL**
  - `app/build/outputs/apk/release/app-arm64-v8a-release.apk`
  - **101.3 MB** (106,209,595 bytes) — down from the 386.7 MB four-ABI debug APK
  - **SHA-256 of the latest local build:** `F479C2553DD3144D79442F42B5E5468857B8357BD704A5D84748C13061D5E8D0`
    (the APK is not byte-reproducible — zip timestamps change per build — so re-hash whatever you
    actually publish)
  - Signed with the **debug key** locally (no release keystore on this machine — see the manual checklist)
- **Package:** `com.jstar.g1companion` (namespace + applicationId)

---

## Commit table

| Task | Status | Commit | What changed |
|---|---|---|---|
| **S3.0** Concurrency edge cases | `[x] DONE` | `3b6fd7f` | `SecureSecrets` fully `@Synchronized` + `setApiKey` returns Boolean from a real `commit()` + `clearApiKey()` + migration only deletes the plaintext after a confirmed encrypted write; `WalkieTalkieController` chains `teardownJob` (previous teardown -> `sessionStartJob` -> `captureJob` -> `finishTeardown`) and `buildSession()` bails out if `stop()` arrived; `Translator` resets a bootstrap-step `</s>` prediction to `-1` so it cannot end the decode loop (+2 tests in `NllbDecoderPromptTest`); `G1Device.advanceQueue()` returns early while a request is in flight and only drains when it released the head; `SherpaZipformerThaiTranscriber` re-checks `isRunning` + `recognizer != null` under `decodeLock` and closes a duplicate recognizer. |
| **S3.1** Dead C++ + folder/package alignment | `[x] DONE` | `61cb362` | Deleted `CacheContainerNative.cpp` + `NNAPITest.cpp` and removed them from both CMakeLists (**closes B-2**); `core/G1Repository.kt` -> `repository/`; `services/` -> `service/`; `core/G1EventListener.kt` -> `core/G1Event.kt`; `controller/` eliminated (its two files now live in `service/`, package `...service`, 22 imports updated, class names kept deliberately). `:app:assembleDebug` links all four ABIs. |
| **S3.2** Pre-release polish | `[x] DONE` | `0a56d91` | Settings -> **Battery Optimization** row opening the system exemption screen via the new `SystemSettingsLauncher` (request screen -> ignore list -> app details, each in `runCatching`, toast if none); Developer Mode -> **Export Diagnostics** sharing a report from the pure `DiagnosticsReport` (app version/build, Android release/SDK/model, glasses connection + battery + mic source, last 150 event lines) with every line scrubbed of credentials, transcripts and non-ASCII text (**`DiagnosticsReportTest` 8 tests**); an **About footnote** stating this is an independent companion for Even Realities G1 FW 1.6.6, not affiliated with Even Realities. `EventMonitorViewModel` hoisted so the export sees the whole session. |
| **S3.3** APK shrink | `[x] DONE` | `0340dce` | `app/proguard-rules.pro` (JNI bridges, all `native` names, sherpa-onnx, ONNX Runtime, TFLite, ML Kit, Nordic BLE, OkHttp/Okio, Lottie, Coil, Compose runtime, enums, Parcelable/Serializable, line numbers); `arm64-v8a` ABI split (`-PUNIVERSAL_APK` for a single multi-ABI APK); `isMinifyEnabled` + `isShrinkResources`; `signingConfigs.release` from gitignored `keystore.properties` or `G1_KEYSTORE_*` env vars with a debug-key fallback; `.gitignore` covers `keystore.properties`, `*.jks`, `*.keystore`; `BuildConfig.VERIFY_BUILD` (`-PVERIFY_BUILD`, default false) lets the QA build use the dev deep link. `run_phone_benchmark.py` now force-stops before launching. |
| **S3.4** Package rename | `[x] DONE` | `2533486` | `com.example.fahrplan` -> `com.jstar.g1companion` everywhere: namespace + applicationId, 245 Kotlin/Java files moved and rewritten (0 old references left), **14 JNI symbols** renamed (7 `liblc3.cpp`, 7 `SentencePieceProcessorInterface.cpp`; 14 new / 0 old inside the built `.so`), AndroidManifest, 6 audio-lab python scripts, README/CLAUDE/live docs. SharedPreferences file names unchanged. |

---

## Pixel 7 verification of the minified release

All runs below used the **minified release APK** (QA build with `-PVERIFY_BUILD` so `ui_shots.py` can use its deep link; the shipping APK is built without that flag).

| Check | Result |
|---|---|
| Install + cold launch | PASS — installs as `com.jstar.g1companion`, onboarding + permission prompts behave, `adb logcat -b crash` empty |
| 26-route sweep (`audio-lab/ui_shots.py`) | **PASS** — 26/26 routes captured on the minified release (both before and after the rename), contact sheet regenerated, zero crashes |
| Audio Lab `quiet_short_phrases_m18` `--modes zipformer_onnx` | **PASS — 4.38% CER, Sub 0 / Del 0 / Ins 6, 12 phrases, 2.463 ms** (`s3-release-m18`) — identical to the debug champion, so R8 stripped nothing on the ASR path |
| Same run after the package rename | **PASS — 4.38% CER, Sub 0 / Del 0 / Ins 6, 12 phrases, 2.383 ms** (`s3-rename-m18`) |
| `--modes rnnoise` (renamed `Cpp.*` JNI) | **PASS — 0.00% CER, 7 phrases, pipe=True** (`s3-rename-rnnoise`); a wrong JNI name would throw `UnsatisfiedLinkError` |
| Model download through the Models screen on the release build | Works (Zipformer Thai 149.8 MB installed, "Ready", atomic extraction) — **but reproduces the `DOWNLOAD_COMPLETE` ANR** documented in B-11 |
| Shipping APK (no QA flag) install + launch | PASS — `MainActivity` focused, crash buffer empty |

**Not verified on the minified release (needs the glasses / more hardware time):** G1 BLE matrix (G4), mic matrix (G3), Walkie P0-2, local NLLB (the 1 GB NLLB bundle was not re-downloaded after the uninstall — see below), and the LC3 glasses-mic path (`Cpp.createLC3Decoder`/`decodeLC3`/`concealLC3`), which only runs when the glasses stream audio.

---

## Known issues / follow-ups found during Stage 3

1. **B-11 promoted to HIGH with hard evidence.** Downloading a model on the release build produces
   `ANR in com.jstar.g1companion / Reason: Broadcast of Intent { act=android.intent.action.DOWNLOAD_COMPLETE ... ModelDownloadReceiver }`
   while the archive decompresses (~2 min for 149.8 MB). The extraction still completes and the model
   is usable (the atomic staging from T6.3 means no corruption), but the user sees "app isn't
   responding". Recommended v2.4 fix: move the extraction into an `androidx.work` foreground
   `CoroutineWorker` (or a foreground service) and let the receiver just enqueue.
2. **`applicationId` cutover is a fresh install.** Anyone on `com.example.fahrplan` (v2.2/v2.3 dev
   builds) installs this as a *new* app: their API key and downloaded models do not carry over. That is
   unavoidable before public launch and must be done exactly once — which is now.
3. **`ui_route` remains debug/QA-only.** The 26-route sweep needs `-PVERIFY_BUILD`; the shipped APK
   does not honour that extra.
4. **`controller/` class names kept.** `LiveTranscriptionController` / `MicLoopbackController` now live
   in `service/` but were not renamed to `*Binder`: `MicLoopbackController.AudioSource` is referenced
   ~100 times and the rename would add churn without behaviour change. Optional follow-up.

---

## Jordan's final manual checklist (before publishing)

1. **Generate the production release keystore** (this repo has none):
   ```powershell
   keytool -genkeypair -v -keystore g1companion-release.jks -alias g1companion \
     -keyalg RSA -keysize 4096 -validity 10000
   ```
   Back it up in a password manager, keep the `.jks` **outside** the repo (it is gitignored here).
2. **Create `keystore.properties` in the repo root** (gitignored):
   ```properties
   storeFile=/absolute/path/to/g1companion-release.jks
   storePassword=…
   keyAlias=g1companion
   keyPassword=…
   ```
   (CI can use `G1_KEYSTORE_PATH` / `G1_KEYSTORE_PASSWORD` / `G1_KEY_ALIAS` / `G1_KEY_PASSWORD` instead.)
   Then rebuild `./gradlew.bat :app:assembleRelease -PPUBLIC_BUILD` and confirm the APK is signed with
   the release key (`apksigner verify --print-certs`).
3. **Pick a `LICENSE`.** The README calls the project open source but no licence file exists yet. Note
   that `docs/REVIEW_GUIDE.md` G1C-03 flags recovered Even Realities artwork/SVGs — decide whether to
   ship those assets or replace them before choosing a permissive licence.
4. **Run the G3 / G4 hardware matrix on real G1 glasses** (firmware 1.6.6):
   Silent Mode stays ON > 20 s, BT off/on, true walk-away + return, mode switching, mic matrix
   (Phone / BT / G1 / Mixed), Walkie EN<->TH, plus the LC3 glasses-mic path on this minified build.
5. **Bump `versionCode` / `versionName`** (`app/build.gradle.kts` is still `13` / `2.2`) and rebuild.
6. **Publish:** upload `app-arm64-v8a-release.apk`, its own SHA-256 (re-hash the published file — the
   APK is not byte-reproducible), and the release notes.
7. **Update `README.md`** screenshots/download link with the new package name and the final APK size.

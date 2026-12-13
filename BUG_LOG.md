# G1 Companion Bug Log

Statuses: **FIXED** (code + verification), **VERIFIED** (device check), **OPEN**, **REJECTED**
(fix attempted, evidence says worse or false flags; do not retry without new data).

| ID | Area | Symptom | Status | Evidence / commit |
|---|---|---|---|---|
| BUG-001 | BLE lifecycle | `G1Device.disconnect` threw `InvalidRequestException` during connect cleanup when a stem had already dropped | **FIXED** | `ce8a1ed`; disconnect is now best-effort |
| BUG-002 | Home status | After Bluetooth off/on, Home kept the cached “Connected · 87%” state | **FIXED** | `8c22068`; `G1Repository` now clears `isConnected`, `connectedG1`, telemetry and silent mode on `DISCONNECTED/ERROR`; Home hides stale battery |
| BUG-003 | Home status | Manual disconnect left `connectedG1` and glasses state stale | **FIXED** | `G1Repository.disconnect()` clears state and telemetry immediately |
| BUG-004 | Audio Lab | Cold-start benchmark intent was replaced by Home | **FIXED** | `55e383f`; benchmark extras add `ui_route=audio_benchmark` |
| BUG-005 | Translate | Long translated chips did not always scroll to the bottom | **FIXED** | `ff6b436`; transcript follows `scrollState.maxValue` |
| BUG-006 | Home | Duplicate microphone icons on Transcribe/Walkie; Models/header duplicate; no low-battery cue | **FIXED** | `3cd1d4a` |
| BUG-007 | Translate | Local ONNX loop produced pages of repeated text | **FIXED** | `29fa195`; repetition collapsed to two copies, 4k cap |
| BUG-008 | Quick Note | Auto-transcribe used device locale and could pick an older note; no language/model setting | **FIXED** | `e233ed3`; per-note language/model + Cloud Whisper fallback |
| BUG-009 | Walkie | Model/language pairs could be incompatible | **FIXED** | `e32cc75`; offline bundles lock language |
| BUG-010 | Settings | Audio Lab/Event Log/Mic Test always visible | **FIXED** | `ddcc4da`; Developer Mode gate |
| BUG-016 | Quick Note | Record button was disabled whenever the glasses were disconnected, even though phone-mic notes work offline | **FIXED** | Record is always enabled; phone/glasses source decides the actual mic |
| BUG-017 | Quick Note | Auto-transcribe with Native SODA could stay untitled for ~20 s or return empty | **FIXED** | Native + API key now tries Cloud Whisper first, then Native/offline; a 6 s phone note showed its title within 10 s |
| BUG-020 | Quick Note | Recording finished, then a separate batch transcriber started immediately; the green recording indicator stayed up while that pass ran, and the transcript arrived late | **FIXED** | `a1db15f`; recorder now emits live PCM to the selected transcriber while the WAV is written, recording stops before finalization, and the live text is saved with the note. Verified a 3 s note titled within ~1 s of stop; no post-stop batch pass |
| BUG-019 | Quick Note audio | Recordings sounded distorted: Quick Note inherited the ASR gain ladder (`audio_gain` defaults to 100x), hard-clipped normal speech, and ran RNNoise/DeepFilter over playback audio | **FIXED** | Quick Note now uses 3x natural gain, hardware HPF/AGC/NS only, RNNoise/DF off, and a transparent soft knee above 0.7 FS. A 7.1 s phone note measured peak 0.291, RMS 0.036, **0% clipped**; 3 new `AudioUtilsTest` cases pass |
| BUG-018 | Transcribe | Sessions could be lost when stopping a glasses-mic session because the view model cleared phrases before the screen saved; saved rows had no click target, so past transcripts could not be opened | **FIXED** | `c9cdd26`; capture text before stop, save on stop/back/external stop, make rows open a separate full-text detail screen, and handle system back inside the detail |
| BUG-011 | Speaker change | `>>` misses some two-person turn changes | **OPEN** | GPT-only; acoustic fbank prototype false-flagged continuously on male–male and male–female simulations, reverted |
| BUG-012 | Audio accuracy | Thai drama scene 3 remains 28.72% CER | **OPEN** | DF0.14 improved mean to 22.15%; scene3 needs utterance-level/CAM++ work |
| BUG-013 | Customer signing | v1.7 APK is signed with the existing Android debug certificate | **OPEN** | Produces installable builds; customer release keystore still required |
| BUG-014 | BLE | True out-of-range disconnect while walking is not yet tested | **OPEN** | Bluetooth off/on cycle passed; out-of-range test pending |
| BUG-015 | Walkie | Real two-person simultaneous conversation not re-tested after the latest builds | **PARTIAL** | Simultaneous English+Thai mix: only Thai B bubble, arbiter conf 0.99999; true two-person out-of-range still pending |

## Loop rule

Every fix gets a row here with the commit and the verification method. If a fix makes another
benchmark worse, revert it and mark **REJECTED** with the numbers.

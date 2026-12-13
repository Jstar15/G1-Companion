# G1 Companion — Production Readiness Loop

**Goal:** every customer flow works on the Pixel 7 + G1, no crashes, current APK documented, and each
change has fresh evidence. This is a living checklist; update it every loop.

## Loop (repeat until all P0/P1 items are green)

1. **Freeze evidence** — record build version, unit-test count, route smoke result, crash buffer, and
   the exact device WAV / language used.
2. **Pick the highest-risk open item** — crash > broken feature > accuracy regression > visual polish.
3. **Reproduce once** — capture the failing screen/log and the smallest input that shows it.
4. **Make one surgical change.**
5. **Verify on the same evidence** — unit tests, device route, device benchmark, or real hardware.
6. **KEEP or REVERT** — commit only if the evidence is equal or better; otherwise revert and log the
   failed attempt in `audio-lab/MEMORY.md` or the table below.
7. **Update this file** — status, commit, next risk.

## Current baseline (2026-12-13, loop 1)

| Check | Evidence | Status |
|---|---|---|
| Debug build / install | Gradle `installDebug` successful | ✅ |
| Unit tests | **237 tests, 0 failures** | ✅ |
| Core route smoke | Home, Translate, Transcribe, Navigate, Walkie, Quick Note, Teleprompt, Assistant, Settings, Models, Audio Lab — 12/12 OK | ✅ |
| Secondary route smoke | Onboarding, Connect, Gallery, Text Translate, Event Log, Mic Test, API Keys, Display, Dashboard, Theme, Notification, 3 settings pages — 14/14 OK | ✅ |
| Crash buffer | empty after route sweep | ✅ |
| Japanese Native ASR | `こんにちは` / `お元気ですか` → English; `ja-JP` pack present; prefs restored to Thai after test | ✅ |
| 26 routes crash-free | 12 core + 14 secondary debug route smoke | ✅ |
| Walkie end-to-end release | English TTS + Thai clip through the shared mic: A bubble EN→TH, B bubble TH→EN, audio language arbitration `en` then `th`, no crash | ✅ simulated two-source |
| Walkie simultaneous mix | English and Thai clips mixed into one 6.9 s stream: arbiter chose Thai (`conf=0.99999`), only one B bubble, no double translation, no crash | ✅ |
| Onboarding / Connect | Three onboarding slides render; Continue reaches Connect; both stems discovered as `Even G1.69`; Continue reaches Home | ✅ |
| Full unit suite (fresh) | **237 tests, 0 failures** after the Quick Note changes | ✅ |
| Quick Note | Phone-mic recording works while the glasses are disconnected; a 6 s note was recorded and auto-titled by Cloud Whisper in ~10 s | ✅ |
| Thai drama regression | 90 s mean CER **23.45% → 22.15%** (DF0.14); short drama **16.42 → 16.04**; cafe/short phrases unchanged | ✅ |
| Audio Lab | UI2 lab lists all WAVs, runs ONNX benchmark, writes `result_*.json` | ✅ |
| BLE cleanup crash | `InvalidRequestException` on disconnect wrapped; source-level fix, needs a real disconnect test | 🟡 verify on hardware |
| Release APK | **v2.1** (`versionCode 12`) includes the Transcribe save/detail and Quick Note natural-audio fixes; uploaded and installed | ✅ |
| Notification listener | Enabled and received a test post; with the glasses connected, `G1NotifMirror` logged `mirror com.android.shell -> glasses: true` | ✅ |
| Maps accessibility | Enabled and bound; `dumpsys accessibility` shows the service | ✅ |
| Release UI path | Home → Settings → Audio & Reading/Companion → Developer Mode → Audio Lab opens the lab; notification mirror works from the release build | ✅ |
| BLE state | Bluetooth off/on now flips Home to **Disconnected**; reconnect restores Connected; no crash | ✅ |

## Open P0 / P1

| # | Risk | Why it matters | Next check |
|---|---|---|---|
| P0-1 | Real G1 connect / disconnect / reconnect after sleep | Bluetooth off/on cycle survived without a crash; Home briefly showed the cached “Connected · 87%” state before reconnect | Re-test a true out-of-range disconnect and confirm the UI flips to Disconnected |
| P0-2 | Walkie Talkie real two-person conversation | Shared mic + acoustic arbitration needs a real second speaker | Run English↔Thai with two people; verify one bubble per turn and B→A glasses only |
| P0-3 | Translate end-to-end on Japanese Native | UI is proven; cloud translation output quality is not | Speak 3 Japanese sentences; verify translation and `>>` behavior |
| P1-1 | Speaker-change `>>` | GPT-only; acoustic prototype false-flagged and was reverted | Do not ship until utterance-level embedding validated on male–male + male–female |
| P1-2 | Thai drama scene 3 | Still 28.72% CER, hardest clip | Utterance-level / CAM++ route; keep DF0.14 baseline |
| P1-3 | Release APK/version | Installed debug build is 1.6; customer APK must include this loop | ✅ v1.7 built/uploaded/installed |
| P1-4 | Notification listener + Maps accessibility | Permissions are declared but not re-verified this loop | Toggle each, post a notification, start a route |
| P1-5 | Onboarding → connect guide on a fresh install | Only deep-linked, not a clean install | Clear app data, walk the first-run flow |

## Rules

- **No speculative DSP/customer-visible change without a device A/B.** A PC win is a hypothesis.
- **No false `>>` markers**: a wrong speaker marker is worse than no marker.
- Keep `audio-lab/MEMORY.md` as the experiment ledger; this file tracks product readiness.
- Every accepted loop gets a commit; every rejected loop gets a MEMORY entry and a clean tree.

## Definition of done

- All P0/P1 green on the Pixel 7 with the G1.
- 237+ unit tests green, 26 routes crash-free, fresh release APK installed from the built artifact.
- README download/version, model/language matrix, and known limitations match the shipped build.

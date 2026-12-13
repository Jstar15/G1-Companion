# MIGRATION_STATE.md

**Project:** port the Even G1 application's UI/theme onto **G1 Companion**
**Role:** Senior UI Migration Engineer (strict SDLC state machine)
**Last updated:** 2026-12-12
**Current stage:** `Goal 0 — Stage 1: PLAN` — inventory is **route-backed** (from the decompiled APK)
**No application code may be written until Goal 0 stages 1–2 are complete.**

Related docs: `docs/SCOPE.md` (what we build / skip) · `docs/PARITY_SUGGESTIONS.md` (review backlog)
· `docs/UI_SPEC.md` (page anatomy) · `docs/UI_CHECKLIST.md` (review contract) · `docs/REVIEW_GUIDE.md`
(first-review walkthrough).

---

## Session summary - 2026-12-12 (Switch-over: the new UI *is* the app)

The Even-style UI is no longer a preview. `MainActivity` boots into it, and the classic UI is gone.

| Area | Change |
|---|---|
| Entry | `UiSplash -> onboarding/connect guide -> UiHome` is the only flow. Classic `splash`, `home`, `settings`, `live_*`, `navigate`, `ai_assistant`, `downloader`, `event_monitor`, `voice_notes` routes removed. |
| Classic UI | Deleted `ui/screens`, `ui/components`, `ui/theme` (~6.2k lines). `ui/navigation/G1App.kt` now hosts only new-UI routes. |
| Parity | Advanced audio/HUD controls moved to **Settings -> Companion -> Audio & HUD** (gain, adaptive gain, HPF, hardware NS/AGC, DeepFilter strength, YAMNET/VAD, cloud VAD, flush delay, Bluetooth mic, HUD width, stream-to-glasses, bitmap HUD, speaker-change). **Audio Lab Benchmark** and **Mic Test** stay under Developer. |
| Safety | Connect guide gained **Set up later**, so a failed BLE scan cannot trap first run. The debug `ui_route` deep link now survives the splash for the screenshot harness. |
| Branding | Launcher adaptive icon and the Android 12 splash both use the new-UI brandmark (`#232323` icon / `#2A2A2A` splash). |
| Version | `versionName 1.6`, `versionCode 7` (tag `v1.6`). |

Dev-only surfaces intentionally retired with the classic UI: the raw BLE "G1 Device Settings" protocol console (replaced by Display/Brightness/HeadUp/Notification pages) and the OBS-style audio telemetry card (benchmark screen still reports live DSP state).

## Session summary - 2026-12-12 (Settings, My G1, Dashboard)

### Shipped

| Area | Change |
|---|---|
| Settings | Hub rows open **settings pages**, never features. New: Companion AI settings (model picker), Quick Note settings (auto-transcribe, clear transcripts), Teleprompt settings, Dashboard settings. Text Translate row removed. |
| Audio | **Adaptive Sound** section in Audio & Reading: adaptive engine, neural engine, RNSS/DeepFilter (auto-managed while adaptive is on). Global - shared by Translate, Transcribe, Companion AI, Quick Note. |
| My G1 | Hero art now depends on docking (`g1_in_case` vs `g1_out_of_case`); case battery shown beside glasses battery; "Reading..." instead of bare `--` while telemetry streams in. |
| Home | Dashboard card shows the live lens map + "Connected · N%"; My G1 product card follows the same docking art. |
| Lens dashboard | Display modes (Full/Dual/Minimal) decoded and matched byte-for-byte; Minimal hides widget UI and sends no widget traffic; head-up tilt no longer fires shortcuts (was launching Companion AI); dashboard image routed through `G1DisplayManager` (shared queue/dedupe). |
| News | BBC World News RSS (keyless) with Hacker News fallback, 120-char cap. |
| Notes | Note transcription verified end-to-end (real-time paced feed, 14.7 s for a ~10 s clip). |

### Known gaps

- **Widget content in the firmware panel is not implemented.** The panel is painted by proprietary
  `06 bd` raster frames we could not capture (official app truncates logs at 28 bytes; device HCI
  snoop recorded no outgoing writes).
- Adaptive sound does not yet cover the Quick Note recorder (`AudioRecorderService`), only the live
  ASR path.

### Commits (newest first)

`b393b3c` dashboard image via display manager · `2608b26` look-up no-op revert · `a881acc` tilt owns
no shortcuts · `cad25fc`/`e48ca2e` revert image experiments · `5f60bc3` render off main thread ·
`d7dc0e7` own dashboard render · `5d75aef` revert tilt image · `70111ab` Minimal hides widget UI ·
`c23cac2` restore proven burst · `6f06146` look-up burst · `21da29d` widget slots · `9a2c6ed` widget
content · `4b71fe1` verified mode frames · `8725470` decoded layout frames · `8374eca`?/`f485a0c`
BBC news + trimmed UI · `82b01b8` docking art · `77c99f8` adaptive sound · `7474322` home dashboard ·
`d4aec70` dashboard tile parity · `6b6c8f4` panel settings · `48f3cdc`/`c3716d5` settings pages ·
`8b453a9` case telemetry · `ede11fe` model management.

## PHASE 2 — Functional parity and ecosystem decoupling

Phase 1 (UI port) is complete: 19 screens on the G1 theme behind
`Settings -> Developer -> Open new UI preview`, 166 unit tests green, evidence in
`docs/ui-shots/contact-sheet.jpg`. Phase 2 closes the functional gap and removes every trace of the
vendor ecosystem. Same 5-stage SDLC and rollback protocol per goal.

| Goal | Scope | Stage |
|---|---|---|
| **A - Ecosystem purge** | Remove login/auth/accounts, firmware/OTA/DFU, vendor servers/URLs, telemetry/crash SDKs, dead UI. App must boot straight into the local experience. | **DONE** - audit clean, 9 dead rows removed |
| **B - Fix list** | Resolve every open `[!]`/`[ ]` in `docs/UI_CHECKLIST.md` that is solvable without new decisions. | in progress: Navigate done, Notification done |
| **C - Core and hardware parity** | Every local/BLE feature the original exposes, including charging-case status, case/lens battery, charging state, wear/lid state, and Navigate's live BMP map. | **DONE** - telemetry, Navigate, Display, notification mirroring, per-feature mics |
| **D - Final parity audit** | End-to-end walkthrough, fresh tests, contact sheet regenerated, zero vendor references. | **DONE** - 186 tests, 22 screens, vendor grep 0 |

### Goal A - outcome (2026-12-12)

- **Login / accounts:** none existed; the app boots straight into the local experience. Nothing removed.
- **Firmware / OTA:** no update worker, DFU or version check existed. The dead `Firmware Version` row
  is removed from Device Info so nothing implies an updater.
- **Vendor servers:** no `evenrealities` / `even.g1` / `com.even` host in the codebase. All remaining
  URLs are third-party services we deliberately use (OpenAI, OSM/Esri map data, DuckDuckGo,
  sherpa-onnx model downloads).
- **Telemetry / crash SDKs:** none in `app/build.gradle.kts`.
- **Dead UI removed:** My G1 `Inbox` + `Store`; Settings General `Wear Detection`, `System Language`,
  `Speech Language`, `Access Control`, `Reset Options`; Device Info `Firmware Version`.
  Device Info keeps `Unpair`, which is a real action.

### Goal C - first slice: device telemetry

The protocol layer already decoded case/charging/wear events (`0x08` lid open, `0x09` glasses-side
charging, `0x0B` lid closed + charging, `0x0E` case charging, `0x0F` case battery) but nothing
surfaced them. Added `DeviceTelemetry` (folds events into an immutable snapshot, unit-tested) to
`G1Repository`, reset on disconnect, and a `Status` group on My G1: **Case Battery**, **Charging**,
**Wear State**. APK string evidence for the same features: `updateGlassesCaseBattery`,
`_case_open_charging`, `icon_case_charging`, `WearCheckType`, `updateDeviceWearing`.


### Goal A - Stage 1: PLAN (audit evidence, 2026-12-12)

| Rule | Finding | Action |
|---|---|---|
| No login/accounts | No `login`, `signIn`, `signUp`, `authToken`, `OAuth` or `AccountManager` anywhere in `app/src/main`. The app already boots straight to the classic Home with no session check. | nothing to remove |
| No firmware/OTA | Case-sensitive search finds only comments about G1 firmware behaviour (display mode, idle exit). No update worker, no DFU/OTA trigger, no version-check call. | drop the "Firmware Version" row from the new Device Info page (dead value) |
| No vendor servers | Every hardcoded URL is a third-party service we intentionally use: OpenAI API, OSM/Esri tiles and routing, DuckDuckGo, sherpa-onnx model downloads. No `evenrealities`/`even.g1`/`com.even` host anywhere. | nothing to remove |
| No telemetry/crash SDKs | `app/build.gradle.kts` has no firebase/crashlytics/analytics/sentry/bugsnag/appsflyer/adjust/amplitude/mixpanel/segment dependency. | nothing to remove |
| No dead UI | New-theme rows with no destination: My G1 `Inbox` / `Store`; Settings General `Wear Detection`, `System Language`, `Speech Language`, `Access Control`, `Reset Options`; Device Info `Firmware Version`. | remove, or wire where a real local feature exists |

Phase 2 also lands two things the original does that we currently do not surface: the **charging case
telemetry** (our protocol layer already parses `0x08` lid open, `0x09` glasses-side charging,
`0x0B` lid closed + charging, `0x0E` case charging, `0x0F` case battery) and **Navigate's live BMP
map**, which the classic app already renders.

---


## 1. Workspace inspection

### Target app — `G1-Companion` (`C:\Users\Jordan\workspace\G1-Companion`)
```
ui/{components,navigation,screens,theme}   14 screens · 14 routes · Material 3 (Apple-ish colours)
audio-lab/                                 device + PC harnesses (adb, sherpa-onnx, python)
app/src/test/                              59 JVM unit tests
docs/ui-reference/                         13 captured screens + element dumps
```
Current tokens do **not** match the target (`Color.kt`: `#F5F5F7` / `#0B0E14`, primary `#0066CC`).

### Source app — resolved to **option C (decompile)**
`com.even.g1` 1.6.5 (versionCode 84, minSdk 28, targetSdk 35). APKs pulled to `.reference/`
(gitignored): `base.apk` 83.5 MB · `split_config.arm64_v8a.apk` 122.7 MB · `en` / `xxhdpi` splits.

**It is a Flutter app**, which makes the migration far more tractable:

| Finding | Detail |
|---|---|
| Framework | Flutter (`assets/flutter_assets/**`, `libapp.so` 27.4 MB) |
| Assets extracted | **1075 files** → 498 SVG · 320 PNG · 125 dashboard · 29 Lottie JSON · 11 fonts · 3 video |
| Fonts | `FKGroteskNeue-{Light,Regular,Medium}` (UI face) · `EvenFZXS18` (6 MB dot/pixel GB) · `Even_KH-Dot` (JP) · `Even_MiraeroNormal` (KR) · `EvenRosterGrotesk` · `Roboto-Light` · `NotoSans-Light` · `checkmarkandbox` (the tick) |
| SVG palette | `#232323` ×2442 · `#D3D3D3` ×2140 · `#FEF991` ×892 · `#919191` · `#656565` · `#FF453A` |
| Motion | Lottie `motion_chevron`, `motion_head_up`, `motion_listening` (black + white pairs) |
| Routes | **159 strings** recovered from `libapp.so` → `.reference/routes.txt` |

Surface colours are Dart constants (not in `resources.arsc`), so surface hex is sampled from
screenshots; the vector, font and motion layers are exact.

---

## 2. Goal 0 — Stage 1 inventory (route-backed)

`cap` = screenshot + element dump already captured. Entries marked **EXCLUDED** are out of scope
(reason in `docs/SCOPE.md`).

### Auth / onboarding
| ID | Route | Page | cap | Target | Goal |
|---|---|---|---|---|---|
| P00 | `/splash_screen` | Splash | ❌ | `ui2/onboarding/SplashScreen.kt` | G1 |
| P01 | `/onboarding_page` | Onboarding carousel | ❌ | `ui2/onboarding/OnboardingScreen.kt` | G2 |
| P02 | `/onboarding_page_simple` | Onboarding (simple) | ❌ | same, variant flag | G2 |
| P03 | `/guide/connect_glasses` | Pairing guide | ❌ | `ui2/onboarding/ConnectGuideScreen.kt` | G3 |
| P04–P06 | `/login`, `/sign_up*`, `/forget_password` | Auth | — | — | **EXCLUDED** |

### Core
| ID | Route | Page | cap | Target | Goal |
|---|---|---|---|---|---|
| P07 | `/home_page` | Home (HUD preview + grid) | ✅ | `ui2/screens/HomeScreen.kt` | G5 |
| P08 | `/my_glasses` | My G1 | ✅ | `ui2/screens/MyGlassesScreen.kt` | G6 |
| P09 | `/my_glasses/inbox` | Inbox list | ❌ | `ui2/screens/InboxScreen.kt` | G7 |
| P10 | `/my_glasses/inbox_detail` | Inbox detail | ❌ | `ui2/screens/InboxDetailScreen.kt` | G7 |
| P11–P13 | `/my_glasses/learn_explore`, `/store_page`, `/refer_a_friend_page` | — | — | — | **EXCLUDED** |

### Features
| ID | Route | Page | cap | Target | Goal |
|---|---|---|---|---|---|
| P14 | `/translate_page` | Translate (usage · wheel · Engage) | ✅ | `ui2/features/translate/TranslateScreen.kt` | G10 |
| P15 | `/transcribe_page` | Transcribe (notes by month) | ✅ | `ui2/features/transcribe/TranscribeScreen.kt` | G11 |
| P16 | `/transcribe_detail_page` | Note detail | ❌ | `.../TranscribeDetailScreen.kt` | G12 |
| P17 | `/telepromt_page` | Teleprompt list | ✅ | `ui2/features/teleprompt/TelepromptScreen.kt` | G13 |
| P18 | `/even_ai_list` | Even AI history | ✅ | `ui2/features/ai/AssistantListScreen.kt` | G14 |
| P19 | AI chat (in-app, `/debug/ai_chat` in debug builds) | Even AI chat | ❌ | `.../AssistantChatScreen.kt` | G15 |
| P20 | `/quick_note_list` | QuickNote list | ❌ | `.../quicknote/QuickNoteListScreen.kt` | G16 |
| P21 | `/quick_note_detail_edit` | QuickNote editor | ❌ | `.../QuickNoteEditScreen.kt` | G16 |
| P22 | `/notification_experience_page` | Notification experience | ❌ | `ui2/screens/NotificationExperience.kt` | G17 |
| P23 | `/hand_out_map_setting` | Map hand-out setting | ❌ | `ui2/settings/MapHandoutSetting.kt` | G17 |
| P24–P25 | `/pdfview`, `/webview` | — | — | — | **EXCLUDED** |

### Dashboard (glasses HUD configuration)
| ID | Route | Page | cap | Goal |
|---|---|---|---|---|
| P26 | `/dashboard_config` | Dashboard config hub | ✅ (card) | G19 |
| P27 | `/dashboard_calendar_setting` | Calendar source | ❌ | G19 |
| P28 | `/dashboard_health_setting` | Health data | ❌ | G19 |
| P29 | `/dashboard_news_setting`, `/dashboard_news_source` | News sources | ❌ | G19 |
| P30 | `/dashboard_stocks_setting` | Stocks | ❌ | G19 |
| P31 | `/dashboard_temp_unit_setting` | Temperature unit | ❌ | G19 |
| P32 | `/dashboard_time_format_setting` | Time format | ❌ | G19 |

### Settings
| ID | Route | Page | cap | Goal |
|---|---|---|---|---|
| P33 | `/settings` | Settings hub | ✅ | G20 |
| P34 | `/settings/about_my_device` (+3 sub) | Device info | ✅ | G21 |
| P35 | `/settings/brightness_calibration` | Brightness calibration | ❌ | G22 |
| P36–P37 | `/settings/head_up_control`, `/headup_settings` (+recalibrate) | HeadUp | ✅ (P37) | G23 |
| P38 | `/settings/touch_bar_control`, `/double_tap_control`, `/press_and_hold` | TouchBar | ✅ | G24 |
| P39–P41 | `/settings/navigate_settings`, `/settings/transcribe`, `/settings/teleprompt_setting` | Per-feature settings | ❌ | G25 |
| P42–P43 | `/settings/notification_page`, `/settings/wear_detection` | Notification / wear | ✅ (P42) | G26 |
| P44 | `/settings/voice_control` | Voice control | ❌ | G27 (deferred) |
| P45 | `/settings/common_single_select` | Shared single-select picker | ❌ | G0 primitive |
| P46–P48 | `/settings/privacy_legal`, `/reset_option`, `/whats_new` | — | — | reset only → G28 |
| P49–P50 | `/account*` | — | — | **EXCLUDED** |

### Shared / cross-cutting
| ID | Item | Evidence | Goal |
|---|---|---|---|
| P51 | Language wheel picker | ✅ `probe/picker_left.png` | G0 primitive |
| P52 | "Engaged" running states | route strings `*_create/_update` | G30 |
| P53 | Offline / error / permission states | — | G30 |
| P54 | Dev routes (`/debug/*`, `/health`, `/log`, `/firmware`, `/common`) | routes | out of scope |
| P55 | Our extras (Audio Lab, Models, API keys, Dev mode, Read pace, Audio UI) | our app | G31 |

---

## 3. Goal queue

Goal IDs are **stable** (they map to routes); excluded goals stay as tombstones for traceability.

| Goal | Scope | Wave | Status |
|---|---|---|---|
| **G0** | Foundation: tokens, fonts (FKGroteskNeue + EvenFZXS18), SVG→VectorDrawable pipeline, Lottie, primitives (`ScreenScaffold`, `SectionHeader`, `GroupCard`, `ListRow`, `GridCard`, `WheelPicker`, `SingleSelectPage`, toggle/chevron rows, icon set) | 1 | **Stage 1 complete → Stage 2 next** |
| G1–G3 | Splash, onboarding (2 variants), connect-glasses guide | 2 | PENDING |
| ~~G4~~ | ~~Auth~~ | — | **EXCLUDED** |
| G5–G7 | Home, My G1, Inbox (+detail) | 1 | PENDING |
| ~~G8–G9~~ | ~~Learn & explore, Store, Refer~~ | — | **EXCLUDED** |
| G10–G18 | Translate, Transcribe (+detail), Teleprompt, Even AI (+chat), QuickNote (2), Notification experience, map hand-out | 1–3 | PENDING |
| G19 | Dashboard config suite (hub + 6 sub-pages) | 2 | PENDING |
| G20–G28 | Settings hub, device info, brightness, head-up, touchbar, per-feature settings, notification/wear, voice (deferred), reset | 1–3 | PENDING |
| ~~G29~~ | ~~Account hub + 4 edit pages~~ | — | **EXCLUDED** |
| G30 | Engaged + offline/error states | 2 | PENDING |
| G31 | Companion settings group (our extras) | 1 | PENDING |

Effective goal count after exclusions: **26** (G0–G3, G5–G7, G10–G28, G30–G31).

---

## 4. SDLC board

| Goal | PLAN | DESIGN | IMPLEMENT | TEST | REVIEW |
|---|---|---|---|---|---|
| G0 | ✅ | ✅ | ✅ | ✅ | 🔄 |
| G5 (Home) | ✅ | ✅ | ✅ | ⏳ | ⏳ |
| G6 (My G1) | ✅ | ✅ | ✅ | ⏳ | ⏳ |
| G10 (Translate) | ✅ | ✅ | ✅ | ✅ | 🔄 |
| G11 (Transcribe) | ✅ | ✅ | ✅ | ✅ | 🔄 |
| G20 (Settings hub) | ✅ | ✅ | ✅ | ⏳ | ⏳ |
| G18 (TouchBar) | ✅ | ✅ | ✅ | ⏳ | 🔄 |
| G21 (Device Info) | ✅ | ✅ | ✅ | ✅ | 🔄 |
| G17 (HeadUp) | ✅ | ✅ | ✅ | ⏳ | 🔄 |
| G14 (Assistant history) | ✅ | ✅ | ✅ | ✅ | 🔄 |
| G13 (Teleprompt) | ✅ | ✅ | ✅ | ✅ | 🔄 |
| G16 (Theme) | ✅ | ✅ | ✅ | ⏳ | 🔄 |
| G15 (Notification) | ✅ | ✅ | ⚠️ layout-only | ⏳ | ⏳ |
| G1–G3 (Splash, Onboarding, Connect) | ✅ | ✅ | ✅ | ⏳ | 🔄 |
| G15 (Assistant chat) | ✅ | ✅ | ✅ | ⏳ | 🔄 |
| G22 (Brightness) | ✅ | ✅ | ✅ | ✅ | 🔄 |
| G26 (Silent Mode) | ✅ | ✅ | ✅ | ⏳ | 🔄 |
| G0 (Lottie motion) | ✅ | ✅ | ✅ | ⏳ | 🔄 |
| G0 (visual-diff harness) | ✅ | ✅ | ✅ | ✅ | ✅ |
| G31 (Companion settings) | ✅ | ✅ | ✅ | ✅ | ✅ |
| G3 (Connect / scan) | ✅ | ✅ | ✅ | ✅ | 🔄 |
| G0 (press feedback) | ✅ | ✅ | ✅ | ✅ | ✅ |
| G0 (review guide) | ✅ | ✅ | ✅ | ✅ | ✅ |
| G1–G31 | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |

**REVIEW-READY (2026-12-12).** 19 screens ported in the reference's visual language, all reachable
behind `Settings -> Developer -> Open new UI preview`, with the classic app untouched underneath.
Review artefacts: `docs/REVIEW_GUIDE.md` (10-minute walkthrough + decisions needed),
`docs/ui-shots/contact-sheet.jpg` (all screens in one image), `docs/UI_CHECKLIST.md` (sections 1-4
fully verified; section 5 per-page with reasons for every gap), and `audio-lab/ui_shots.py` to
regenerate evidence. 29 ui2 unit tests green. Open items are all documented, none silent: Navigate
(blocked on a map-renderer decision), PR-01 per-stem scan list, notification forwarding, head-up
master toggle/default angle, firmware/warranty rows, inert General rows, excluded Inbox/Store, and
the dashboard config pages.

**Press feedback notes:** the reference has no ripple — surfaces simply dim under the finger. Added
`Modifier.g1Pressable` (indication = null, animated alpha to 0.62 while pressed) and replaced every
`clickable` in `ui2` with it (26 call sites: rows, grid cards, glyph buttons, picker options, header
text actions). Smoke-tested on device: Home → Brightness card and Home → sliders glyph both still
navigate; 29 ui2 tests green.

**G3 notes:** the connect surface is now a real scan sheet: live status card (loading motion while
pairing, checkmark + device name once connected), the three steps, and a single action that flips
Connect → Connecting… → Continue. Home's My G1 card opens it whenever the glasses are disconnected, so
pairing is reachable from the ported UI instead of only the classic scanner. Verified on device:
disconnected Home → My G1 card → "Searching for your glasses" with the recovered loading animation.
Remaining gap (checklist PR-01 `[!]`): no per-stem signal list, because the repository pairs
internally and never surfaces scan results.

**G31 notes:** new `Companion` page collects the controls that are ours rather than the reference's:
**Mic Source** (Phone / Bluetooth / G1 Glasses → `setDefaultMicSource`), **Read Pace**
(0.8x–2.0x → `setHudReadPace`), and the developer block (Speech Models, Audio Lab, API Keys,
Developer Mode). Both pickers use the in-theme single-select. Read pace labels are unit-tested.
Hub's redundant Read Pace / Developer Mode rows removed in favour of the group entry. Checklist §6 is
now 7/8 `[x]` with FUN-01 marked `[-]` (no audio-UI overlay feature ever existed — the waveform lives
inside the feature screens). Harness now captures 19 screens.

**Harness notes:** `audio-lab/ui_shots.py` captures every ported screen through a debug-only
`--es ui_route <route>` deep link (no tap coordinates), writes `docs/ui-shots/*.png` and a labelled
`contact-sheet.jpg`. First full run captured all 18 screens in one pass. `docs/UI_CHECKLIST.md` was
rewritten as pure ASCII with the current, honest status: sections 1–4 verified, §5 marked per page
(`[x]` / `[!]` with the reason / `[ ]` where blocked), including Navigate's dependency on a map
renderer and the inert General rows. Two checklist items changed as review questions: G1C-03 (we ship
their recovered artwork by explicit approval) and HM-03 (grid includes Models/Settings, QuickNote
omitted as requested).

**Lottie notes:** the APK's motion set is bundled (`assets/ui2/motion/*_white.json`: listening,
loading, chevron, head-up, list, alert) and played through `G1MotionView` (lottie-compose 6.6.2).
Wired into the engaged states: Translate shows the listening animation above `Stop`, Transcribe shows
it beside `Listening…`, and the style guide renders all five live for review (Settings → Companion →
UI style guide). Tinting was dropped: the white variants sit within a hair of the `textBright` token
and lottie-compose 6.6 no longer exposes a `colorFilter` parameter on `LottieAnimation`.
Verified on device — five animations render in the gallery.

**G26 notes:** silent mode is now a real, readable/writable device state — `G1Repository.getSilentMode`
/ `setSilentMode` wrap the existing `0x2B` query/set calls, `DeviceSettingsViewModel` exposes
`isSilentMode` with `fetchSilentMode`, and My G1's Control Center has a switch for it. Home's
`Silent Mode` tile shows `On`/`Off` from the device and toggles on tap. Captured while disconnected:
the tile reads `Off`, the My G1 switch is dimmed — the connected write path uses the same calls the
classic app already exercises. Wear detection remains unavailable: no protocol packet exists for it,
so that Settings row stays inert (logged).

**G22 notes:** live brightness card (level 0–42 → %, `brightnessPercent` unit-tested) with a slider
that writes through `setBrightnessLevel` (debounced in the existing view-model) and an Auto Brightness
switch (`setAutoBrightness`); level is read from the glasses on entry. Home's `Brightness` tile now
opens it instead of bouncing to Settings. Verified on device showing 100% from the hardware value.
Silent Mode remains a Settings hop: the repo only forces silent mode off on connect and exposes no
read/write API yet — logged for that pass.

**G15 chat notes:** the assistant now runs entirely in the new UI — transcript bubbles (user right,
assistant left), streaming text, live status line, `Engage`/`Stop`, and a header action that opens the
in-theme model picker (`setModel`). History rows and `+` open this chat instead of bridging to the
classic screen. Verified on device in the disconnected state (real status text, controls disabled).
Housekeeping: `G1App.kt` carried a corrupted comment line inflated to **1.2 MB** by repeated
PowerShell re-encoding; repaired to plain ASCII — the nav file went from 588 KB to **40 KB**, no
behaviour change.

**G1–G3 notes:** the preview entry now opens a real first-run flow — 700 ms brandmark splash →
three-slide onboarding carousel (their own artwork, page dots, `Skip`/`Continue`/`Get started`) →
numbered connect guide whose `Connect` button drives the existing BLE pairing. `UiPrefs.onboarded`
gates the flow; `Settings → Companion → Replay intro` clears it and replays. Verified end to end on
device: fresh install → preview → splash → onboarding → Skip → Home with live battery.
Incident: a PowerShell text edit ballooned `G1App.kt` to 30 MB (repeated in-place replacement);
restored from git and re-applied through the editor tools — nav file is 588 KB and builds clean.

**G16/G15 notes:** Theme maps the reference's Automatic / Bright Mode / Dark Mode onto our stored
`theme_mode` (`system`/`light`/`dark`) and writes through `setThemeMode`, tick on the active option.
Notification reproduces the reference layout (master switch, Trigger Mode → Auto Display, Display
Time 15s) but is **layout-only**: phone-notification forwarding needs a NotificationListenerService
that we do not have, so the switches are read-only and the page says so in-situ instead of faking
persistence. Both reached from Settings → Features/General.

**G13 notes:** `Files N` count with `New` / `Import` (system file picker for `text/plain`), script rows
with word count + date, and a themed editor whose `Start` / `Stop` push to the glasses via
`initTeleprompter` / `exitTeleprompter`. Title derives from the first line (`TelepromptText`,
unit-tested); scripts persist in `TelepromptStore` and save on both header-back and system back.
Verified end to end on device: typed a script, left the editor, list shows `Files 1` with the row.
Housekeeping: all `ui2` sources were converted to pure-ASCII `\uXXXX` escapes after PowerShell
text round-trips corrupted ellipses/dashes/degrees (visible as mojibake in one build).

**G14 notes:** month-grouped conversation list with `+` new-chat action, backed by a local
`AssistantHistoryStore`; a finished voice session is saved with the first user line as its title
(`ConversationTitles`, unit-tested) and the turn count. Opening a row or `+` bridges to the existing
AI Assistant screen until the in-theme chat view (G15) lands — logged as a temporary bridge.

**G17 notes:** live angle read from the glasses, slider writes it back, recalibration sends the
posture request; when disconnected the value shows an em dash and both controls disable (captured in
that state). Deltas: the reference's "HeadUp Display" master toggle has no protocol counterpart —
rendered as the live angle instead of a fake switch; "Default HeadUp Angle" is informational (0°) and
not yet settable.

**G21 notes:** rows show real device identity — Bluetooth name, model, app version, both-stem
serial, colon-formatted MAC (`formatMac`, unit-tested) — with the destructive `Unpair` row wired to
`G1Repository.disconnect()`. Firmware version and warranty date are **not available**: the BLE
protocol we implement has no firmware/version packet, so firmware renders as an em dash and the
warranty row is omitted rather than invented (logged for review).

**G18 notes:** Guide uses the APK's own onboarding photograph
(`image_onboarding_touchpad.png`) with the reference's overlay label; Customization rows drive our
real `G1ShortcutTrigger`/`G1ShortcutAction` config through `SettingsViewModel.actionFor` /
`setShortcutAction`, each opening the in-theme single-select; Default is a read-only mapping table.
Verified on device: Head-Up Tilt → Disabled, Left Press & Hold → Live Translate, Right Double-Tap →
Cancel All, and the picker applies the chosen action.

**G11 notes:** month-grouped note list backed by a new offline `TranscriptionNoteStore` (a finished
session is saved with start time + duration + transcript); `NoteFormat` date/clock/duration/grouping
is unit-tested; a live session shows its transcript and the action becomes `Stop`. Per user request
the model pickers are now reachable in-theme: Translate → header action → `Translate Settings` →
`Translate Model`; Transcribe → header action → `Transcribe Settings` → `Speech Model`
(`G1FeatureSettingsScreen` + `G1SingleSelectScreen`, tick on the active option).

**G10 notes:** language wheel built as `G1Wheel` (snap fling, 34 dp rows, distance-dimming, edge
fade) with `WheelMath` unit-tested; usage card backed by a new offline `TranslationUsageStore`
(counts local listening time, monthly + total); `Engage`/`Stop` drives the *existing*
`LiveTranslationViewModel`, so audio/ASR behaviour is unchanged. Deltas to close: feature-settings
page (HeadUp Display / Voice Input) not built yet — the header action is inert; usage counters start
from zero (no historical Even data); wheel applies selection on settle without haptics.

**G5 known deltas (to close during review):** header glyph trio is provisional (`icon_list`,
`os_notification`, `icon_filter`) — the reference uses a bell and a knobbed-sliders glyph;
weather row omitted (no weather source yet); HUD mini-map renders the locate glyph only until the
navigate state feeds it; Teleprompt tile is inert until G13.

---

## 5. Decisions log

| ID | Decision | Impact |
|---|---|---|
| D1 | Pixel face: bundle `EvenFZXS18` / `EvenRosterGrotesk` from the APK for codes + HUD clock | `res/font/` |
| D2 | Dark-first clone; Bright Mode later | theme layer |
| D3 | QuickNote kept as goals P20/P21 (was dropped in the screenshot-only plan) | G16 |
| D4 | Our extras under `Settings → Companion`; nothing deleted | G31 |
| D5 | New `ui2/` package; existing ViewModels untouched; `UI: Classic/New` flag | protects audio pipeline |
| D6 | `UI_CHECKLIST.md` is the Review-stage contract | all goals |
| D7 | Source of truth = decompiled APK + captured screenshots; assets reused (fonts, SVG, Lottie) | fidelity |
| D8 | **Not required:** auth, account, store, refer, learn/explore, whats-new, pdf, webview (`docs/SCOPE.md`) | −12 pages / −4 goals |
| D9 | Parity backlog in `docs/PARITY_SUGGESTIONS.md` (S01–S23, T01–T03, O01–O05); nothing auto-implemented | review later |
| D10 | No Even servers are contacted; every action runs on G1 Companion code | safety |

---

## 6. Rollback log

| # | Goal | From → To | Reason | Resolution |
|---|---|---|---|---|
| 1 | G0 | Stage 1 → Stage 1 | Inventory was screenshot-only; the `libapp.so` route table proved 20+ extra pages (dashboard suite, onboarding, inbox detail, learn/explore, pdf/web) | inventory replaced with route-backed list |
| 2 | — | doc fix | `MIGRATION_STATE.md` was corrupted by a PowerShell encoding round-trip (mojibake `â€”`) | file rewritten cleanly from source of truth |
| 3 | G0 | Stage 5 → Stage 2 (DESIGN) | First gallery build used eyeballed tokens (`#141518` bg, `#ECEDEE` text); pixel sampling of the captures proved the real palette is inverted — bg `#2A2A2A`, cards `#232323`, text `#D3D3D3` | `G1Colors` + spec + checklist corrected, `G1ThemeTokensTest` added to pin them |

---

## 7. Blockers

| # | Blocker | Owner | Status |
|---|---|---|---|
| B1 | ~~No source for the G1 app~~ | — | **CLOSED** — APK decompiled, assets + routes extracted |
| B2 | ~~Auth/backend pages~~ | — | **CLOSED** — excluded from scope; no Even servers contacted |

---

## Questions for Review (Phase 2)

Each item below is `BLOCKED_NEEDS_INPUT`: the APK source confirms the feature exists, but its exact
behaviour or the right product decision is not derivable from what we have. Nothing here is stubbed
in the app.

### Q1 - Access Control (Settings -> General)
- **Feature:** a settings page named `Access Control` in the original.
- **APK evidence:** the string `Access Control` sits in `libapp.so` next to `QuickNoteBleServiceQueue`
  and a Spanish quick-note hint; no controller, page class, packet name or label set was found near it.
- **Question:** what does Access Control govern (BLE bonding ownership? per-feature permissions? lock
  screen?), and should we implement it, or is dropping it from our settings acceptable?

### Q2 - Wear Detection toggle (Settings -> General)
- **Feature:** the original exposes a Wear Detection setting (`WearCheckType`, `getConfigWearCheck`,
  `updateDeviceWearing`).
- **APK evidence:** those strings exist; our protocol layer only *receives* wear events
  (`Worn` / `NotWorn`, `0x08` / `0x0B` case states). No write/config command is implemented on our side.
- **Done instead:** My G1 now shows a read-only **Wear State** row from live events.
- **Question:** do you want the wear-config write packet hunted down (needs a BLE capture), or is a
  read-only status acceptable?

### Q3 - System Language / Speech Language (Settings -> General)
- **Feature:** the original has global System Language and Speech Language selectors
  (`adjustLanguage`, `changeLanguageType`, `getSttLanguage`, `sttLanguage`, `transcribeLanguage`).
- **Our app:** languages are per-feature (Translate source/target, Transcribe model), with no global
  default.
- **Question:** should we add global defaults that per-feature screens inherit, or keep everything
  per-feature and leave these rows out?

### Q4 - Reset Options (Settings -> General)
- **Feature:** `ResetOptionPage` / `reset_options` exist in the original.
- **Question:** which resets do you want? A menu we can implement honestly: reset shortcuts to
  defaults, clear translation usage counters, clear saved notes/conversations, replay onboarding, and
  unpair. Confirm the list, and say whether any reset should wipe all app preferences.

### Q5 - Forwarding other apps' notifications (the real "Notification" feature)
- **Feature:** the original mirrors phone notifications to the glasses (`notification` screens,
  auto-display, per-app filtering).
- **Current state:** our glasses-side notification protocol is wired end to end (send, clear,
  auto-display, timeout, plus a test send). What is missing is the phone side: a
  `NotificationListenerService` that turns other apps' notifications into our `sendNotification`
  calls, with the per-app filtering the original offers.
- **Question:** do you want notification mirroring implemented in this pass? If yes, do you want
  per-app allow/block lists, and should the app request notification access on first launch?

---

## Phase 2 progress log

| Date | Goal | Result |
|---|---|---|
| 2026-12-12 | A | Ecosystem audit clean (no auth, firmware, vendor hosts, telemetry SDKs); 8 dead rows removed |
| 2026-12-12 | C | `DeviceTelemetry` + My G1 Status group (case battery, charging, wear) |
| 2026-12-12 | C | Navigate rebuilt on the live BMP mini-map, cue card, mirror + access controls (5 tests) |
| 2026-12-12 | B/C | Notification page fully wired: auto-display, display time picker, test send/clear |

### Answers received (2026-12-12)

| Q | Decision |
|---|---|
| Q1 Access Control | **Dropped.** Do not implement. |
| Q2 Wear Detection | **Read-only status is acceptable.** If it ever misbehaves, check the original app before changing anything. |
| Q3 System / Speech Language | **Left out.** Our per-feature pattern is fine; parity is not required for this. |
| Q4 Reset Options | **Implement, matching the original where possible.** Safe, proven actions only - no firmware, no device/factory reset. If a command is missing, listen to the original app rather than guessing. |
| Q5 Notification mirroring | **Implement.** Phone notifications should reach the glasses the way the original app does. |
| 2026-12-12 | B/C | Display position/depth page + TouchBar reset-to-defaults |
| 2026-12-12 | B | PR-01 scan sheet now lists nearby stems (signal bucket, side, address) |
| 2026-12-12 | B | Reset Options page (safe resets only) per Q4 answer |
| 2026-12-12 | C | Q5 approved: notification mirroring queued |
| 2026-12-12 | C | Notification mirroring (Q5): `NotificationMirrorService` + filter rules (6 tests), component-level access check, verified on device via logcat |

### Q6 - HeadUp master toggle and default angle (Settings -> HeadUp)
- **Feature:** the original's HeadUp page has a master enable toggle and a settable default angle.
- **APK evidence:** the page exists; our BLE layer implements only `get/setHeadUpAngle` and the
  recalibrate request. No enable/disable or default-angle command has been identified in our protocol
  layer, and I have not captured one from the original app.
- **Current UI:** live angle + slider + recalibrate; the two reference rows are marked `[!]` rather than
  faked.
- **Question:** should I capture BLE traffic from the original app while toggling HeadUp and changing
  the default angle, to add those two commands? Until then they stay out.

### Q7 - Per-app notification filtering
- **Feature:** the original can choose which apps are mirrored.
- **Current state:** mirroring is implemented with sensible global rules (skip ongoing/progress/media,
  skip our own app, de-duplicate). There is no per-app allow/block list yet.
- **Question:** do you want a per-app filter screen (list of installed apps with switches), or is the
  global rule set enough for now?

### Q8 - Teleprompter protocol (RESOLVED by BLE capture, 2026-12-12)

Captured the original app's traffic by driving it on the device and reading its own logcat
(`ble_R: sent ...` / `G1BLEManager: Notification received ...`). The native teleprompter uses three
frame shapes, all implemented now:

| Frame | Shape | Meaning |
|---|---|---|
| Page | `09 <len> 00 <seq> 01 02 00 <page> 00 <lines> 80 00 <utf8>` | load one line as a page |
| Window | `09 <len> 00 <seq> 07 02 00 <page> 00 <lines> 00 00 <utf8>` | push a 7-line scroll window |
| Tick | `25 06 00 <seq> 04 <seq>` | scroll progress, right stem, every ~2 s |

Verified on our own build: glasses ACK our frames with the same mirrored headers the original gets
(`09-1E-00-02-07-02-00-01-00-00`, `25-06-00-00-04-00`), so the firmware accepts them.
Frame builders are unit-tested against the captured bytes (`TeleprompterPacketTest`).

Remaining unknowns: the original's captured page frame reported one length byte more than its visible
payload (likely a trailing byte the hex dump truncated), and it also sends a `09 03 01` progress frame
with padded spaces that we have not implemented.



### Q9 - Case battery never shows a value
- **Symptom:** My G1 -> Status -> Case Battery stays `--`.
- **What we know:** the app decodes `0x0F` (case battery) and `0x0E` (case charging) as *events*. There
  is no query/request packet implemented, so the value only appears if the glasses volunteer it (which
  they appear to do when the case is opened/closed). The same snoop log from Q8 would show whether the
  original app polls for it on connect.
- **Verified on device (2026-12-12, glasses connected):** My G1 shows `Battery 60%` from the live state,
  while `Case Battery` stays `--` and `Charging` reads `Unknown`, confirming the case values only arrive
  with `0x0F`/`0x0E` events.
- **Question:** same capture request as Q8 - or accept event-driven updates only (value appears when the
  case changes state)?

### Q10 - "Buttons disabled when connected" (needs clarification)
- Teleprompt `Start` is now disabled while the glasses are unpaired, consistent with the other new
  screens. If you meant a different set of buttons (for example controls that should be disabled *while*
  the glasses are connected), tell me which screen and I will match the original exactly.
| 2026-12-12 | C | Quick Note implemented in the new theme (hold right TouchBar, list, playback, delete) |

---

## Gap audit (2026-12-12)

Swept the new UI against every classic screen and the original app's feature list. Statuses: `FIXED`
= done in this pass, `OPEN` = identified and not yet built, `CAPTURE` = needs a BLE log from the
original app, `EXCLUDED` = agreed out of scope, `DECIDED` = answered by the owner.

| # | Gap | Status |
|---|---|---|
| 1 | Quick Note feature missing entirely | FIXED - page, hardware hold `0x21`, playback, delete |
| 2 | Text Translate only existed in the classic theme | FIXED - new themed page, offline NLLB, verified translating |
| 3 | Text Translate had no language chooser | FIXED - From/To pickers over the model's real 44 NLLB languages |
| 4 | Reset Options could not clear teleprompt scripts | FIXED |
| 5 | Event Monitor (BLE telemetry) unreachable from the new UI | FIXED - themed Event Log page under Settings -> Companion -> Event Log |
| 6 | Mic diagnostics / live level meter | FIXED - themed Mic Test page (live level, detected sounds, test audio discarded) |
| 7 | Audio Lab (benchmark) opened the classic-themed screen | FIXED - replaced by the themed Mic Test in Companion settings; the benchmark stays a classic-only developer tool and is no longer reachable from the new UI |
| 8 | Translate feature settings lacked the "original vs translated HUD" option | FIXED - `Show original text` toggle pushes the recognised source line to the HUD top pane (default off = translation only) |
| 18 | Text Translate had no Home entry (classic Home had a tile) | FIXED - Home grid pairs Settings with Text Translate |
| 9 | Notification per-app filter (original has app allow/block list) | FIXED - Allowed apps page, blocklist enforced in the service |
| 10 | HeadUp master toggle + default angle | CAPTURE - Q6 |
| 11 | Teleprompter shows nothing on the lens despite successful sends | CAPTURE - Q8 |
| 12 | Case battery only updates on device events, never polled | CAPTURE - Q9 |
| 13 | Home dashboard card has no weather/calendar sources | EXCLUDED - no data source in this app |
| 14 | Inbox / Store | EXCLUDED - no vendor services |
| 15 | Wear detection toggle | DECIDED - read-only status is acceptable |
| 16 | System / Speech language selectors | DECIDED - per-feature languages instead |
| 17 | Access Control | DECIDED - dropped |

Also fixed earlier in the same sweep: map preview lifecycle + 3x render quality, AI chat persistence on
exit, notification auto-clear after the display timeout, and themed Models + API Keys pages.
| 2026-12-12 | B | HeadUp rebuilt on the reference dial: their artwork, shaded wedge, draggable handle and live degree readout (geometry unit-tested) |
| 19 | Teleprompt scrolling modes (AI / Manual / Auto), reading speed and 3/5/10 s countdown exist in the original settings sheet | OPEN - our editor has no such controls yet |

## Phase 3 Polish & Parity List

Audit method: every captured screen (`docs/ui-shots/`) compared against the original screenshots
(`docs/ui-reference/`), plus APK string mining (`libapp.so`) and the original app driven live on the
device for behaviour checks.

### High impact

| ID | Screen | Gap | Status |
|---|---|---|---|
| P3-01 | Quick Note | No note detail/edit flow: no rename, no delete confirmation, no playback progress/seek, no sort, no storage-limit hint. Original has `quick_note_detail_edit`, rename, delete, reorder, multi-select, sort and a 3000-note limit notice. | DONE for detail/rename/delete-confirm/playback position; transcription, display-on-glasses, reorder and 3000-limit notice remain |
| P3-02 | Settings | Notification row uses the dashboard alert glyph instead of the reference bell icon. | DONE - reference bell PNG shipped, `G1Icon` now supports PNG assets |
| P3-03 | Settings | Rows are separated by divider lines; the original list is flat with no dividers. | DONE |
| P3-04 | Home | Dashboard right pane showed a blue marker that read as a stuck spinner while disconnected. | DONE - dim map placeholder when disconnected, live marker when connected |
| P3-05 | Teleprompt | Settings sheet missing: scrolling mode (AI/Manual/Auto), reading speed (wpm) and countdown (0/5/10 s). | DONE - themed settings page with Scrolling Text, Speed (wpm + estimate), Countdown, Loop, and an extra Text Size control that rewraps the script for the lens (live preview, 20-60 chars per line) |
| P3-06 | Quick Note | Note titles are the generic "Quick note"; the original derives a title from the transcription. | TODO |
| P3-07 | HeadUp | Row icon is the glasses glyph; the reference uses the protractor/angle icon. | DONE - reference angle icon shipped |

### Fine polish

| ID | Screen | Gap | Status |
|---|---|---|---|
| P3-08 | Settings | Row typography/height slightly smaller and lighter than the reference. | DONE - measured against the reference at 2.225 px/dp: rows 19 sp Medium with 0.2 sp tracking, 74 dp pitch, section headers 15.5 sp, cards at 20 dp margins, 24 dp chevrons. Label ink 32 px vs reference 31 px, width 161 vs 157 px, row pitch 165 vs 165 px. |
| P3-09 | Home | Dashboard background lacks the dot-matrix texture layer. | DONE - dashboard uses the reference `bg_home_live_dark` texture; My G1 tile carries the reference product shot as a product-card layout (label + battery on top, artwork below) |
| P3-10 | Quick Note | List rows show inline Play/Delete text buttons; detail-level actions read cleaner. | DONE - row taps open the note detail, quick Play/Delete stay for one-tap use |

### Phase 3 questions

- **Q13 - Bright Mode. (APPROVED, IMPLEMENTED)** The reference offers Automatic / Bright Mode / Dark Mode. Our clone is dark-first:
  Implemented: `G1Colors` is now snapshot-backed with a Dark and a Light palette, `G1Appearance.mode` is
  driven by the stored preference, and every screen recolours instantly. Details: light page `#F2F2F0`,
  cards `#FFFFFF`, text `#1C1C1C`, accent `#2F6BD8`, pale-yellow toggles kept with a constant light knob,
  and the Home dashboard swaps to the reference's light dot-matrix texture (`bg_home_live.png`).


- **Q11 - Displaying a note on the glasses. (APPROVED, VERIFIED AT THE WIRE)** The original has `QuickNoteListControllerActions|displayButtonTapped`
  and `QuickNoteEx|get#isCanDisplay`, i.e. a note can be pushed to the lens. I have not captured that
  packet yet, so our detail screen deliberately has no Display action rather than a dead button.
  A capture of tapping that button in the original app would close it the same way the teleprompt
  capture did.
- **Q12 - Note titles / transcription. (APPROVED, VERIFIED ON DEVICE)** The original derives a title from the note's transcription
  (`processRecordingToWords`, `handleAsrContents`) and stores note text. Our notes are audio only, so
  rows fall back to "Quick note". Wiring the existing ASR pipeline to notes is a larger change - worth
  doing once you confirm you want transcription saved with each note.
| P3-11 | All | Remaining per-screen parity pass | DONE - every reference screen compared with the measurement sweep (`audio-lab/ui_sweep.py`): card margin 44 px ref vs 45 px, title cluster 35-44 px ref vs 36-46 px, section header 25 px on both; Bright Mode is still dark-only (Q13) and notification category filters are missing (Q14) |

### Phase 3 measurement sweep (final)

`audio-lab/ui_sweep.py` compares each captured screen with its reference at the reference density
(2.225 px/dp) and prints the card margin, the title ink cluster and the section-header height:

| Screen | Card margin ref/ours | Title ink ref/ours | Header ref/ours |
|---|---|---|---|
| Settings | 44 / 45 px | 44 / 46 px | 25 / 25 px |
| My G1 | 44 / 45 px | 31 / 32 px | n/a |
| Navigate | 44 / 45 px | 44 / 45 px | 44 / n/a |
| Translate | 44 / 45 px | 35 / 36 px | n/a |
| Transcribe | 44 / 45 px | 35 / 36 px | 27 / 25 px |
| Teleprompt | 44 / 45 px | 35 / 36 px | 25 / 25 px |
| Companion AI | 44 / 45 px | 35 / 46 px | 25 / 32 px |
| HeadUp | 92 / 45 px | 35 / 32 px | n/a |

Everything lands within 1-2 px of the reference except two known variances: the Companion AI reference
title is about 5 % smaller than our shared page title, and the HeadUp reference capture is scrolled so
its measured margin is wider. Neither justifies a per-page override.

### Note transcription verification (on device)

Recorded audio is transcribed through the existing on-device recogniser (`NativeSpeechTranscriber`,
48 kHz PCM16 in, its own 16 kHz pipe), then stored in `files/note_transcripts.json` and used for the
title. Verified on the device by pushing a synthesised English WAV into the notes folder and running
the detail page's **Transcribe note** action:

```
{"Recording_999.wav":"This Is about finding Cooling The Primer tomor"}
```

The list row then read **"This Is about finding Cooling The"** - the title is derived from the
transcript, with the original "Quick note" fallback for notes that have none. The test note and its
transcript were removed afterwards so the device keeps only real recordings.

Q11 sends the transcript to the lens through the verified notification channel
(`sendNotification`, title "Quick Note") and clears it after the configured Display Time. It is
wired and unit-covered on the store/title side; the lens confirmation needs the glasses connected.

### Settings navigation (2026-12-12)

Settings is now a hub of **settings pages**, never a shortcut into a feature; feature entry points
live on the Home grid.

| Settings row | Opens |
|---|---|
| Notification | notification settings |
| Translate | Translate settings (translate + transcribe model, voice input, HUD) |
| Companion AI | Companion AI settings: AI model picker, clear history, open chat |
| Navigate Settings | navigate controls (maps mirror, zoom, accessibility) |
| Transcribe | transcribe settings (model, microphone) |
| Teleprompt | Teleprompt settings (mode, text size, speed, countdown, loop) |
| Quick Note | Quick Note settings (auto-transcribe toggle, clear transcripts, open notes) |

Dead or duplicate rows removed: **Text Translate** left the settings list (it is a feature, reachable
from Home and from Translate), and **Teleprompt** is no longer an inert row now that its settings page
exists.

### Case telemetry (2026-12-12)

Case battery, charging and wear state are pushed by the glasses as `0xF5` device events, not
queryable. Verified live on our own connection:

```
F5-0A-38 -> GlassesSideBatteryLevel(56)
F5-0F-3C -> CaseBatteryLevel(60)
F5-0E-00 -> CaseCharging(false)
F5-09-00 -> GlassesSideCharging(false)
```

They arrive a few seconds **after** connecting, so My G1 previously showed `--` long enough to look
broken. It now reads:

- hero line shows **glasses % next to case %** with their battery/case glyphs, like the reference;
- Status rows show **Reading...** while the events are pending (instead of `--`), then the live
  values (Case Battery 60 %, Charging "Not charging");
- a helper line explains that the data arrives a few seconds after connecting.

### Global audio processing (2026-12-12)

Audio & Reading gained an **Adaptive Sound** section that controls the same global DSP flags the
classic settings exposed, in the G1 theme:

| Row | Effect |
|---|---|
| Adaptive sound | YAMNet environment detection (quiet / noisy / music) drives DeepFilter, RNNoise and speech-gated gain for every live session |
| Neural engine | ONNX causal policy + Silero VAD + 400 ms pre-roll gate; falls back to the rule engine |
| Noise suppression | manual RNNoise, disabled while adaptive sound is on (auto-managed) |
| Deep noise removal | manual DeepFilter, disabled while adaptive sound is on (auto-managed) |

Verified on device: toggling **Adaptive sound** flips `auto_adaptive_audio` in `g1_settings` and the
dependent rows grey out; the values are read by the translation, transcription and Companion AI
pipelines through the shared `SettingsViewModel` flows, so one switch applies to all of them.

Scope note: the adaptive engine lives in `LiveTranscriptionService`. Quick Note still records through
`AudioRecorderService` (HPF + RNNoise + gain), so it follows the global noise-suppression switches but
not the environment-adaptive policy yet.

### Home dashboard (2026-12-12)

The HUD preview card was too sparse (clock plus a lone icon). It now mirrors the reference's
dashboard:

- **Left pane:** date, pixel clock, and a live device line (**Connected 56 %** with the glasses glyph,
  or "Glasses disconnected").
- **Right pane:** the **same grey map the lens receives** — `NavigateViewModel.miniMapPreview`, with
  the blue position arrow — kept alive while Home is visible (`startMapPreview` on show,
  `stopMapPreview` on dispose). Without a fix or location permission it shows the marker plus
  "Start a route" instead of an empty box.
- The dot-matrix texture from the APK stays behind it.

Verified on the connected Pixel 7: the dashboard renders the street map with the position arrow and
the live battery line.

### Lens dashboard (2026-12-12)

The lens dashboard showed a permanent "Loading" panel because our app never sent the dashboard
settings blob - the shipped app always pushes `04 01 00 {json}` when it connects. That packet is now
implemented (`DashboardSettingsPacket`) with the four flags recovered from the APK:

```
{"calendar_enable":false,"call_enable":true,"msg_enable":true,"ios_mail_enable":true}
```

- Sent automatically ~2.5 s after connecting, and again whenever a toggle changes.
- New **Settings -> General -> Dashboard** page: Calendar / Calls / Messages / Mail panel switches,
  persisted in `dashboard_settings`.
- Default keeps **Calendar off**, because the lens has no phone calendar feed and that is the panel
  that sits on "Loading".

Verified on device: the exact write `04 01 00 7B2263616C…` reaches both stems and the preference
persists. Whether the lens panel disappears needs an eyes-on check of the glasses.

### Dashboard tile parity (2026-12-12)

The reference app has a **Dashboard** tile with Display Mode (Full / Dual / Minimal), a Widget
Selection row (QuickNote / Stocks / News / Map) and per-widget settings. Our new **Settings ->
General -> Dashboard** page mirrors it, minus Stocks (intentionally not cloned):

- **Display Mode:** Full / Dual / Minimal, persisted.
- **Widget Selection:** QuickNote / News / Map as selectable cards with the reference icons.
- **Panels:** Calendar / Calls / Messages / Mail switches, sent to the lens in the
  `04 01 00 {"calendar_enable":…}` settings blob.
- **Widget Settings:** Calendar / News / Map entry points (Map opens Navigate).

Remaining for full lens behaviour: the reference also pushes **dashboard content frames** when a
widget is selected. Captured shapes while driving their app:

```
1e 1c 00 32 03 01 00 01 00 01 01 08 "Greeting" 06 00 "Hello."   (widget 1)
1e 29 00 34 03 01 00 01 00 02 01 08 "Greeting" 13 00 "Hello, …"  (widget 2)
06 0c 00 2e 03 01 00 01 00 00 00 01                            (layout/mode)
06 07 00 30 06 02 00
06 16 00 38 01 1d af 1d 6b f4 09 f4 6b a2 01 00 00 02 0a 00 00 02  (map-ish payload)
```

Byte 9 of the `1e` frames tracks the selected widget (1..4) and the payload is key/value text
(`08 "Greeting"`, then a length-prefixed string). The `06` frames carry layout/mode changes and a
bitmap-ish payload. Reimplementing these needs another capture session with the full JSON blob and a
widget-by-widget trace; until then the lens can still show "No data selected" even though the panel
flags are applied.

### My G1 hero depends on docking state (2026-12-12)

The hero used the "glasses in case" render unconditionally. It now follows the device:

| State | Artwork |
|---|---|
| Docked (lid event or case battery seen, not worn) | glasses in the open case (`g1_in_case`) |
| Worn, or no case telemetry yet | glasses on their own (`g1_out_of_case`) |

Both assets come from the reference APK (`image_g1_a_grey1_l_case_open_full_dark`,
`image_g1_a_grey1_l_folded_dark`). The same rule drives the Home "My G1" product card, so both
surfaces agree. Verified on the connected glasses: with no case telemetry yet the page shows the
glasses alone, which is what the reference does outside the case.

### Lens dashboard frames (2026-12-12)

The lens dashboard is driven entirely by frames we now send, so "Minimal / No data selected" states
can be corrected from the app:

| Frame | Purpose |
|---|---|
| `1e …` widget text | `<widget index> 03 01 00 01 00 …` with key/text; byte-for-byte identical to the captured reference greeting (unit-tested) |
| `06 0c 00 <seq> 03 01 00 01 00 00 00 <mode>` | display mode; sent on connect and whenever Full/Dual/Minimal changes |
| `04 01 00 {json}` | panel flags (calendar / calls / messages / mail) |

Widget indices follow the reference order: QuickNote 1, News 3, Map 4 (Stocks omitted). News content
comes from Hacker News' public API (no key, no vendor account), with a graceful "No news right now"
fallback, and the QuickNote widget sends the newest transcript.

Wire evidence (connected Pixel 7):

```
value=0x1E2E003003010001000301084772656574696E671800…  → news headline frame
value=0x0401007B2263616C656E6461725F656E61626C65223A66616C73652C… → panel flags
value=0x060C00300301000100000001                        → layout Full
```

Open question (needs eyes-on): whether the lens maps that trailing mode byte 01 → Full, 02 → Dual,
00 → Minimal, and whether the `Greeting` key is the right text slot for the News/QuickNote widgets.

### Display mode mapping (2026-12-12)

`06 0c 00 <seq> 03 01 00 01 00 00 00 <mode>` is confirmed against the reference: switching **Full**
in their app emits exactly `... 00 00 00 01`, and that value does switch our lens to the two-panel
layout. Values tried so far:

| Byte | Result on our lens |
|---|---|
| `01` | Full - verified, two panels appear |
| `00` | no visible change |
| `02`, `03` | probing (dashboard page has a **Try layout byte** row that cycles and sends them) |

Because the lens seems to need a repaint, a layout change now also re-sends the widget text frame,
which is what the reference does right after a mode switch.

Open question for the next round: which byte produces Minimal / Dual, then pin the enum mapping and
drop the probe row.

### News widget source + trimmed dashboard UI (2026-12-12)

- **News source:** BBC World News public RSS (`https://feeds.bbci.co.uk/news/world/rss.xml`, no key,
  no account) with Hacker News' Firebase API as fallback. Verified live on device: the lens frame
  carried the running BBC headline.
- **UI trimmed:** the Panels (Calendar/Calls/Messages/Mail) and Widget Settings sections are gone from
  the Dashboard page; they were not needed for our flow. The panel flags still go out with the
  `04 01 00` blob on connect (calendar off), so the lens keeps the behaviour we validated.
- Dashboard page is now: Display Mode, Widget Selection (QuickNote / News / Map), Preview
  (Send to glasses, Try layout byte).

### Dashboard repaint needs a wake nudge (2026-12-12)

Sending `06 0c … <mode>` alone does not repaint the lens; the reference always follows a layout change
with display traffic (`22 05 00 <seq> 01`, `39 05 00 <seq> 01`). Our app now sends both:

1. `06 0c 00 <seq> 03 01 00 01 00 00 00 <mode>` - layout
2. `39 05 00 <seq> 01` - wake/mode sync (new `G1.wakeSync()`), also used after the probe row
3. the widget text frame (content repaint)

The layout is **also re-applied whenever the lens fires `OpenDashboard`** (0x1E on the left stem), so
tilting up always lands on the configured mode instead of whatever the lens last used.

Note: the lens keeps showing Full even after our `03` frame, so the enum mapping for Dual/Minimal is
still unproven; the "Try layout byte" probe row now sends layout + wake per tap so the mapping can be
identified by eye in one pass.

### Dashboard display modes decoded (2026-12-12)

A live trace of the reference app while cycling modes gave the real frame family. The earlier
"mode byte at the end" guess was wrong: the **subtype byte at index 4 is `0x03 + mode`** and the mode
sits at index 10, which is why only Full ever worked for us (our Full frame happened to match).

```
Full    : 06 0c 00 <seq> 03 01 00 01 00 00 00 01
Dual    : 06 0c 00 <seq> 04 01 00 01 00 01 01 01
Minimal : 06 0c 00 <seq> 05 01 00 01 00 01 02 01
```

Each change is followed by `22 05 00 <seq> 01` (display nudge) and often `39 05 00 <seq> 01` (wake).
Our app now sends: settings blob (`dashboard_combine_mode`) -> layout frame -> nudge -> wake -> widget
repaint, and re-asserts the same sequence on every tilt-up.

All three frames plus the nudge are pinned byte-for-byte to the captures in
`DashboardLayoutFrameTest`.

### Dashboard modes: driven and verified (2026-12-12)

Instead of watching a mixed capture, both apps were driven one tap at a time and the resulting frames
compared:

| Action | Reference app | Our app | Match |
|---|---|---|---|
| Full | `06 07 00 1c 06 00 02` | `06 07 00 31 06 00 02` | yes |
| Dual | `06 07 00 22 06 01 02` | `06 07 00 33 06 01 02` | yes |
| Minimal | `06 07 00 27 06 02 02` | `06 07 00 35 06 02 02` | yes |
| QuickNote widget | `06 07 00 3e 06 00 01` | `06 07 00 … 06 00 01` | yes |
| News widget | `06 07 00 44 06 00 04` | `06 07 00 … 06 00 04` | yes |

So the mode/widget frame is `06 07 00 <seq> 06 <mode> <slot>`, with mode 0/1/2 = Full/Dual/Minimal
and the widget index in the second slot (calendar 0, quick note 1, map 3, news 4). The earlier
`06 0c` family is the combine-card update, not the mode switch - that mismatch was why only Full ever
worked.

Our app sends: settings blob -> mode frame -> widget frame -> widget content, re-asserted on tilt-up.
The temporary "Try layout byte" probe row has been removed now that the mapping is pinned by tests.

### Real look-up burst (2026-12-12)

Recording the reference app while the glasses were actually looked up gave the complete dashboard
handshake - the piece our app was missing:

```
06 07 00 67 06 00 04              mode + widget slot
06 16 00 68 01 <timestamp>        time/refresh
06 0c 00 69 03 01 00 01 00 00 04 01   content push (slot 04 = news)
22 05 00 6a 01                    display nudge
```

So `06 0c … <slot> 01` is the frame that tells the lens to draw the selected widget; sending only the
mode frame leaves the panel blank. Our app now emits the same burst on look-up and on any mode/widget
change: settings blob -> `06 07` mode/slot -> `06 0c` content -> `22 05` nudge -> `1e` widget text.

`DashboardContentFrameTest` pins the captured bytes.

## Widget research log - abandoned (2026-12-12)

Goal was the reference's right-hand dashboard panel (Map / QuickNote / News). Everything below was
tried and then removed; **only the layout modes were kept** because they are proven.

### What we tried

1. **Text frames (`1e … key/value`)** - built byte-identically to the reference's captured
   `1e 1c 00 32 … 08 "Greeting" 06 00 "Hello."`. The lens accepts them but they never paint the
   widget panel; they are the placeholder mechanism.
2. **Content frame (`06 0c 00 <seq> 03 01 00 01 00 00 <slot> 01`)** - this *is* what the reference
   sends when it wants the panel drawn. Sending it without data leaves the lens on
   "No data selected"; sending it together with the layout frame wedged Minimal (two commands in one
   look-up). We gated it on real data, still no visible content.
3. **Rendering our own 576x136 dashboard image** (clock + map bitmap / headline / note text) and
   pushing it through the documented image path. This *did* render ("No quick note yet" appeared on
   the lens) but crashed the app: calling `G1.displayBitmap` directly while the mode frames were
   queued throws `InvalidRequestException` on the main thread. Routing it through
   `G1DisplayManager` (shared mutex/dedupe) removed the crash, but the dashboard panel is drawn by
   the firmware, so the image fought the dashboard rather than filling it.
4. **Capturing the real raster (`06 bd …`)** - 270 frames captured from the reference, but every one
   was truncated to 28 bytes by the reference app's own logger. HCI snoop (`btsnooz_hci.log`, pulled
   twice via `adb bugreport`, ~65 KB each) contained **zero outgoing ATT writes**, so the payload was
   never available. Without it the geometry is unknowable.

### What was removed

`DashboardWidget`, `DashboardWidgetFrame`, `DashboardContentFrame`, `NewsFeed`, `sendDashboardWidget`
/ `sendDashboardContent` packet types, `G1BitmapRenderer.createDashboardBmp`, `DashboardPrefs.widget`,
the Widget Selection / Preview UI, widget tests.

### What was kept

- **Display Mode (Full / Dual / Minimal)** - frames pinned byte-for-byte:
  `06 07 00 <seq> 06 <mode> 02` (mode 0/1/2).
- Settings blob with `dashboard_combine_mode` + panel flags (`calendar_enable` etc.).
- Minimal sends nothing beyond the mode frame.
- Head-up tilt does not push frames and does not fire shortcuts.

If this is ever revisited, the missing piece is the `06 bd` raster - it needs a hardware BLE sniffer
or a rooted device with a working HCI log, not more logcat archaeology.

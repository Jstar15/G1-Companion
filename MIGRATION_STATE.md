# MIGRATION_STATE.md

**Project:** port the Even G1 application's UI/theme onto **G1 Companion**
**Role:** Senior UI Migration Engineer (strict SDLC state machine)
**Last updated:** 2026-12-12
**Current stage:** `Goal 0 — Stage 1: PLAN` (in progress, blocked on one input — see §2)
**No application code may be written until Goal 0 stages 1–2 are complete.**

---

## 1. Workspace inspection (Stage 1 evidence)

### Target app — `G1-Companion` (`C:\Users\Jordan\workspace\G1-Companion`)
```
app/src/main/java/com/example/fahrplan/
├─ ui/components/   AutoAudioTelemetryCard.kt · SharedComponents.kt
├─ ui/navigation/   G1App.kt                 (14 routes, single NavHost)
├─ ui/screens/      14 screens (list below)
└─ ui/theme/        Color.kt · Type.kt · Shape.kt · Theme.kt   (Material 3, light+dark Apple-ish)
app/src/test/java/...  59 unit tests (JVM)
audio-lab/              device + PC benchmark harnesses (adb, sherpa-onnx, python)
```
Existing routes: `splash · home · live_translation · text_translation · live_transcription ·
ai_assistant · navigate · mic_loopback · downloader · settings · device_settings · shortcuts ·
event_monitor · audio_benchmark`.

Existing theme tokens are Material-3 and **do not match** the target (`Color.kt` is Apple
light/dark: `#F5F5F7`, `#0B0E14`, primary `#0066CC`/`#0A84FF`). The clone needs its own token layer.

### Source app — `Even G1` (`com.even.g1`, versionName 1.6.5)
- Installed on the Pixel 7 (`29151FDH2002KJ`), **no source tree available anywhere on disk**
  (checked `C:\Users\Jordan\workspace` and `C:\Users\Jordan\Downloads`).
- Distribution is a signed APK; the only non-reverse-engineering access is the running app.

---

## 2. CONSTRAINT — "inspect the source code" is not possible as written

Core Rule #1 says *"inspect the actual source code (routes, screens, views, styles, theme files)"*
of `[PATH_TO_G1_APP]`. That path does not exist: the G1 app is a closed-source APK.

Existing evidence base (already captured, machine-readable):
`docs/ui-reference/*.png` · `docs/ui-reference/probe/*.png` + `*.txt` (uiautomator element trees with
bounds) · `docs/UI_SPEC.md` (dp-accurate anatomy) · `audio-lab/ui_probe.py` (repeatable capture).

**Decision required (blocks Goal 0 Stage 2):**
| Option | Meaning | Trade-off |
|---|---|---|
| **A (default, recommended)** | Device capture is the source of truth: screenshots + element trees, no decompilation | matches the earlier "by eye, not their code" instruction; cannot read exact hex/vector values, only sampled ones |
| B | You provide the G1 source repo or path | satisfies Rule #1 literally; needs the path |
| C | I pull the APK and statically inspect resources (decompile) | contradicts the earlier instruction and carries IP/legal risk |

Until A/B/C is chosen, Goal 0 Stage 2 (DESIGN) must not start. Stage 1 inventory below is
therefore **evidence-backed but capture-derived**.

---

## 3. Goal 0 — Page inventory (Stage 1 deliverable)

Every page, modal, sheet and sub-view found so far, with the evidence that proves it exists and the
target file in our app. `captured` = screenshot + element dump already in
`docs/ui-reference/probe/`.

| ID | G1 page / view | Evidence | Captured | Our target (new file) | Wave |
|---|---|---|---|---|---|
| P01 | Home (grid + HUD preview + top bar) | `probe/home.png` | ✅ | `ui2/screens/HomeScreen.kt` | 1 |
| P02 | My G1 (device page) | `probe/my_g1.png` | ✅ | `ui2/screens/MyG1Screen.kt` | 1 |
| P03 | Device Info (key/value table + Unpair) | `probe/device_info.png` | ✅ | `ui2/screens/DeviceInfoScreen.kt` | 2 |
| P04 | Translate (usage card + wheel pair + Engage) | `probe/translate_page.png` | ✅ | `ui2/screens/TranslateScreen.kt` | 1 |
| P05 | Translate — feature settings (HeadUp Display, Voice Input) | `probe/settings_translate.png` | ✅ | `ui2/screens/feature/TranslateSettings.kt` | 1 |
| P06 | Language wheel picker (2-column wheel) | `probe/picker_left.png` | ✅ | `ui2/components/LanguageWheel.kt` | 1 |
| P07 | Transcribe (month-grouped notes) | `probe/transcribe.png` | ✅ | `ui2/screens/TranscribeScreen.kt` | 1 |
| P08 | Transcribe — note detail | — | ❌ | `ui2/screens/NoteDetailScreen.kt` | 3 |
| P09 | Teleprompt (Files list, New, Import) | `probe/teleprompt.png` | ✅ | `ui2/screens/TelepromptScreen.kt` | 1 |
| P10 | Teleprompt — editor | — | ❌ | `ui2/screens/TelepromptEditorScreen.kt` | 3 |
| P11 | Even AI — history list | `probe/even_ai.png` | ✅ | `ui2/screens/AssistantScreen.kt` | 1 |
| P12 | Even AI — chat interior | — | ❌ | `ui2/screens/AssistantChatScreen.kt` | 2 |
| P13 | Navigate (map, search, favorites) | `probe/navigate.png` | ✅ | `ui2/screens/NavigateScreen.kt` | 1 |
| P14 | Settings (Features + General) | `probe/settings.png` | ✅ | `ui2/screens/SettingsScreen.kt` | 1 |
| P15 | Settings → Notification | `probe/settings_notification.png` | ✅ | `ui2/screens/settings/NotificationSettings.kt` | 2 |
| P16 | Settings → Notification → Display Time picker | — | ❌ | (inside P15) | 3 |
| P17 | Settings → Theme (Automatic/Bright/Dark) | `probe/settings_theme.png` | ✅ | `ui2/screens/settings/ThemeSettings.kt` | 2 |
| P18 | Settings → Access Control | probe opened Android app-info (bad tap) | ❌ | `ui2/screens/settings/AccessControl.kt` | 3 |
| P19 | Settings → Reset Options | — | ❌ | `ui2/screens/settings/ResetOptions.kt` | 3 |
| P20 | Settings → Wear Detection | row seen only | ❌ | `ui2/screens/settings/WearDetection.kt` | 3 |
| P21 | Settings → System Language (wheel?) | row seen only | ❌ | `ui2/screens/settings/SystemLanguage.kt` | 3 |
| P22 | Settings → Speech Language (wheel?) | row seen only | ❌ | `ui2/screens/settings/SpeechLanguage.kt` | 3 |
| P23 | HeadUp Settings (angle, recalibrate, default) | `probe/headup_settings.png` | ✅ | `ui2/screens/HeadUpScreen.kt` | 2 |
| P24 | TouchBar Control (guide, customization, default table) | `probe/touchbar_control.png` | ✅ | `ui2/screens/TouchBarScreen.kt` | 1 |
| P25 | Inbox | row seen only | ❌ | `ui2/screens/InboxScreen.kt` | 3 |
| P26 | Store | row seen only | ❌ | inert row (no screen) | — |
| P27 | Pairing / scan flow | partial (our flow only) | ❌ | `ui2/screens/PairingSheet.kt` | 1 |
| P28 | Dashboard / HUD preview detail | card seen, detail unopened | ❌ | `ui2/screens/DashboardScreen.kt` | 2 |
| P29 | Notification bell sheet | icon seen only | ❌ | `ui2/components/NotificationSheet.kt` | 2 |
| P30 | Top-left menu / drawer | icon seen only | ❌ | `ui2/components/NavDrawer.kt` | 2 |
| P31 | "Engaged" running states (Translate, Transcribe, Teleprompt) | — | ❌ | part of P04/P07/P09 | 2 |
| P32 | Offline / error / permission states | — | ❌ | cross-cutting | 2 |
| P33 | QuickNote | card seen | — | **dropped** (decision D3) | — |
| P34 | Our extras (Audio Lab, Models, API keys, Dev, Read Pace, Audio UI) | our app | n/a | `ui2/screens/settings/Companion*.kt` | 1 |

**Inventory is not final.** Any page discovered later forces a rollback to Goal 0 / Stage 1 (§7).

---

## 4. Goal queue

Each Goal = one page (or one shared primitive for Goal 0) and must pass all 5 stages.

| Goal | Scope | Wave | Status |
|---|---|---|---|
| **G0** | Foundation: tokens (colour/type/shape/space), pixel font (decision D1 = A), shared primitives (`ScreenScaffold`, `SectionHeader`, `GroupCard`, `ListRow`, `GridCard`, `WheelPicker`, `ToggleRow`, `ChevronRow`, icon set) | 1 | **Stage 1 in progress** |
| G1 | Home (P01) | 1 | PENDING |
| G2 | My G1 (P02) | 1 | PENDING |
| G3 | Device Info (P03) | 2 | PENDING |
| G4 | Translate (P04) | 1 | PENDING |
| G5 | Language wheel picker (P06) | 1 | PENDING |
| G6 | Translate feature settings (P05) | 1 | PENDING |
| G7 | Transcribe (P07) | 1 | PENDING |
| G8 | Note detail (P08) | 3 | PENDING |
| G9 | Teleprompt list (P09) | 1 | PENDING |
| G10 | Teleprompt editor (P10) | 3 | PENDING |
| G11 | Assistant history (P11) | 1 | PENDING |
| G12 | Assistant chat (P12) | 2 | PENDING |
| G13 | Navigate (P13) | 1 | PENDING |
| G14 | Settings shell (P14) | 1 | PENDING |
| G15 | Notification settings (P15/P16) | 2 | PENDING |
| G16 | Theme settings (P17) | 2 | PENDING |
| G17 | HeadUp settings (P23) | 2 | PENDING |
| G18 | TouchBar/Shortcuts (P24) | 1 | PENDING |
| G19 | Pairing sheet (P27) | 1 | PENDING |
| G20 | Companion settings group (P34) | 1 | PENDING |
| G21 | Dashboard preview (P28) | 2 | PENDING |
| G22 | Notification sheet (P29) | 2 | PENDING |
| G23 | Nav drawer (P30) | 2 | PENDING |
| G24 | Wear detection (P20) | 3 | PENDING |
| G25 | System/Speech language (P21/P22) | 3 | PENDING |
| G26 | Access control (P18) | 3 | PENDING |
| G27 | Reset options (P19) | 3 | PENDING |
| G28 | Inbox (P25) | 3 | PENDING |
| G29 | Engaged states (P31) | 2 | PENDING |
| G30 | Offline/error states (P32) | 2 | PENDING |

---

## 5. SDLC board

| Goal | 1 PLAN | 2 DESIGN | 3 IMPLEMENT | 4 TEST | 5 REVIEW |
|---|---|---|---|---|---|
| G0 | 🔄 | ⏳ | ⏳ | ⏳ | ⏳ |
| G1…G30 | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |

Legend: 🔄 in progress · ⏳ pending · ✅ done. Review sign-off is the acceptance checklist in
`docs/UI_CHECKLIST.md` (100 % of sections 1–4 + all pages in the wave).

---

## 6. Decisions log

| ID | Decision | Impact |
|---|---|---|
| D1 | **Pixel face: option A** — bundle an OFL pixel font (VT323 or DotGothic16) for language codes + HUD clock only | `res/font/`, typography token `pixel` |
| D2 | Dark-first clone; Bright Mode deferred (G16) | theme layer |
| D3 | QuickNote dropped (P33) | home grid has 8 cards |
| D4 | Our extras live under `Settings → Companion`; nothing deleted | G20 |
| D5 | Build in a new `ui2/` package; existing ViewModels untouched; ship behind `UI: Classic/New` flag | protects audio pipeline |
| D6 | Acceptance checklist `docs/UI_CHECKLIST.md` is the Review-stage contract | G0…G30 sign-off |

---

## 7. Rollback log

| # | Goal | From → To | Reason | Resolution |
|---|---|---|---|---|
| — | — | — | none yet | — |

---

## 8. Blockers

| # | Blocker | Owner | Status |
|---|---|---|---|
| B1 | `[PATH_TO_G1_APP]` does not exist — G1 is a closed-source APK. Choose option A/B/C (§2) before Goal 0 Stage 2. | Jordan | **OPEN** |

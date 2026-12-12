# Page & Feature Map — G1 Companion vs Even G1 (1.6.5)

Built from device screenshots in `docs/ui-reference/` and a read of our own source tree.
Status: ✅ have and works · 🟡 have, needs UI/work · ❌ missing (build later) · 🚫 dropped by decision

---

## A. Page-by-page map

| # | Even G1 page | What's on it | Our equivalent | Status |
|---|---|---|---|---|
| 1 | **Home** | top bar (menu, title, bell+count, sliders) · HUD preview card (clock/weather/calendar/mini-map) · 2-col grid: My G1, Brightness, Silent Mode, QuickNote, Translate, Navigate, Teleprompt, Even AI, Transcribe | `HomeScreen` (tile list, different layout) | ✅ feature / 🟡 clone UI |
| 2 | **My Even G1** | glasses render, battery, Basic Info (Device Info, Inbox, Store), Control Center (HeadUp Control, TouchBar Control) | `DeviceSettingsScreen` + `ShortcutsScreen` (split, no render) | 🟡 needs new screen |
| 3 | **Translate** | monthly/total usage card · EN ⇄ IT pair · **Engage** button · mode chevron · briefcase icon | `LiveTranslationScreen` + `TextTranslationScreen` | ✅ feature / 🟡 clone UI + usage card |
| 4 | **Transcribe** | saved "Note" cards grouped by month with time/date/duration · Engage | `LiveTranscriptionScreen` (live only, no library) | ✅ live / ❌ note library |
| 5 | **Teleprompt** | Files (count), New, Import | teleprompter protocol exists in `G1.kt` (init/update/exit) | 🟡 protocol only — needs file library + editor UI |
| 6 | **Even AI** | conversation history list ("This Month", prompts) + chat | `AIAssistantScreen` (Realtime voice chat) | 🟡 have chat / ❌ history list |
| 7 | **Navigate** | dark map, Search, Favorite places carousel, locate button, info | `NavigateScreen` + `OsmRoadFetcher` | ✅ feature / 🟡 clone UI, add favorites carousel |
| 8 | **Notification** (settings) | which apps forward to the glasses | — | ❌ |
| 9 | **Device Info** | serials, firmware per stem, model | partial (`G1Device.State`, device events) | 🟡 data exists, no page |
| 10 | **Inbox** | messages forwarded from phone | — | ❌ (placeholder possible) |
| 11 | **Store** | accessory store (web view?) | — | 🚫 not cloning commerce — inert row only |
| 12 | **HeadUp Settings** | HeadUp Display toggle, current angle (4°), Recalibrate 0°, Default HeadUp Angle | head-up angle in `DeviceSettingsScreen` | 🟡 partial |
| 13 | **TouchBar Control** | per-gesture mapping (single/double/triple, hold) | `ShortcutsScreen` (3 triggers) | ✅ better than theirs / 🟡 clone skin |
| 14 | **Wear Detection** | On/Off | — (glasses send wear events) | ❌ |
| 15 | **System Language** | English | app is EN-only | 🟡 low priority |
| 16 | **Speech Language** | English | `sourceLanguage` per feature | ✅ different axis |
| 17 | **Theme** | Automatic / Light / Dark | dark-only today | ❌ (we clone dark; setting is cosmetic) |
| 18 | **Access Control** | lock/HUD restrictions | — | ❌ |
| 19 | **Reset Options** | factory reset / forget device | disconnect/forget partially | 🟡 |
| 20 | **Pairing / scan** | glasses scan sheet, stems, pairing steps | `ConnectionViewModel` scan exists, plain UI | ✅ logic / 🟡 clone UI |
| 21 | **QuickNote** | capture notes from glasses | — | 🚫 dropped (revisit later per latest note) |
| 22 | **Dashboard preview** | big card mirroring the HUD (clock, weather, calendar, map) | we push to HUD but never render a preview | ❌ |

---

## B. Feature-level gaps (functionality, not just skin)

### Missing, high value
1. **Glasses visual + per-stem device state** — product render, L/R battery, firmware, serial, case/charging state, wear state. *User explicitly asked for "tracking glasses case status".*
2. **HUD dashboard preview card** — needs a small renderer for the dashboard layout (time/date/weather/calendar/mini-map) fed by real state.
3. **Saved transcript library** (Transcribe notes by month, playback/duration, delete/rename).
4. **Teleprompt library** — files, New, Import, editor, push-to-glasses.
5. **Conversation history for the AI** (list + reopen chat).
6. **Notification forwarding settings** (app allowlist).
7. **Wear detection** toggle + behaviour.
8. **Usage stats** (monthly/total minutes) — for us this maps to *our* counters (ASR minutes, translation minutes), which we already log in audio-lab.
9. **Theme setting** (Automatic/Light/Dark) — cosmetic once the dark clone exists.
10. **Access control / child lock**, **Reset options**.

### We already have (must survive the redesign)
Parakeet & Zipformer offline ASR · live translation (cloud + ML Kit offline) · duplicate suppression · HUD reading-pace + per-language hold policy · Shortcuts/head-up config · silent mode · brightness/display settings · navigation with cues · AI voice assistant · model download manager · audio lab (DSP/neural/telemetry) · mic loopback · event monitor · audio benchmark · developer mode.

**Placement rule:** main flow shows only original-app screens. Everything in the list above lands under
`Settings → Companion` (Audio Lab, Speech Models, Diagnostics, Benchmark) plus per-feature "Advanced".

---

## C. Build order

**Wave 1 — UI for what exists (no new features)**
Home grid + top bar → My G1 (render + battery from existing data) → Translate → Transcribe → Navigate →
AI → Shortcuts (TouchBar skin) → Settings shell (Features/General/Companion) → pairing sheet → parity diff.

**Wave 2 — data we already collect, newly surfaced**
Device Info (serials/firmware per stem) · per-stem + case battery · wear state · head-up settings page ·
usage stats from local counters · HUD preview card fed by live HUD state.

**Wave 3 — new features**
Transcript library · teleprompt library + editor · AI conversation history · notification forwarding ·
theme setting · access control · reset options · (optional) QuickNote.

**Wave 4 — polish**
Motion, empty/error states, onboarding first-run, screenshot-diff sign-off on all 22 pages.

---

## D. Pages still to capture (Phase 0 remainder)

`TouchBar Control` · `Wear Detection` · `Device Info` · `Notification` · `Inbox` · `Store` ·
`System Language` · `Theme` · `Access Control` · `Reset Options` · `Even AI` chat (inside) ·
`Teleprompt` editor · `Transcribe` note detail · pairing/scan flow · notification bell sheet ·
top-left menu · every "running" state (Translate/Transcribe/Teleprompt engaged) and error state.

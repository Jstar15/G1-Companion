# UI Clone Plan — G1 Companion built to look like the Even G1 app

**Goal:** rebuild the G1 Companion UI so it looks and feels like the shipping Even Realities G1 app —
same layout, same visual language, same navigation — while keeping *our* engine (Parakeet/Zipformer,
translation, audio lab, shortcuts) behind it. Cloned **by eye from screenshots**, not from their code.

**Non-goals:** no copying of their brand name, logo or assets in shipped builds (we stay "G1
Companion"); no QuickNote feature; no decompiling or reusing their implementation.

Reference screenshots live in `docs/ui-reference/` (captured from Even G1 `1.6.5` on the Pixel 7).

---

## 1. Reference inventory

### Captured so far
| File | Screen | Notes |
|---|---|---|
| `01-home-top.png` | Home | HUD preview card + 2-column card grid, top bar with bell + settings |
| `02-home-grid.png` | Home (scrolled) | Even AI (Beta), Transcribe cards |
| `03-navigate.png` | Navigate | Dark map, search field, "Favorite" place carousel |
| `04-my-g1.png` | My Even G1 | Product render, battery, Basic Info / Control Center sections |
| `05-settings.png` | Settings | Grouped list: Features (5 rows) + General (7 rows) |

### Still to capture before Phase 1 starts
Translate · Transcribe · Even AI · Teleprompt · Notification · Device Info · Inbox · Store ·
HeadUp Settings · TouchBar Control · Wear Detection · Theme · Access Control · Reset Options ·
pairing/scan flow (first run, no glasses) · notification bell sheet · long-press / overflow menus.

> Every screen gets: screenshot, element list with bounds, state variants (idle / running / error /
> disconnected), and a one-line behaviour note. This becomes the acceptance spec.

---

## 2. Visual system (extracted by eye)

Measured at 1080×2400 (density 2.75 → dp ≈ px/2.75).

| Token | Value | Where seen |
|---|---|---|
| Background | `#141518` | every screen |
| Surface / card | `#1C1D20` | grid cards, list groups |
| Surface raised | `#232427` | rows inside a group |
| Hairline | `#2A2B2E` | group dividers |
| Text primary | `#ECEDEE` | titles, card labels |
| Text secondary | `#9AA0A6` | section headers, trailing values |
| Accent (status) | `#2F6FED` | map location dot |
| Accent (alert) | `#F04438` | notification badge |
| Screen margin | 24 dp | all pages |
| Grid gap | 12 dp | 2-column cards |
| Card radius | 12–14 dp | cards and group containers |
| Header | back chevron left, **centred title 22 sp**, action icon right | My G1, Settings, Navigate |
| Section header | 13 sp, secondary, sentence case, 20 dp above group | "Basic Info", "Features" |
| List row | 56 dp, 24 dp monoline icon, 17 sp label, trailing chevron + optional 15 sp value | Settings |
| Card label | 17–18 sp, bottom-left, 20 dp inset | home grid |
| Icons | 1.5 dp stroke, technical/monoline, 24 dp | everywhere |
| Elevation | none — flat surfaces separated by tone | everywhere |

Typography behaves like a light-weight grotesque (system font at `FontWeight.Light/Normal` is close
enough to start; we tune after a side-by-side).

Motion: page pushes are plain horizontal slide (~250 ms), cards have **no** press ripple beyond a
slight dim, sheets slide up from bottom.

---

## 3. Information architecture

### Their structure (to clone)
```
Home
├─ HUD preview card (clock / weather / calendar / mini-map)  → taps into Dashboard
├─ My G1 (battery)      ├─ Brightness      ├─ Silent Mode
├─ [QuickNote — DROPPED]
├─ Translate            ├─ Navigate        ├─ Teleprompt
└─ Even AI (Beta)       └─ Transcribe
Settings
├─ Features: Notification, Translate, Even AI, Navigate, Transcribe
└─ General: HeadUp Settings, Wear Detection, System Language, Speech Language,
            Theme, Access Control, Reset Options
My G1
├─ product render + battery
├─ Basic Info: Device Info, Inbox, Store
└─ Control Center: HeadUp Control (Dashboard), TouchBar Control
```

### Ours
```
Home                              (identical grid, QuickNote removed)
├─ HUD preview card  → live mirror of what the glasses show
├─ My G1 / Brightness / Silent Mode
├─ Translate / Navigate / Teleprompt / Companion AI / Transcribe
Settings
├─ Features   → Translate, Transcribe, Companion AI, Navigate, Teleprompt, Notification
├─ General    → HeadUp, Shortcuts (TouchBar), Wear Detection, System Language,
│               Speech Language, Theme, Access Control, Reset
└─ Companion  → Audio Lab (DSP/neural/telemetry), Speech Models (download manager),
                API Keys, Developer Mode, Read Pace, Diagnostics
My G1
├─ product render + per-stem battery + connection state
├─ Basic Info: Device Info, Firmware, [Inbox/Store kept only as inert placeholders]
└─ Control Center: HeadUp Control, TouchBar Control (= our Shortcuts screen)
```

**Rule:** nothing of ours is removed — it moves under Settings → Companion, plus a "Advanced"
sub-page per feature. The main flow only shows what the original app shows.

---

## 4. Device / Bluetooth work

The new UI has to make the glasses *visible* the way the original does:

1. **Scan & pair sheet** — bottom sheet listing discovered stems, signal, pairing state; same
   copy structure and iconography. Reuse our existing `G1BLEManager` scan flow, new presentation.
2. **Device model** — per-stem battery (L/R), connection state, firmware version, wear detection,
   serial. Most of this already exists (`G1Device.State`, device events) — needs exposing to UI.
3. **My G1 page** — render of the glasses with battery overlay; image asset to be produced
   (can be a local asset we draw, since we cannot ship their photo).
4. **Reconnect / degraded states** — "Glasses not connected" inline row states instead of dialogs.
5. **HeadUp + TouchBar control pages** — map to our existing shortcut config, with the confirm
   behaviour we already fixed (opt-in default NONE).

---

## 5. Implementation phases

| Phase | Work | Deliverable | Rough size |
|---|---|---|---|
| **0. Spec** | Capture remaining screens + states, name every element, build the acceptance checklist | `docs/ui-reference/SPEC.md` | 1 session |
| **1. Design system** | `ui2/theme` (colors, type, spacing, shapes), components: `ScreenScaffold`, `SectionHeader`, `GroupCard`, `ListRow`, `GridCard`, `BottomSheet`, `Chip`, `StatBadge` | Component gallery screen + screenshot diff vs originals | 1–2 sessions |
| **2. Shell + Home** | Nav graph, top bar, home grid, HUD preview card, Brightness/Silent Mode interactions | Home matches reference | 1–2 sessions |
| **3. My G1 + pairing** | Device page, per-stem battery, Device Info, Control Center; scan/pair sheet | Glasses visible + pairable from new UI | 1–2 sessions |
| **4. Feature pages** | Translate, Transcribe, Companion AI, Navigate, Teleprompt, Notification — each rebuilt on existing ViewModels | Feature parity, new skin | 2–3 sessions |
| **5. Settings** | Features / General / Companion groups, wiring every existing pref | Nothing lost, all prefs reachable | 1–2 sessions |
| **6. Parity polish** | Side-by-side screenshot pass on every screen, spacing/type nudges, empty/error states, motion | Visual QA sign-off | 1 session |

Ship behind a flag: `Settings → Companion → UI: Classic / New` until parity is signed off, so the
working audio path is never blocked.

---

## 6. Engineering approach

- **New package `ui2/`**, screens built fresh; existing `viewmodel/` and `core/` untouched apart from
  exposing state (this is what keeps the working mic/ASR/translation pipeline safe).
- **Design tokens in Kotlin** (`G1Theme`) — no XML themes.
- **Screenshot QA harness**: `audio-lab/ui_shots.py` — drives both apps over adb, captures the same
  screen from each, and writes a side-by-side image + a diff score. This is how "looks exactly the
  same" is measured instead of argued.
- **Asset strategy**: glasses render + icons redrawn as vector drawables from the screenshots
  (we may not ship their assets).
- **No behavioural regressions**: the new UI calls the same ViewModel entry points the old screens
  call today; the UI layer swap is mechanical, verified by the existing 59-unit-test suite plus the
  device mic/session checks.

---

## 7. Risks

| Risk | Mitigation |
|---|---|
| Pixel-perfect drift (spacing/type) | token-first build + screenshot diff every phase |
| Two apps fighting over BLE | test pairing with the Even app installed and force-stopped; our scan filters by service UUID |
| Losing working audio behaviour | UI calls existing ViewModels; ship behind UI flag; device regression run each phase |
| Font/asset mismatch | start with system font at Light; refine after side-by-side |
| Scope creep on "clone everything" | Phase 0 checklist is the contract; anything not on it is v2 |

---

## 8. Open questions

1. **AI page name** — the original says "Even AI (Beta)". Ours: "Companion AI"? "Assistant"? (must not
   use their name).
2. **Theme** — clone dark-only, or keep the Theme setting (Automatic/Light/Dark) they show?
3. **Inbox / Store** — inert placeholder rows for visual parity, or remove them?
4. **HUD preview card** — live mirror of the real glasses content (we have the data), or static art
   until Phase 4?

---

## 9. v2 � findings from the deeper probe (supersedes earlier assumptions)

Full anatomy now lives in `docs/UI_SPEC.md`; raw evidence in `docs/ui-reference/probe/`.

1. **Per-feature settings pages exist and are the same page.** Settings ? Translate and the
   in-feature menu open one screen: HeadUp Display (Original Text / Translated Text checkmarks) +
   Voice Input (Even G1 / Phone). Ours must adopt this: engine/model/mic live on the feature's own
   settings page, not scattered across a global Settings list.
2. **Language selection is a two-column wheel**, not a list/dialog: codes in the pixel face, 34 dp
   rows, centre row selected, neighbours dimmed and faded at the card edges, swap glyph between
   columns, selection applies instantly. This is the interaction the user wants cloned exactly.
3. **Every feature page ends in a full-width single action**: `Engage` (Translate, Transcribe).
   Not "Start", not a blue Material button.
4. **Device Info is a plain key/value table** including serial, MAC, firmware, software and
   warranty date, ending in a destructive `Unpair` row.
5. **TouchBar Control is a guide + customization + default table**, with a photographic
   illustration we must replace with our own artwork.
6. **Theme has three options**: Automatic / Bright Mode / Dark Mode. Our clone ships dark-first;
   Bright Mode is a later wave unless we decide otherwise.
7. **Notification settings** are richer than a toggle: master switch, Trigger Mode ? Auto Display,
   and a Display Time value (15 s) with helper copy.
8. **The pixel/dot-matrix face** is used for language codes and the HUD clock. Decide: bundle an
   OFL pixel font (closest) or approximate with monospace + tracking.

### Revised wave 1 scope (UI only, existing functionality)
Design system ? shell ? Home ? My G1 ? **Translate incl. wheel picker + feature settings page** ?
Transcribe ? Navigate ? Companion AI ? TouchBar/Shortcuts ? Settings shell with the three groups ?
pairing sheet. Everything else (device info table, notification page, teleprompt library, notes
library) stays in waves 2�3 as listed in `FEATURE_MATRIX.md`.

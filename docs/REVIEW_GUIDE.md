# G1 Companion - UI port review guide

This build carries a full re-skin of the app in the visual language of the Even G1 app, while the
audio / ASR / translation / HUD machinery underneath is untouched.

Everything you need for a first review is here: one contact sheet, one checklist, one walkthrough.

| Artefact | Path |
|---|---|
| All 19 screens at a glance | [`docs/ui-shots/contact-sheet.jpg`](ui-shots/contact-sheet.jpg) |
| Acceptance checklist (review contract) | [`docs/UI_CHECKLIST.md`](UI_CHECKLIST.md) |
| Migration state (goals, stages, decisions) | [`MIGRATION_STATE.md`](../MIGRATION_STATE.md) |
| Reference screenshots from the original | [`docs/ui-reference/`](ui-reference) |

---

## 1. How to open it (2 minutes)

1. Install the debug build: `:app:installDebug`.
2. Classic Settings -> bottom **Developer** section -> **Open new UI preview**.
3. First run only: brandmark splash -> 3-slide onboarding -> connect guide -> Home.
   (`Skip` goes straight to Home; **Settings -> Companion -> Replay intro** replays it.)
4. The ported UI is a preview behind that entry point. The classic screens are untouched, so anything
   not yet ported is still reachable exactly as before.

Pairing: **Home -> My G1** opens the connect sheet when the glasses are disconnected.

---

## 2. Ten-minute walkthrough

Walk it in this order; each row lists the checklist IDs it demonstrates.

| # | Screen | What to look at | IDs |
|---|---|---|---|
| 1 | Splash | Brandmark, ~0.7 s, no spinner | ON-01 |
| 2 | Onboarding | 3 slides, dots, Skip/Continue/Get started | ON-02 |
| 3 | Connect | Live status card (searching animation -> device name), 3 steps | ON-03, PR-01 |
| 4 | Home | Dot-matrix HUD card with live clock, 2-column grid, Silent Mode shows On/Off | HM-01..06 |
| 5 | My G1 | Product render, battery, Basic Info, Control Center, Silent Mode switch | MG-01..05 |
| 6 | Device Info | Key/value rows, destructive Unpair | DI-01, DI-02 |
| 7 | Brightness | Live % + slider, Auto Brightness | BR-01, BR-02 |
| 8 | Translate | Usage card, `EN`/`IT` pixel codes, tap a code to open the wheels, Engage | TR-01..09 |
| 9 | Translate Settings | Header glyph -> model picker with tick | TR-08 |
| 10 | Transcribe | `Files`/month notes, Engage, live transcript + listening motion | TS-01..06 |
| 11 | Companion AI | Month-grouped history, `+` opens chat, model in header | AI-01..03 |
| 12 | Teleprompt | `Files N`, New/Import, editor, Start pushes to the glasses | TP-01..03 |
| 13 | TouchBar | Guide photo, live customization rows, Default table | TB-01..05 |
| 14 | Settings | Features / General / Companion groups, values right-aligned | ST-01..07 |
| 15 | Theme | Automatic / Bright Mode / Dark Mode with tick | ST-05 |
| 16 | Notification | Layout only - see section 4 | ST-06 |
| 17 | HeadUp | Live angle slider, Recalibrate | HU-01..04 |
| 18 | Companion | Mic source, Read Pace pickers, developer block | FUN-02..08 |
| 19 | Style guide | Colour ramp, type, rows, grid, icons, **all five Lottie animations** | SHP-07 |

Colour, type, shape and icon rules (sections 1-4 of the checklist) apply to every screen above and are
already marked verified.

---

## 3. How to verify the claims yourself

```powershell
# targeted unit tests for the ported UI
:app:testDebugUnitTest --tests "com.example.fahrplan.ui2.*"     # 29 tests

# re-capture every screen + rebuild the contact sheet
python audio-lab/ui_shots.py

# single screen
python audio-lab/ui_shots.py --only ui_translate
```

Screenshots are driven by a debug-only deep link (`--es ui_route ui_translate`), so captures never
depend on tap coordinates.

---

## 4. Known incomplete, and why (nothing here is silent)

| Item | Status | Reason |
|---|---|---|
| Navigate page | **not ported** | The app ships no map renderer; the classic screen deep-links into Google Maps. Needs a decision: add Maps SDK + key, or a static dark map with deep link, or leave bridged. |
| Per-stem scan list (PR-01) | partial | `G1Repository` pairs internally via the Nordic scanner and never exposes discovered devices; a signal list would be invented data. |
| Notification page | wired (glasses side) | Auto-display, display time, test send and clear drive the real notification protocol. Forwarding other apps' notifications to the glasses still needs a `NotificationListenerService` - see Questions Q5. |
| HeadUp master toggle / default angle (HU-03/04) | partial | No protocol packet for either; the page shows the live angle instead of a fake switch. |
| Firmware version / warranty (DI-02) | resolved | Phase 2 removed the firmware row entirely (no OTA path by design) and there is no warranty concept. |
| Wear / System Language / Speech Language / Access Control / Reset rows | inert | No feature or protocol behind them; rendered with values, no chevrons. |
| Inbox / Store | inert rows | Excluded by scope (no Even services are contacted). |
| Dashboard config pages | not ported | The original app's card system has no counterpart in our data model. |

## 5. Decisions wanted from the reviewer

1. **Navigate**: which of the three options above?
2. **Assets (G1C-03)**: we ship the original app's recovered artwork (photos, icons) with your
   explicit approval. Confirm that stays true for release.
3. **Grid contents (HM-03)**: QuickNote omitted as requested; Models and Settings were added. Fine?

## 6. What did not change

Audio capture, ASR engines (Parakeet / Zipformer), translation pipelines, HUD rendering, gestures and
the classic screens are all exactly as they were. The port is additive: new composables under
`ui2/`, one new preview entry point, and read/write wrappers where the UI needed state it previously
could not read (silent mode).

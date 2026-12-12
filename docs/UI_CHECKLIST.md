# UI Clone — Acceptance Checklist

Reviewed **at the end of every wave** (and once fully at sign-off). Any unchecked item goes back to
development with its ID and the reference screenshot it failed against.
Reference images: `docs/ui-reference/*.png` (captured from Even G1 1.6.5 on this Pixel 7).

Legend: `[ ]` not started · `[x]` verified against reference · `[!]` implemented but visibly off

---

## 0. Ground rules

- [ ] G1C-01 Nothing of ours is deleted; every removed control is reachable under **Settings → Companion**.
- [ ] G1C-02 Main flow shows only screens that exist in the original app.
- [ ] G1C-03 No Even Realities name/logo/asset ships; product render + icons are redrawn by us.
- [ ] G1C-04 Behaviour unchanged: mic, ASR (Parakeet/Zipformer), translation, HUD, shortcuts all still work.

---

## 1. Colour (must match sampled values)

| ID | Token | Required | Verify |
|---|---|---|---|
| CLR-01 | Screen background | `#2A2A2A` | [ ] |
| CLR-02 | Card / group surface | `#232323` (darker than the page — inverted elevation) | [ ] |
| CLR-03 | Lifted surface (HUD card) | `#252525` | [ ] |
| CLR-04 | Hairline divider | white @ 7 % (`#12FFFFFF`) | [ ] |
| CLR-05 | Text primary | `#D3D3D3` | [ ] |
| CLR-06 | Text secondary (section headers, values) | `#919191` | [ ] |
| CLR-07 | Text dim / disabled | `#656565` | [ ] |
| CLR-08 | Accent (map dot / active) | `#5C8EDC` | [ ] |
| CLR-09 | Alert (badge, destructive) | `#FF453A` | [ ] |
| CLR-10 | **No** Material blue `#1976D2`, no light `#F7F7F7`, no tinted icon circles | absent | [ ] |
| CLR-11 | Highlight `#FEF991` and success `#5FC95A` only where the reference uses them | [ ] |

## 2. Typography

| ID | Rule | Verify |
|---|---|---|
| TYP-01 | Page title: 22 sp, weight 400, **centred**, back chevron left, action icon right | [ ] |
| TYP-02 | Section header: 13 sp, secondary colour, sentence case ("Basic Info", "Features") | [ ] |
| TYP-03 | Card label: 17–18 sp, primary, **bottom-left** of card | [ ] |
| TYP-04 | List row label: 17 sp primary; trailing value 15 sp secondary | [ ] |
| TYP-05 | No bold headings, no all-caps, no letter-spacing hacks | [ ] |
| TYP-06 | Language codes (`EN`, `IT`) rendered in the pixel/dot-matrix display face | [ ] |
| TYP-07 | Pixel face decision applied consistently: codes + HUD clock only, everything else grotesque | [ ] |

## 3. Shape, spacing, motion

| ID | Rule | Verify |
|---|---|---|
| SHP-01 | Screen margin 24 dp; grid gutter 12 dp | [ ] |
| SHP-02 | Card + group radius 12–14 dp; rows inside a group are square-cornered | [ ] |
| SHP-03 | List row height 56 dp; icon 24 dp; chevron 16 dp | [ ] |
| SHP-04 | Zero elevation — separation by tone and hairlines only | [ ] |
| SHP-05 | Page transitions: plain horizontal push ~250 ms; sheets slide up; no hero/scale animations | [ ] |
| SHP-06 | No ripple flash on cards (subtle dim only) | [ ] |

## 4. Iconography

| ID | Rule | Verify |
|---|---|---|
| ICO-01 | Monoline / technical style, 24 dp, ~1.5 dp stroke, single colour | [ ] |
| ICO-02 | No emoji, no filled Material icons, no coloured or gradient icons | [ ] |
| ICO-03 | Icon set covers: bell, sliders, battery, sun, moon, translate, navigate, teleprompt, transcribe, AI, chevron, back, person, store, inbox, device | [ ] |

---

## 5. Page checklists

### Home — ref `01-home-top.png`, `02-home-grid.png`
- [ ] HM-01 Top bar: menu icon · "G1 Companion" · bell with numeric badge · sliders
- [ ] HM-02 HUD preview card at top (clock, date, weather, calendar line, mini-map, two small glyphs)
- [ ] HM-03 2-column grid order: My G1 · Brightness · Silent Mode · *(QuickNote — omitted)* · Translate · Navigate · Teleprompt · Companion AI · Transcribe
- [ ] HM-04 My G1 card shows product render + live battery %
- [ ] HM-05 Cards are flat `#1C1D20`, label bottom-left, no icon circles

### My G1 — ref `04-my-g1.png`
- [ ] MG-01 Large product render, centred, with battery line beneath
- [ ] MG-02 `Basic Info` group: Device Info · Inbox · Store (inert rows allowed)
- [ ] MG-03 `Control Center` group: HeadUp Control (→ angle page) · TouchBar Control (→ Shortcuts)
- [ ] MG-04 Person/account icon top-right
- [ ] MG-05 Device Info table: name · model · software · firmware · serial · MAC, warranty row, destructive Unpair

### Translate — ref `06-translate.png`, `probe/picker_left.png`
- [ ] TR-01 Header: back · "Translate" + chevron · mode icon right
- [ ] TR-02 Usage card: two columns "Monthly Usage" / "Total Usage" in minutes
- [ ] TR-03 Language pair block: `EN` ⇄ `IT` in pixel face with swap glyph
- [ ] TR-04 Primary action reads **Engage**, full-width, bottom
- [ ] TR-05 Engaged state shows live transcript panel in the same dark card language (no light Material fields)
- [ ] TR-06 Our model picker + mic source + telemetry are NOT on this screen (moved to per-feature settings)
- [ ] TR-07 **Wheel picker**: two scrolling columns, 34 dp rows, centre row selected & bright,
      neighbours dimmed + faded at card edges, swap glyph between columns, selection applies instantly
- [ ] TR-08 Per-feature settings page (HeadUp Display: Original/Translated Text checkmarks;
      Voice Input: G1/Phone + helper copy) reachable from the feature header

### Transcribe — ref `07-transcribe.png`
- [ ] TS-01 Header: back · "Transcribe" · action icon
- [ ] TS-02 Saved notes list grouped by month header, each row = title · time · date · duration
- [ ] TS-03 Primary action reads **Engage**
- [ ] TS-04 Live capture replaces the list while running, "Stop" returns to the list
- [ ] TS-05 Our engine/model/mic controls moved to Settings → Companion

### Navigate — ref `03-navigate.png`
- [ ] NV-01 Dark map (no light tile style), search field top
- [ ] NV-02 "Favorite" carousel with 3 cards (title + subtitle)
- [ ] NV-03 Locate + info floating buttons bottom-left of map

### Settings — ref `05-settings.png`
- [ ] ST-01 `Features` group: Notification · Translate · Transcribe · Companion AI · Navigate · Teleprompt
- [ ] ST-02 `General` group: HeadUp Settings · Wear Detection · System Language · Speech Language · Theme · Access Control · Reset Options
- [ ] ST-03 `Companion` group (ours): Audio Lab · Speech Models · API Keys · Developer Mode · Read Pace · **Audio UI overlay**
- [ ] ST-04 Trailing values right-aligned in secondary colour ("On", "English", "Automatic")
- [ ] ST-05 Theme page offers Automatic / Bright Mode / Dark Mode with a leading tick
- [ ] ST-06 Notification page: master switch · Trigger Mode → Auto Display · Display Time (15s) · helper copy

### TouchBar Control — ref `probe/touchbar_control.png`
- [ ] TB-01 `Guide` framed illustration (our own artwork, not their photography) with overlay label
- [ ] TB-02 `Customization` row + helper copy ("works only when no other feature is active")
- [ ] TB-03 `Default` read-only mapping table (Active Feature / Even AI sections)

### HeadUp Settings — ref `10-headup-settings.png`
- [ ] HU-01 Toggle row, current angle, "Recalibrate 0° Position", "Default HeadUp Angle"

### TouchBar Control / Shortcuts
- [ ] TB-01 Reachable from My G1 → Control Center **and** Settings
- [ ] TB-02 Same dark list anatomy; per-gesture rows with trailing action value
- [ ] TB-03 Head-Up Tilt defaults to Disabled (opt-in) — verified earlier behaviour kept

### Teleprompt — ref `08-teleprompt.png`
- [ ] TP-01 Header + Files count · New · Import
- [ ] TP-02 Editor page in same dark language

### Companion AI — ref `09-even-ai.png`
- [ ] AI-01 History list grouped by month, tap to reopen
- [ ] AI-02 Voice chat panel styled dark (waveform = our audio UI, toggleable)

### Pairing / scan
- [ ] PR-01 Scan sheet matches dark sheet anatomy; per-stem rows with signal + state
- [ ] PR-02 Connected state → My G1 card shows the render + battery

---

## 6. Preserved functionality (must remain reachable)

| ID | Feature | Where it must live | Verify |
|---|---|---|---|
| FUN-01 | Audio UI (waveform / telemetry overlay) | Settings → Companion, toggle | [ ] |
| FUN-02 | Mic source (Phone / BT / G1) | Settings → Companion | [ ] |
| FUN-03 | ASR engine + model download | Settings → Companion → Speech Models | [ ] |
| FUN-04 | Translate engine (cloud / ML Kit / NLLB) | Settings → Companion | [ ] |
| FUN-05 | Read pace + HUD hold policy | Settings → Companion | [ ] |
| FUN-06 | Shortcuts (head-up, touchbar) | My G1 → Control Center + Settings | [ ] |
| FUN-07 | Developer mode / event monitor / benchmark | Settings → Companion → Developer | [ ] |
| FUN-08 | API keys | Settings → Companion | [ ] |

---

## 7. Review process

1. Capture both apps' matching screen (`audio-lab/ui_shots.py`, to be written in Wave 1).
2. Walk this list; mark `[x]`, `[ ]`, or `[!]`.
3. Any `[!]`/`[ ]` becomes a ticket: `UI-<ID> <screen> <expected>` and goes back to development.
4. Sign-off requires 100 % of sections 1–4 and every page in section 5 that exists in this wave.

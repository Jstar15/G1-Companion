# UI Spec — page-by-page anatomy captured from Even G1 1.6.5

All evidence is machine-captured: `docs/ui-reference/probe/*.png` (screenshot) + `*.txt`
(element list with bounds). Captured with `audio-lab/ui_probe.py` so any page can be re-probed.

Screen reference: 1080×2400 @ 2.75 density (1 dp ≈ 2.75 px). Values below are dp unless stated.

---

## 0. Global shell

```
┌──────────────────────────────────────────┐
│  ‹            Centred Title        [icon]│   56 dp bar, bg = screen
│                                          │   title 22 sp / 400 / #ECEDEE, centred
└──────────────────────────────────────────┘
```

- Back chevron: 40 dp hit area at x=16, thin 1.5 dp stroke glyph.
- Right icon varies per page: sliders (Home), bell (Home), person (My G1), briefcase (Translate),
  long-press menu, etc.
- Title has an optional **dropdown chevron** (Translate) → mode switcher.
- No bottom navigation anywhere. No FABs. No snackbars.
- Page body: 24 dp side margins, content scrolls under the bar.

---

## 1. Home (`probe/home.png`, `01-home-top.png`)

1. **Top bar**: menu glyph · "G1 Companion" (left-aligned here, not centred) · bell + numeric badge ·
   sliders.
2. **HUD preview card** (`~4:5`, radius 14): mirrors the glasses lens.
   - Left: date + weather glyph + temp, big **clock** (~48 sp), calendar glyph + "No Data Selected".
   - Right: mini-map with route line + two pins; thin vertical divider between halves.
   - Bottom-left glyph (teleprompter), bottom-right glyph (mirror/dashboard), both 16 dp.
   - Tap → Dashboard/preview page.
3. **Grid** (2 cols, 12 dp gutter, card ≈ 163×140 dp, radius 14):
   `My G1` (render + battery) · `Brightness` (sun) · `Silent Mode` (moon) ·
   `QuickNote` *(omitted in ours)* · `Translate` (文A) · `Navigate` (arrow) ·
   `Teleprompt` (lines) · `Even AI (Beta)` (waveform) · `Transcribe` (mic).
   Label = 17 sp, bottom-left, 20 dp inset. Icon = 24 dp monoline, top-left of card.

---

## 2. My G1 (`probe/my_g1.png`, `04-my-g1.png`)

- Product render ~600×430 px centred, battery line beneath (`14%` + glyph).
- `Basic Info` group: Device Info · Inbox · Store.
- `Control Center` group: HeadUp Control (trailing `Dashboard`) · TouchBar Control.

### Device Info (`probe/device_info.png`)
Rows (56–60 dp, hairline separated, no chevrons):
`Device Name / Even G1 S100LABD120121` · `Model Number / Even G1` · `Software Version / V 1.6.5` ·
`Firmware Version / V 1.6.6` · `Serial Number / S100LABD120121` · `Bluetooth MAC / D3:31:26:D4:04:0D`
then `Warranty Period ....... 2027/08/20`, then a destructive full-width row **`Unpair Even G1`**.
Layout note: first six rows are key-left / value-right in the *same* row height; warranty is a
two-line block with the value right-aligned.

---

## 3. Translate — feature page (`probe/translate_page.png`, `06-translate.png`)

```
‹            Translate ⌄                [briefcase]
┌──────────────────────────────────────┐
│   4 min              31 min          │   usage card: value 24 sp, caption 15 sp secondary
│  Monthly Usage      Total Usage      │
└──────────────────────────────────────┘
            (empty stage area)
┌──────────────────────────────────────┐
│   IT        ⇄        EN              │   codes in pixel face, ~34 sp
│  Czech              Finnish          │   wheel rows, 34 dp, centre = selected
│  Danish             French           │
│  Dutch              German           │
│  English            Italian          │
│  Finnish            Japanese         │
└──────────────────────────────────────┘
┌──────────────────────────────────────┐
│              Engage                  │   full width, 48 dp, card surface
└──────────────────────────────────────┘
```

### Language picker (the "iPhone wheel") — `probe/picker_left.png`
- Tapping the **left third** opens the source wheel, **right third** the target wheel, the
  **centre glyph** swaps the pair.
- The pair card grows upward: codes stay at the top of the card, two independent scrolling wheels
  below (each ~210 dp tall, ~34 dp rows).
- Selected row is bright `#ECEDEE` at the vertical centre; rows above/below dim progressively
  (`#9AA0A6` → `#5A5D63`) and fade out at the card edges (clipped gradient).
- No tick, no checkmark, no radio: **position = selection**. Snap per row, fling allowed.
- Swap glyph is a rounded double-arrow, 24 dp, centred between columns.
- Selection applies immediately; the wheel stays open until you tap outside or scroll away.

### Translate settings (in-page, not global Settings) — `probe/settings_translate.png`
- `HeadUp Display` group: **Original Text** ✓ / **Translated Text** (multi-select checkmarks,
  right-aligned tick glyph).
- `Voice Input` group: **Even G1** ✓ / **Phone**, then grey helper text
  "To use the phone's microphone, activate the feature through the app."
- This is a per-feature settings page reached from the top-right mode icon / title chevron.

---

## 4. Transcribe (`probe/transcribe.png`, `07-transcribe.png`)

- `Engage` bottom action.
- Month group headers (`December`, `October`, `September` — 13 sp secondary).
- Note rows: 3 lines — title (`Note`), time (`15:32`), date + duration (`05/12/2026 · 12 sec`);
  card style, radius 14, full width, 12 dp gap.

---

## 5. Teleprompt (`probe/teleprompt.png`, `08-teleprompt.png`)

- Header line: `Files  1`; header-right actions **New** and **Import**.
- Empty state = the same list anatomy, one row per script.

---

## 6. Even AI (`probe/even_ai.png`, `09-even-ai.png`)

- `This Month` group header, then conversation rows (title = first prompt, e.g.
  "Is the weather good in Nottingham today?"), grouped by month like Transcribe.

---

## 7. Navigate (`probe/navigate.png`, `03-navigate.png`)

- Search field: card surface, 44 dp, magnifier glyph + placeholder `Search`.
- Map fills the stage, dark tile style, no attribution chrome; locate glyph bottom-left, info dot
  beside it.
- `Favorite` header + `More` link, then a 3-up horizontal carousel of place cards
  (icon, title, subtitle) — horizontally scrollable.

---

## 8. Settings (`probe/settings.png`, `05-settings.png`)

`Features` group: Notification · Translate · Even AI · Navigate · Transcribe
`General` group: HeadUp Settings · Wear Detection (`On`) · System Language (`English`) ·
Speech Language (`English`) · Theme (`Automatic`) · Access Control · Reset Options …

- Every row: 24 dp monoline icon, 17 sp label, trailing value (15 sp secondary) + chevron.
- Groups separated by 24 dp and a 13 sp header.

### Theme (`probe/settings_theme.png`)
Three full-width rows with a leading tick: `Automatic` · `Bright Mode` · `Dark Mode`.

### Notification (`probe/settings_notification.png`)
- Master toggle row (`Notification`) with switch at right.
- `Trigger Mode` header → `Auto Display` toggle.
- `Display Time` row with trailing value `15s` → picker.
- Helper copy under toggles: "The new notification will appear directly, rather than as an …".

---

## 9. HeadUp Settings (`probe/headup_settings.png`)

- Toggle row (HeadUp Display) + current angle `4°`.
- `Recalibrate 0° Position` row.
- `Default HeadUp Angle` row with trailing value.

---

## 10. TouchBar Control (`probe/touchbar_control.png`)

- `Guide` — a framed photo demonstrating the gesture with an overlaid label ("Triple Tap").
  *(their photography; ours needs our own illustration)*
- `Customization` — one row: `Double Tap → Close Active Feature ⌄`, helper text
  "Custom Double Tap works only when no other feature is active."
- `Default` — a read-only mapping table, 2 columns per section:
  `Active Feature`: Double Tap → Close Active Feature;
  `Even AI`: Press & Hold Left → Activate Even AI; Tap Left → Scroll Up Response …

---

## 11. Typography detail — the pixel face

Language codes (`EN`, `IT`), the HUD preview's clock, and a few glyphs use a **dot-matrix /
pixel monospace** face, while all UI copy uses a neutral grotesque.

Decision needed (we cannot ship their font):
1. bundle an OFL pixel font (e.g. VT323 / DotGothic16) for codes + clock — closest match, or
2. approximate with `FontFamily.Monospace` + 0.08 em tracking — zero assets, slightly off.

Recommendation: option 1 for the codes/clock only, grotesque everywhere else.

---

## 12. Still to probe (queue)

`Notification → Display Time picker` · `Access Control` (needs re-probe; last tap opened the
Android app-info sheet) · `Reset Options` · `Wear Detection` · `System Language` / `Speech Language`
pickers (likely the same wheel) · `Inbox` · `Store` · `Even AI` chat interior · `Teleprompt` editor ·
`Transcribe` note detail · `pairing / scan` flow · `bell` sheet · top-left menu ·
every "engaged" state (Translate/Transcribe/Teleprompt) · error/offline states.

---

## Correction (2026-12-12) � tokens sampled from the APK captures

The earlier "measured by eye" values were wrong; pixel sampling (palette histogram + margin-vs-card
probes) on the 1080�2400 captures gives:

| Token | Correct value | Note |
|---|---|---|
| Page background | `#2A2A2A` | margins and gaps |
| Card / group surface | `#232323` | **darker** than the page � the app inverts elevation |
| HUD preview card | `#252525` | slightly lifted over the page |
| Text primary | `#D3D3D3` | |
| Text secondary | `#919191` | section headers, values |
| Text dim | `#656565` | |
| Accent | `#5C8EDC` | map dot / active |
| Alert | `#FF453A` | badge / destructive |
| Highlight | `#FEF991` | dashboard accents |
| Success | `#5FC95A` | battery |

Typography is **FK Grotesk Neue** (Light/Regular/Medium) bundled from the APK � not the system font.
Language codes and the HUD clock use `EvenRosterGrotesk` / the dot faces, both recovered.

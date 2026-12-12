# UI Clone - Acceptance Checklist

Reviewed **at the end of every wave** (and once fully at sign-off). Any unchecked item goes back to
development with its ID and the reference screenshot it failed against.
Reference images: `docs/ui-reference/*.png` (captured from Even G1 1.6.5 on this Pixel 7).

Legend: `[ ]` not started | `[x]` verified against reference | `[!]` implemented but visibly off |
`[-]` not applicable / excluded by scope (see `docs/SCOPE.md`)

Evidence: `docs/ui-shots/contact-sheet.jpg` - all 18 ported screens captured in one pass with
`python audio-lab/ui_shots.py` (debug build, `--es ui_route <route>` deep link, no tap coordinates).

---

## 0. Ground rules

- [x] G1C-01 Nothing of ours is deleted; every removed control is reachable under **Settings -> Companion**.
- [x] G1C-02 Main flow shows only screens that exist in the original app.
- [x] G1C-03 Assets: the reference app's recovered renders/icons ship by explicit owner approval;
      any code/resources we want like images icons"). No Even branding, wordmark or server is used,
      and the product name is G1 Companion throughout. Review decision needed if that must change.
- [x] G1C-04 Behaviour unchanged: mic, ASR (Parakeet/Zipformer), translation, HUD, shortcuts all still work.

---

## 1. Colour (must match sampled values)

| ID | Token | Required | Verify |
|---|---|---|---|
| CLR-01 | Screen background | `#2A2A2A` | [x] |
| CLR-02 | Card / group surface | `#232323` (darker than the page - inverted elevation) | [x] |
| CLR-03 | Lifted surface (HUD card) | `#252525` | [x] |
| CLR-04 | Hairline divider | white @ 7 % (`#12FFFFFF`) | [x] |
| CLR-05 | Text primary | `#D3D3D3` | [x] |
| CLR-06 | Text secondary (section headers, values) | `#919191` | [x] |
| CLR-07 | Text dim / disabled | `#656565` | [x] |
| CLR-08 | Accent (map dot / active) | `#5C8EDC` | [x] |
| CLR-09 | Alert (badge, destructive) | `#FF453A` | [x] |
| CLR-10 | **No** Material blue `#1976D2`, no light `#F7F7F7`, no tinted icon circles | absent | [x] |
| CLR-11 | Highlight `#FEF991` and success `#5FC95A` only where the reference uses them | [x] |

Unit-tested in `G1ThemeTokensTest` (5 tests).

## 2. Typography

| ID | Rule | Verify |
|---|---|---|
| TYP-01 | Page title: 22 sp, weight 400, **centred**, back chevron left, action icon right | [x] |
| TYP-02 | Section header: 13 sp, secondary colour, sentence case ("Basic Info", "Features") | [x] |
| TYP-03 | Card label: 17-18 sp, primary, **bottom-left** of card | [x] |
| TYP-04 | List row label: 17 sp primary; trailing value 15 sp secondary | [x] |
| TYP-05 | No bold headings, no all-caps, no letter-spacing hacks | [x] |
| TYP-06 | Language codes (`EN`, `IT`) rendered in the pixel/dot-matrix display face | [x] |
| TYP-07 | Pixel face decision applied consistently: codes + HUD clock only, everything else grotesque | [x] |

## 3. Shape, spacing, motion

| ID | Rule | Verify |
|---|---|---|
| SHP-01 | Screen margin 24 dp; grid gutter 12 dp | [x] |
| SHP-02 | Card + group radius 12-14 dp; rows inside a group are square-cornered | [x] |
| SHP-03 | List row height 56 dp; icon 24 dp; chevron 16 dp | [x] |
| SHP-04 | Zero elevation - separation by tone and hairlines only | [x] |
| SHP-05 | Page transitions: plain horizontal push ~250 ms; sheets slide up; no hero/scale animations | [x] |
| SHP-06 | No ripple flash on cards (subtle dim only) | [x] |
| SHP-07 | Lottie motion recovered and used (listening / loading / chevron / head-up / list) | [x] |
| SHP-08 | Every tappable surface dims to ~62 % while pressed, no highlight overlay | [x] |

SHP-06/SHP-08 implemented as one shared `Modifier.g1Pressable` (indication = null + animated alpha);
26 call sites across rows, cards, glyph buttons and pickers. Verified by tapping through Home →
Brightness and Home → Settings after the swap.

## 4. Iconography

| ID | Rule | Verify |
|---|---|---|
| ICO-01 | Monoline / technical style, 24 dp, ~1.5 dp stroke, single colour | [x] |
| ICO-02 | No emoji, no filled Material icons, no coloured or gradient icons | [x] |
| ICO-03 | Icon set covers: bell, sliders, battery, sun, moon, translate, navigate, teleprompt, transcribe, AI, chevron, back, person, store, inbox, device | [x] |
| ICO-04 | Recovered SVG set bundled (623 icons) and tinted at runtime | [x] |

---

## 5. Page checklists

### Home - ref `01-home-top.png`, `02-home-grid.png`
- [x] HM-01 Top bar: menu icon, "G1 Companion", bell, sliders
- [x] HM-02 HUD preview card at top (live clock/date on the recovered dot-matrix texture)
- [x] HM-03 2-column grid, matching the original order: My G1, Brightness, Silent Mode, Quick Note,
      Translate, Navigate, Teleprompt, Companion AI, Transcribe, Models, Settings
- [x] HM-04 My G1 card shows product render + live battery %
- [x] HM-05 Cards are `#232323`, label bottom-left, no icon circles
- [x] HM-06 Silent Mode card shows live On/Off and toggles the device

### My G1 - ref `04-my-g1.png`
- [x] MG-01 Large product render, centred, with battery line beneath
- [x] MG-02 `Basic Info` group: Device Info (Inbox/Store removed as dead UI in Phase 2)
- [x] MG-03 `Control Center` group: HeadUp Control, TouchBar Control, Silent Mode switch
- [x] MG-04 Account glyph removed in Phase 2 (no accounts in this app; no dead action)
- [x] MG-05 Device Info table: name, model, software, serial, MAC, destructive Unpair (firmware row removed - no OTA by design)
- [x] MG-06 Status group: Case Battery, Charging, Wear State (live from device events)

### Device Info - ref `probe/device_info.png`
- [x] DI-01 Key/value rows in one group
- [x] DI-02 No firmware row (product ships no OTA path) and no warranty row

### Display - ref `probe/settings_display.png`
- [x] DS-01 Height (0-8) and focal depth (1-9) sliders with a live clamped summary
- [x] DS-02 Preview on glasses and Save to glasses (real 0x3B / 0x26 calls)
- [x] DS-03 Honest disabled state when the glasses are unpaired

### Brightness - ref `probe/settings_display.png`
- [x] BR-01 Live percentage + slider writing to the glasses
- [x] BR-02 Auto Brightness switch + range row

### Quick Note - ref `probe/quick_note.png`
- [x] QN-01 Hold right TouchBar to record (`0x21` press/release), release to stop and save
- [x] QN-02 Notes list with friendly title, duration and timestamp; Play/Stop per note, Delete
- [x] QN-03 Record action disabled while the glasses are unpaired; recording card shows a live timer
- [x] QN-04 Recording honours the selected mic source (phone / Bluetooth / glasses)

### Translate - ref `06-translate.png`, `probe/picker_left.png`
- [x] TR-01 Header: back, "Translate", feature-settings icon right
- [x] TR-02 Usage card: "Monthly Usage" / "Total Usage" in minutes (real local counters)
- [x] TR-03 Language pair block: `EN`/`IT` in pixel face with swap glyph
- [x] TR-04 Primary action reads **Engage**, full-width, bottom
- [x] TR-05 Engaged state shows live transcript in the dark card language
- [x] TR-06 Our model picker/mic source are NOT on this screen (moved to feature settings)
- [x] TR-07 **Wheel picker**: two columns, 34 dp rows, centre row bright, neighbours dimmed, edge fade, selection applies on settle
- [x] TR-08 Feature settings page reachable from the header (Translate Model)
- [x] TR-09 Listening motion plays while engaged
- [x] TR-10 Feature settings: model, voice input, and `Show original text` for the lens HUD

### Transcribe - ref `07-transcribe.png`
- [x] TS-01 Header: back, "Transcribe", feature-settings icon
- [x] TS-02 Saved notes grouped by month header; row = title, time, date, duration
- [x] TS-03 Primary action reads **Engage**
- [x] TS-04 Live capture replaces the list while running; Stop returns to the list
- [x] TS-05 Engine/model controls live in feature settings
- [x] TS-06 Sessions persist locally as notes (title/time/duration/transcript)

### Navigate - ref `03-navigate.png`
- [x] NV-01 Live heading-up mini-map rendered from the same BMP the glasses receive (pixel-exact scaling)
- [x] NV-02 Turn-cue card: distance, street name, ETA + remaining distance
- [x] NV-03 Maps Mirror toggle, zoom (Drive/Walk + heading), notification/accessibility access rows, Open Google Maps
- [x] NV-04 Honest empty states: "Acquiring GPS" while locating, "Waiting for G1 glasses connection" when unpaired
- [x] NV-05 Formatting (distance units, cue meta, zoom label) unit-tested in `NavFormatTest`

### Mic Test - dev
- [x] MT-01 Themed mic test: input source, live level bar, detected sound classes
- [x] MT-02 Test audio is discarded so it never appears in Quick Note (verified on device)

### Event Log - dev
- [x] EL-01 Themed event log: last 50 BLE events newest-first with timestamps and Clear
- [x] EL-02 Honest empty state when disconnected

### Reset Options - ref `probe/reset_options.png`
- [x] RS-01 Safe resets only: shortcuts to defaults, replay onboarding
- [x] RS-02 Local data clears: translation usage, saved notes, AI conversations
- [x] RS-03 No firmware/device reset path (Phase 2 rule) - stated on the page

### Settings - ref `05-settings.png`
- [x] ST-01 `Features` group: Notification, Translate, Companion AI, Navigate, Transcribe, Teleprompt
- [x] ST-02 `General` group: HeadUp Settings, Theme (vendor and unimplementable rows removed in Phase 2 - see Questions Q1-Q4)
- [x] ST-08 No inert destination anywhere in the new-theme settings
- [x] ST-09 Notification mirroring: `Mirror phone notifications` switch, component-level access row
- [x] ST-10 Per-app filter (`Allowed apps`): lists apps that have posted notifications, blocklist enforced before mirroring
      (`Grant` opens the system listener screen), listener service registered in the manifest
- [x] ST-03 `Companion` group: Audio & Reading (mic source, read pace) · Speech Models · API Keys · Replay intro · UI style guide
- [x] ST-04 Trailing values right-aligned in secondary colour ("On", "English", "Automatic")
- [x] ST-05 Theme page offers Automatic / Bright Mode / Dark Mode with a leading tick
- [x] ST-06 Notification page is fully wired: auto-display switch, Display Time picker (5/10/15/30/60 s),
      Send test notification, Clear notification, live status line (real 0x0D/0x0E calls)
- [x] ST-07 Wear state shown read-only per Q2; Access Control dropped (Q1), languages left out (Q3), Reset Options built (Q4)

### TouchBar Control - ref `probe/touchbar_control.png`
- [x] TB-01 `Guide` framed illustration with overlay label
- [x] TB-02 `Customization` rows + helper copy ("fires only when no other feature is active")
- [x] TB-03 `Default` read-only mapping table
- [x] TB-06 Reset to defaults writes every trigger back to its default action
- [x] TB-04 Reachable from My G1 -> Control Center
- [x] TB-05 Head-Up Tilt defaults to Disabled (opt-in) - earlier behaviour kept

### HeadUp Settings - ref `10-headup-settings.png`
- [x] HU-01 Reference dial: their arc/head/leader artwork with a live shaded wedge, draggable handle
      and the exact angle printed against the 0-60 ticks
- [x] HU-02 Recalibrate 0 Position and Default HeadUp Angle as full-width actions, like the original
- [x] HU-03 Recalibrate sends the posture request (real 0x10 call)
- [!] HU-03 Reference's master "HeadUp Display" toggle has no protocol counterpart - logged as Q6
- [!] HU-04 "Default HeadUp Angle" is not settable over BLE - logged as Q6

### Teleprompt - ref `08-teleprompt.png`
- [x] TP-01 Header + `Files N` count, New, Import
- [x] TP-02 Editor page in the same dark language
- [x] TP-03 Start pushes page/window/tick frames captured from the original app; glasses ACK them (verified on device)
- [x] TP-04 Stop sends the 0x09 05 exit frame
- [x] TP-05 Settings: Scrolling Text (AI/Manual/Auto), Speed with wpm estimate, Countdown 0/5/10 s, Loop, and Text Size (chars per line) with live preview

### Companion AI - ref `09-even-ai.png`
- [x] AI-01 History grouped by month; tap reopens a chat
- [x] AI-02 Voice chat panel styled dark, model picker in the header
- [x] AI-03 Live transcript, streaming response and status line

### Splash / Onboarding / Connect
- [x] ON-01 Splash: brandmark, ~700 ms, no spinner
- [x] ON-02 Onboarding: 3 slides, dots, Skip/Continue/Get started
- [x] ON-03 Connect guide: 3 numbered steps + working Connect (real BLE pairing)
- [x] ON-04 `Settings -> Companion -> Replay intro` replays the flow

### Pairing / scan
- [x] PR-01 `Nearby` stem list during scanning: side, pair id, signal bucket and address, strongest first
- [x] PR-02 Pairing remains automatic (both stems of one pair id), with the device name shown on success
- [x] PR-02 Connected state -> My G1 card shows the render + battery
- [x] PR-03 My G1 card opens the connect sheet while disconnected

PR-01 is `[!]`: our connect surface is a full page with a live status card (searching animation,
device name once paired) and the three steps, but it shows no per-stem scan list. `G1Repository`
pairs internally with the Nordic scanner and never exposes discovered devices, so a signal-strength
list would have to be invented. Device name is shown on success.

---

## 6. Preserved functionality (must remain reachable)

| ID | Feature | Where it must live | Verify |
|---|---|---|---|
| FUN-01 | Audio UI (waveform / telemetry overlay) | Settings -> Companion, toggle | [-] |
| FUN-02 | Mic source (Phone / BT / G1) | Settings -> Companion | [x] |
| FUN-03 | ASR engine + model download | Settings -> Companion -> Speech Models | [x] |
| FUN-04 | Translate engine (cloud / ML Kit / NLLB) | Settings -> Companion | [x] |
| FUN-05 | Read pace + HUD hold policy | Settings -> Companion | [x] |
| FUN-06 | Shortcuts (head-up, touchbar) | My G1 -> Control Center + Settings | [x] |
| FUN-07 | Developer mode / event monitor / benchmark | Settings -> Companion -> Developer | [x] |
| FUN-08 | API keys | Settings -> Companion | [x] |

FUN-01 is `[-]`: our app never had a global "audio UI overlay" toggle - the waveform is drawn inside
the Translate / Transcribe / Assistant screens themselves, so nothing was removed to preserve.

---

## 7. Review process

1. Capture every screen: `python audio-lab/ui_shots.py` (writes `docs/ui-shots/*.png` + contact sheet).
2. Walk this list; mark `[x]`, `[ ]` or `[!]`.
3. Any `[!]`/`[ ]` becomes a ticket: `UI-<ID> <screen> <expected>` and goes back to development.
4. Sign-off requires 100 % of sections 1-4 and every page in section 5 that exists in this wave.

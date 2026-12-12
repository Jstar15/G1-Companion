# Parity suggestions — things worth reviewing later

Running log of (a) behaviour the original does better than us, (b) behaviour we do better, and
(c) places where we differ for a reason. **Nothing here is implemented without review.**

Status: `OPEN` · `ADOPTED` · `REJECTED` · `DONE`.

---

## From the APK/asset + screen probe

| # | Area | Original | Ours today | Verdict | Status |
|---|---|---|---|---|---|
| S01 | Settings architecture | Every feature has its **own** settings page (Translate: HeadUp Display + Voice Input), reachable from the feature header **and** global Settings | one global Settings list with everything | **adopt** — move engine/mic/model per feature | OPEN |
| S02 | Feature action | single full-width **Engage** button, no secondary controls on the page | big blue Start + Clear + chips + banner | adopt | OPEN |
| S03 | Language selection | two-column **wheel**, instant apply, selection = position | Material dropdown / dialog | adopt | OPEN |
| S04 | Usage stats | monthly + total minutes on the feature page | we log minutes in audio-lab but never surface them | adopt (cheap, high perceived quality) | OPEN |
| S05 | Home | HUD **preview card** mirroring the lens (clock, weather, calendar, mini-map) | no preview at all | adopt | OPEN |
| S06 | Motion | Lottie: `motion_chevron`, `motion_head_up`, `motion_listening` | plain Material transitions | adopt (assets recovered) | OPEN |
| S07 | Typography | FK Grotesk Neue for UI, dot/pixel face for codes + clock | system sans + monospace | adopt (fonts recovered) | OPEN |
| S08 | Icons | monoline SVG set (498 files) | Material icons + emoji | adopt | OPEN |
| S09 | Device info | serial, MAC, software, firmware, warranty date, per-stem | partial data, no page | adopt | OPEN |
| S10 | TouchBar page | guide photo + customization + default mapping table | configurable 3-trigger list | **we are richer** — keep our config, borrow the guide + table presentation | OPEN |
| S11 | Head-up | angle display, recalibrate 0°, default angle | angle only | adopt recalibrate | OPEN |
| S12 | Notification | master toggle + trigger mode + display time | none | deferred to Wave 3 | OPEN |
| S13 | Wear detection | explicit on/off | we react to wear events but expose nothing | adopt (settings row) | OPEN |
| S14 | Theme | Automatic / Bright / Dark | dark-only after clone | adopt Bright Mode later | OPEN |
| S15 | Brightness | dedicated calibration page | brightness slider in device settings | adopt page | OPEN |
| S16 | Onboarding | carousel + "connect glasses" guide | splash → home | adopt (first-run) | OPEN |

## Where we already differ deliberately (keep)

| # | Area | Ours | Why it stays |
|---|---|---|---|
| S20 | Engine choice | Parakeet/Zipformer on-device, cloud, ML Kit, NLLB | their app is a thin client for their servers |
| S21 | Audio chain | DeepFilter + Silero + neural adaptive audio + telemetry | their app has no DSP surface |
| S22 | Diagnostics | Event monitor, audio benchmark, mic loopback | dev tools we need |
| S23 | Shortcuts | configurable triggers incl. head-up default OFF | safer than their fixed mapping |

## Defects we found in *their* UI during capture (do not copy)

| # | Issue | Detail |
|---|---|---|
| T01 | Settings tap target | `Access Control` row opens the **Android app-info sheet** when tapped after a scroll (our probe hit it twice) — likely a mis-aligned route |
| T02 | Double-tap caveat | Their own copy admits "Custom Double Tap works only when no other feature is active" — hidden constraint, we can do better |
| T03 | No offline story | all features are server-backed; no offline state in UI |

## Defects found in *ours* (fixed already, recorded for the audit)

| # | Issue | Fix |
|---|---|---|
| O01 | Start button dead for 1–3 s | `isStarting` state + spinner (`9d34c9f`) |
| O02 | Head-up default started sessions unconfigured | opt-in default (`06984a3`) |
| O03 | "Tap Start or lift head" copy lied when shortcut disabled | removed (`06984a3`) |
| O04 | Translated lines duplicated by model echo | `TranslationDeduper` (`0542332`) |
| O05 | Glasses mic stalled after ~10 s | bounded mic flow (`16c2e05`) |

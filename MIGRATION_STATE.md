# MIGRATION_STATE.md

**Project:** port the Even G1 application's UI/theme onto **G1 Companion**
**Role:** Senior UI Migration Engineer (strict SDLC state machine)
**Last updated:** 2026-12-12
**Current stage:** `Goal 0 — Stage 1: PLAN` — inventory now **route-backed** (was screenshot-only)
**No application code may be written until Goal 0 stages 1–2 are complete.**

---

## 1. Workspace inspection

### Target app — `G1-Companion` (`C:\Users\Jordan\workspace\G1-Companion`)
```
ui/{components,navigation,screens,theme}   14 screens · 14 routes · Material 3 (Apple-ish colours)
audio-lab/                                 device + PC harnesses (adb, sherpa-onnx, python)
app/src/test/                              59 JVM unit tests
docs/ui-reference/                         13 captured screens + element dumps
```
Current tokens do **not** match the target (`Color.kt`: `#F5F5F7`/`#0B0E14`, primary `#0066CC`).

### Source app — **resolved to option C (decompile)**
`com.even.g1` 1.6.5 (versionCode 84, minSdk 28, targetSdk 35). APKs pulled from the device to
`.reference/` (gitignored): `base.apk` 83.5 MB · `split_config.arm64_v8a.apk` 122.7 MB ·
`en` / `xxhdpi` splits.

**It is a Flutter app**, which makes this far more tractable than native:

| Finding | Detail |
|---|---|
| Framework | Flutter (`assets/flutter_assets/**`, `libapp.so` 27.4 MB in the arm64 split) |
| Assets extracted | **1075 files** → 498 SVG · 320 PNG · 125 dashboard · 29 Lottie JSON · 11 fonts · 3 video |
| Fonts bundled | `FKGroteskNeue-{Light,Regular,Medium}.otf` (UI face) · `EvenRosterGrotesk.ttf` · `EvenFZXS18` (6 MB dot/pixel GB) · `Even_KH-Dot-Kodenmachou` (JP dot) · `Even_MiraeroNormal` (KR) · `Roboto-Light` · `NotoSans-Light` · `checkmarkandbox-Regular.otf` (the ✓ glyph) |
| Palette in SVG assets | `#232323` ×2442 · `#D3D3D3` ×2140 · `#FEF991` ×892 · `#919191` · `#656565` · `#FF453A` · `#4F4F4F` |
| Animations | Lottie `motion_chevron/_head_up/_listening` black+white pairs |
| Route table | **159 route strings** recovered from `libapp.so` → `.reference/routes.txt` |

Colours for surfaces are Compose/Dart constants (not in `resources.arsc`), so exact surface hex is
sampled from screenshots and cross-checked against asset fills; the *vector + font* layer is exact.

---

## 2. Goal 0 — Stage 1 inventory (route-backed)

Route column = string recovered from the shipped binary. `cap` = screenshot + element dump captured.

### Auth / onboarding
| ID | Route | Page | cap | Target | Goal |
|---|---|---|---|---|---|
| P00 | `/splash_screen` | Splash | ❌ | `ui2/onboarding/SplashScreen.kt` | G1 |
| P01 | `/onboarding_page` | Onboarding carousel | ❌ | `ui2/onboarding/OnboardingScreen.kt` | G2 |
| P02 | `/onboarding_page_simple` | Onboarding (simple variant) | ❌ | same, variant flag | G2 |
| P03 | `/guide/connect_glasses` | Pairing guide | ❌ | `ui2/onboarding/ConnectGuideScreen.kt` | G3 |
| P04 | `/login` | Login | ❌ | `ui2/account/LoginScreen.kt` | G4 |
| P05 | `/sign_up` + `/sign_up/email` + `/sign_up/region_select` | Sign-up flow (3 steps) | ❌ | `ui2/account/SignUpScreen.kt` | G4 |
| P06 | `/forget_password` | Reset password | ❌ | `ui2/account/ForgotPasswordScreen.kt` | G4 |

### Core
| ID | Route | Page | cap | Target | Goal |
|---|---|---|---|---|---|
| P07 | `/home_page` | Home (HUD preview + grid) | ✅ | `ui2/screens/HomeScreen.kt` | G5 |
| P08 | `/my_glasses` | My G1 | ✅ | `ui2/screens/MyGlassesScreen.kt` | G6 |
| P09 | `/my_glasses/inbox` | Inbox list | ❌ | `ui2/screens/InboxScreen.kt` | G7 |
| P10 | `/my_glasses/inbox_detail` | Inbox detail | ❌ | `ui2/screens/InboxDetailScreen.kt` | G7 |
| P11 | `/my_glasses/learn_explore` | Learn & explore | ❌ | `ui2/screens/LearnExploreScreen.kt` | G8 |
| P12 | `/store_page` | Store | ❌ | `ui2/screens/StoreScreen.kt` (webview) | G9 |
| P13 | `/refer_a_friend_page` | Refer a friend | ❌ | `ui2/screens/ReferFriendScreen.kt` | G9 |

### Features
| ID | Route | Page | cap | Target | Goal |
|---|---|---|---|---|---|
| P14 | `/translate_page` | Translate (usage · wheel · Engage) | ✅ | `ui2/features/translate/TranslateScreen.kt` | G10 |
| P15 | `/transcribe_page` | Transcribe (note list) | ✅ | `ui2/features/transcribe/TranscribeScreen.kt` | G11 |
| P16 | `/transcribe_detail_page` | Transcribe note detail | ❌ | `.../TranscribeDetailScreen.kt` | G12 |
| P17 | `/telepromt_page` | Teleprompt list | ✅ | `ui2/features/teleprompt/TelepromptScreen.kt` | G13 |
| P18 | `/even_ai_list` | Even AI history | ✅ | `ui2/features/ai/AssistantListScreen.kt` | G14 |
| P19 | AI chat (route in `/debug/ai_chat`; live page inside list) | Even AI chat | ❌ | `.../AssistantChatScreen.kt` | G15 |
| P20 | `/quick_note_list` | QuickNote list | ❌ | `.../quicknote/QuickNoteListScreen.kt` | G16 *(decision D3 revisit)* |
| P21 | `/quick_note_detail_edit` | QuickNote editor | ❌ | `.../QuickNoteEditScreen.kt` | G16 |
| P22 | `/notification_experience_page` | Notification experience | ❌ | `ui2/screens/NotificationExperience.kt` | G17 |
| P23 | `/hand_out_map_setting` | Hand-out map setting | ❌ | `ui2/settings/MapHandoutSetting.kt` | G17 |
| P24 | `/pdfview` | PDF viewer | ❌ | `ui2/screens/PdfViewerScreen.kt` | G18 |
| P25 | `/webview` | Web view | ❌ | `ui2/screens/WebViewScreen.kt` | G18 |

### Dashboard (glasses HUD configuration)
| ID | Route | Page | cap | Target | Goal |
|---|---|---|---|---|---|
| P26 | `/dashboard_config` | Dashboard config hub | ✅ (card) | `ui2/dashboard/DashboardConfigScreen.kt` | G19 |
| P27 | `/dashboard_calendar_setting` | Calendar source | ❌ | `.../CalendarSetting.kt` | G19 |
| P28 | `/dashboard_health_setting` | Health data | ❌ | `.../HealthSetting.kt` | G19 |
| P29 | `/dashboard_news_setting` + `/dashboard_news_source` | News sources | ❌ | `.../NewsSetting.kt` | G19 |
| P30 | `/dashboard_stocks_setting` | Stocks | ❌ | `.../StocksSetting.kt` | G19 |
| P31 | `/dashboard_temp_unit_setting` | Temperature unit | ❌ | `.../TempUnitSetting.kt` | G19 |
| P32 | `/dashboard_time_format_setting` | Time format | ❌ | `.../TimeFormatSetting.kt` | G19 |

### Settings
| ID | Route | Page | cap | Goal |
|---|---|---|---|---|
| P33 | `/settings` | Settings hub | ✅ | G20 |
| P34 | `/settings/about_my_device` (+`/device_name`,`/firmware_version`,`/software_version`) | Device info | ✅ | G21 |
| P35 | `/settings/brightness_calibration` | Brightness calibration | ❌ | G22 |
| P36 | `/settings/head_up_control` | HeadUp control | ❌ | G23 |
| P37 | `/settings/headup_settings` + `/headup_settings_recalibrate` | HeadUp settings | ✅ | G23 |
| P38 | `/settings/touch_bar_control` + `/double_tap_control` + `/press_and_hold` | TouchBar control | ✅ | G24 |
| P39 | `/settings/navigate_settings` | Navigate settings | ❌ | G25 |
| P40 | `/settings/transcribe` | Transcribe settings | ❌ | G25 |
| P41 | `/settings/teleprompt_setting` | Teleprompt settings | ❌ | G25 |
| P42 | `/settings/notification_page` | Notification settings | ✅ | G26 |
| P43 | `/settings/wear_detection` | Wear detection | ❌ | G26 |
| P44 | `/settings/voice_control` | Voice control | ❌ | G27 |
| P45 | `/settings/common_single_select` | Generic single-select picker (shared) | ❌ | G0 primitive |
| P46 | `/settings/privacy_legal` | Privacy & legal | ❌ | G28 |
| P47 | `/settings/reset_option` | Reset options | ❌ | G28 |
| P48 | `/settings/whats_new` | What's new | ❌ | G28 |

### Account
| ID | Route | Page | cap | Goal |
|---|---|---|---|---|
| P49 | `/account` | Account hub | ❌ | G29 |
| P50 | `/account/nick_name` · `/email` · `/birthday` · `/password` | 4 edit pages | ❌ | G29 |

### Shared / cross-cutting
| ID | Item | Evidence | Goal |
|---|---|---|---|
| P51 | Language wheel picker | ✅ `probe/picker_left.png` | G0 primitive |
| P52 | "Engaged" running states (translate/transcribe/teleprompt) | route strings `*_create/_update` | G30 |
| P53 | Offline / error / permission states | — | G30 |
| P54 | Dev-only routes (`/debug/*`, `/health`, `/log`, `/firmware`, `/common`) | routes | out of scope (not user-facing) |
| P55 | Our extras (Audio Lab, Models, API keys, Dev mode, Read pace, Audio UI) | our app | G31 |

---

## 3. Goal queue

| Goal | Scope | Wave | Status |
|---|---|---|---|
| **G0** | Foundation: tokens + fonts (FKGroteskNeue + EvenFZXS18 dot face), SVG→VectorDrawable pipeline, Lottie, primitives (`ScreenScaffold`, `SectionHeader`, `GroupCard`, `ListRow`, `GridCard`, `WheelPicker`, `SingleSelectPage`, toggle/chevron rows, icon set) | 1 | **Stage 1 in progress** |
| G1–G4 | Splash, onboarding (2 variants), connect-guide, auth (login/signup/forgot) | 2 | PENDING |
| G5–G9 | Home, My G1, Inbox (+detail), Learn & explore, Store/Refer | 1 | PENDING |
| G10–G18 | Translate, Transcribe (+detail), Teleprompt, Even AI list (+chat), QuickNote (2), Notification experience, PDF/Web | 1–3 | PENDING |
| G19 | Dashboard config suite (hub + 6 sub-pages) | 2 | PENDING |
| G20–G28 | Settings hub + about device, brightness, head-up, touchbar, per-feature settings, notification/wear, voice control, privacy/reset/what's new | 1–3 | PENDING |
| G29 | Account hub + 4 edit pages | 3 | PENDING |
| G30 | Engaged + offline/error states | 2 | PENDING |
| G31 | Companion settings group (our extras) | 1 | PENDING |

Full per-page acceptance rules: `docs/UI_CHECKLIST.md`. Anatomy: `docs/UI_SPEC.md`.

---

## 4. SDLC board

| Goal | PLAN | DESIGN | IMPLEMENT | TEST | REVIEW |
|---|---|---|---|---|---|
| G0 | 🔄 | ⏳ | ⏳ | ⏳ | ⏳ |
| G1–G31 | ⏳ | ⏳ | ⏳ | ⏳ | ⏳ |

---

## 5. Decisions log

| ID | Decision | Impact |
|---|---|---|
| D1 | Pixel face = **option A**: bundle `EvenFZXS18` / `EvenRosterGrotesk` from the APK for codes + HUD clock | `res/font/` |
| D2 | Dark-first clone; Bright Mode later | theme layer |
| D3 | QuickNote: **revisit** — P20/P21 exist as goals (was "dropped" in the screenshot-only plan) | G16 |
| D4 | Our extras under `Settings → Companion`; nothing deleted | G31 |
| D5 | New `ui2/` package; existing ViewModels untouched; `UI: Classic/New` flag | protects audio pipeline |
| D6 | `UI_CHECKLIST.md` is the Review-stage contract | all goals |
| D7 | Source of truth = decompiled APK + captured screenshots (option C), assets reused (fonts, SVG, Lottie) | fidelity |
| D8 | **Auth pages (P04–P06) are UI-only** — no Even backend; needs a decision on local account behaviour | G4 |

---

## 6. Rollback log

| # | Goal | From → To | Reason | Resolution |
|---|---|---|---|---|
| 1 | G0 | Stage 1 (PLAN) → Stage 1 (PLAN) | Inventory was screenshot-only; route table recovered from `libapp.so` proved 20+ additional pages (dashboard suite, account, onboarding, inbox detail, learn/explore, pdf/web) | inventory replaced with route-backed list (§2) |

---

## 7. Blockers

| # | Blocker | Owner | Status |
|---|---|---|---|
| B1 | ~~No source for the G1 app~~ | — | **CLOSED** — option C accepted; APK decompiled, assets + routes extracted |
| B2 | Auth/backend pages have no Even backend behind them | Jordan | OPEN — UI-only clone or skip? (D8) |

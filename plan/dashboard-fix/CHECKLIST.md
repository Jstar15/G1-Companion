# G1 Dashboard Fix — Live Checklist & Experiment Log

**Plan:** [PLAN.md](./PLAN.md)  
**Target:** Even Realities G1 (FW `1.6.6`)  
**Status Legend:**
- `[ ] TODO` — Not started yet
- `[~] TESTING` — Implemented, waiting on eyes-on G1 hardware check
- `[x] WORKS` — Verified on real G1 glasses (include commit / observation)
- `[!] FAILED` — Tried and did not work / reverted (keep note so we never retry blindly)
- `[-] SKIPPED` — No longer needed

---

## Open Protocol Hypotheses (Test on Real G1)

- [x] **H1 (`06 16` vs `06 15` length):** **WORKS!** 22-byte `06 16 00 <seq> 01 ... 02` accepted by both Left & Right stems on FW 1.6.6 (`L=[06 16 00 40 01 00] R=[06 16 00 40 01 00]`).
- [ ] **H2 (Timezone / Epoch):** `localEpochMs()` works in UK GMT (UTC+0); still verify in a non-UTC timezone (e.g. UTC+7) when travelling or toggling phone timezone.
- [x] **H3 (ACK & Nudge):** **WORKS!** Both Left & Right stems ACK `0x06 0x16` in ~80 ms via `sendBothSequential` with `06 16 00 <seq> 01 00`.
- [x] **H4 (Native Weather Icon + `0x1E` coexistence):** **WORKS!** Native left-hand clock + weather icon/temp updates cleanly alongside the right-hand `0x1E` Weather/News/Stocks panel.

---

## Phase 1 — Clock & Native Weather Header (`0x06 0x16`)

- [x] **T1.1** Add `DashboardTimeWeatherFrame` (22-byte FW 1.6.6 encoder + `localEpochMs()` + WMO→G1 weather icon mapper) + `OutgoingPacketType.DASHBOARD_TIME_WEATHER` / `DASHBOARD_SETTINGS` + `IncomingPacketType.DASHBOARD_RESPONSE` (`0x06`) / `DASHBOARD_SETTINGS_RESPONSE` (`0x04`) / `DASHBOARD_NUDGE_RESPONSE` (`0x22`) + unit test `DashboardTimeWeatherFrameTest` pinning captured hex frame (`06 16 00 38 01 ... 02`).
- [x] **T1.2** Add `G1.sendDashboardTimeWeather()` using `sendBothSequential` (with raw L+R ACK hex logging) and switch `sendDashboardSettings` / `Layout` / `Content` / `Nudge` from `sendBothParallel` to `sendBothSequential`.
- [x] **T1.3** Add `tempUnit` (°C/°F) and `timeFormat` (Auto/24H/12H) to `DashboardConfig` / `DashboardPrefs`, wire initial & weather-updated `0x06 0x16` sync, and add **"Sync Clock & Weather to Glasses"** button on Dashboard settings screen.
- [x] **T1.4** Remove redundant `DUAL` display mode (keep `FULL` = `0x00` and `MINIMAL` = `0x02` via explicit `DashboardDisplayMode.wireCode`).
- [x] **GATE #1 (Eyes-on G1 check):** **PASSED** on Pixel 7 + G1 FW 1.6.6 (`2026-12-20 16:59`). Clock + native weather icon + right-hand `0x1E` panel verified working.

---

## Phase 2 — Reliable Look-Up, Connect & Background Sync

- [~] **T2.1** Promote `HeadUpNewsController` to app-scoped `G1Repository.dashboardController` with a single `Mutex` serializing `0x04` → `0x06 0x16` → `0x06 0x07` → `0x06 0x0C` → `0x22` → `0x1E` on connect, auto-reconnect, and mode change (removing Compose-scoped `LaunchedEffect` from `G1App.kt` and fixing triple `0x06 0x16` send on connect).
- [~] **T2.2** Route merged L+R `deviceEvents` (`OpenDashboard` `F5 1E` + `CloseDashboard` `F5 1F`) inside `G1Repository` with 600 ms dedupe so paired L+R `OpenDashboard` (~35 ms apart in logcat) fire once and work even with screen locked.
- [~] **T2.3** Add 15-minute periodic background weather + `0x06 0x16` sync loop, `ACTION_TIME_CHANGED` / `ACTION_TIMEZONE_CHANGED` receiver, and non-cancelling background refresh on stale Weather look-up.
- [ ] **GATE #2 (Eyes-on G1 check):** Verify Full/Minimal toggle, look-up with phone locked, auto-reconnect, and single `0x06 0x16` on connect.

---

## Phase 3 — DailyDriver-Inspired Right Panel (`0x1E`) Upgrade

- [ ] **T3.1** Add smart right-panel priority (pin newest mirrored message notification or upcoming calendar event when active, falling back to News / Stocks / Weather detail).
- [ ] **T3.2** Add `SleepDashboardResetTimer` (15 s after `CloseDashboard`, silently reset right panel back to primary card for next look-up).
- [ ] **GATE #3 (Eyes-on G1 check):** Verify notification pinning, fallback, and 15 s sleep reset feel natural on look-up.

---

## Phase 4 — Escape Hatch (Only if Native `0x06` Fails Gate #1/#2)

- [ ] **T4.1 (Contingency)** Implement `0x08` host head-up + `0x4E` (`0x31`/`0x51`) phone-rendered two-corner HUD with G1 proportional pixel-width measurement. *(Do not start unless Phase 1–2 hits an unfixable FW 1.6.6 wall.)*

---

## Experiment Log (What We Tried vs. What Happened on the Glasses)

| # | Date | Hypothesis / Change | Wire Frame / Evidence | Eyes-on Result on G1 | Verdict |
|---|---|---|---|---|---|
| 0 | 2026-12-20 | Baseline audit (before changes) | No `0x06 0x16` sent; `0x04`/`0x06`/`0x22` sent via `sendBothParallel` inside `G1App` composable; `OpenDashboard` only on Left stem; Weather fetched mid-glance | Wrong clock on look-up; unreliable look-up updates | Baseline |
| 1 | 2026-12-20 | Phase 1: 22-byte `0x06 0x16` Time+Weather sync (`localEpochMs` + WMO→G1 icon + sequential L→R writes + manual sync button) | TX `06 16 00 40 01 69 09 28 6b 1c c3 64 94 a2 01 00 00 02 08 00 00 02`; ACK `L=[06 16 00 40 01 00] R=[06 16 00 40 01 00]` (~81 ms) | Clock & weather header accurate on G1 FW 1.6.6; `0x1E` Weather/News/Stocks unaffected. Also observed paired L+R `OpenDashboard` (~35 ms apart) and 3× connect `0x06` send (fixed in Phase 2). | **WORKS** |
| 2 | 2026-12-20 | Remove `DUAL` display mode (`FULL`=0x00, `MINIMAL`=0x02) + Phase 2 app-scoped `G1Repository.dashboardController` (single mutex, merged L+R `OpenDashboard` 600ms dedupe, 15m background sync, time/tz receiver) + simplified auto-sync Dashboard UI (removed manual Sync/Refresh/Send buttons) | `06 07 00 <seq> 06 00 02` (Full) / `06 02 02` (Minimal); deduped `0x06 0x16` | Packaged cleanly; ready to install next time Pixel 7 is plugged in | **COMMITTED** |

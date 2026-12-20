# G1 Dashboard Fix & Upgrade Plan (`dashboard-fix`)

**Target repo:** `/home/jordan/workspace/G1-Companion`  
**Reference repo:** `/home/jordan/Downloads/dailydriver-master` (G1 path + HUD state patterns)  
**Target hardware:** Even Realities G1 (FW `1.6.6`, Nordic UART `6E400001-...`)  
**Strategy:** **Option A first** — fix G1's **Native Firmware Dashboard** (`0x04` / `0x06` / `0x1E` / `0x22`) for instant 0 ms look-up wake + crisp native clock/weather graphics, while adapting **DailyDriver's** background sync, event lifecycle, and smart card priority patterns. Keep **Option B** (`0x08` host head-up + `0x4E` custom text HUD) as a clean fallback only if native `0x06` proves unreliable on device.

---

## 1. Root Causes Identified in Current `G1-Companion`

1. **Wrong clock & missing native weather header (`0x06 0x16` never sent):**
   - `docs/G1_BLE_PROTOCOL_MAP.md` confirms `06 16` time/weather sync is not implemented.
   - G1's internal RTC drifts or shows the wrong timezone when you look up because the phone never pushes wall-clock time.
2. **Broken / split look-up & lifecycle wiring (`G1App.kt`):**
   - Dashboard connect init (`0x04`/`0x06`/`0x22`) and `OpenDashboard` collection live inside `@Composable fun G1App` (`LaunchedEffect`), so they die when the Activity is backgrounded.
   - `OpenDashboard` (`F5 1E`) is only collected from `leftDeviceEvents`, while `CloseDashboard` (`F5 1F`) is on `rightDeviceEvents`, and `HeadUp` (`F5 02`) is suppressed without triggering a dashboard refresh.
   - The comment at `G1App.kt:398` claims it re-applies dashboard layout on look-up, but the code never does.
3. **BLE race & un-ACKed parallel writes (`G1.kt`, `G1App.kt`, `protocol.kt`):**
   - `sendDashboardSettings`, `sendDashboardLayout`, `sendDashboardContent`, and `sendDashboardNudge` use `sendBothParallel` (fire-and-forget) instead of `sendBothSequential` (Left → ACK → Right → ACK).
   - Connect init (`G1App.kt:120-149`) and `headUpNewsController.onConnectedChanged(true)` (`G1App.kt:205`) run concurrently with no shared mutex, colliding over BLE.
   - `DashboardSettingsPacket` (`0x04`) is mistyped as `OutgoingPacketType.SET_DISPLAY_SETTINGS` (`0x26`) in `protocol.kt:1199`.
4. **Mid-glance Weather latency (`HeadUpNewsController.kt`):**
   - On look-up, stale Weather triggers a 4 s GPS + HTTP request *while the user is looking up*; looking back down cancels `activeJob` before `0x1E` is sent.

---

## 2. Verified Wire Protocol for G1 Time & Weather Sync (`0x06` sub `0x01`)

Captured directly from the official app on **this exact FW `1.6.6` hardware** (`docs/archive/MIGRATION_STATE.md:810`):

```text
06 16 00 38 01 | 1d af 1d 6b | f4 09 f4 6b a2 01 00 00 | 02 | 0a | 00 | 00 | 02
```

| Offset | Size | Field | Captured Value | Meaning |
|---:|---:|---|---|---|
| `0` | 1 | Command | `0x06` | Dashboard command family |
| `1..2` | 2 | Length (u16 LE) | `16 00` (`22`) | Total frame length in bytes |
| `3` | 1 | Sequence | `0x38` | Wrapping uint8 seq |
| `4` | 1 | Subcommand | `0x01` | Set Time & Weather |
| `5..8` | 4 | `epochSec` (u32 LE) | `1d af 1d 6b` | `1797107485` (`2026-12-12 20:31:25 UTC`) |
| `9..16` | 8 | `epochMs` (u64 LE) | `f4 09 f4 6b a2 01 00 00` | `1797107485172` (`epochSec * 1000 + ms`) |
| `17` | 1 | `weatherIconId` | `0x02` | `00` None, `01` Night, `02` Clouds, `03` Drizzle, `04` Heavy Drizzle, `05` Rain, `06` Heavy Rain, `07` Thunder, `08` Thunderstorm, `09` Snow, `0A` Mist, `0B` Fog, `0C` Sand, `0D` Squalls, `0E` Tornado, `0F` Freezing, `10` Sunny |
| `18` | 1 | `tempC` (signed int8) | `0x0A` (`10`) | Temperature in °C (`10°C`) |
| `19` | 1 | `tempUnit` | `0x00` | `0x00` = °C, `0x01` = °F |
| `20` | 1 | `timeFormat` | `0x00` | `0x00` = 24H, `0x01` = 12H |
| `21` | 1 | Trailing flag | `0x02` | FW 1.6.6 trailing byte (matches `06 07 00 <seq> 06 <mode> 02`) |

### Open Hypotheses to Test on Hardware (tracked in `CHECKLIST.md`)
- **H1 (Frame length):** Does FW 1.6.6 require the exact **22-byte `06 16 00 ... 02`** frame from our capture, or also accept the older 21-byte `06 15 00` community format? → *Start with exact captured 22-byte `06 16 00`.*
- **H2 (Timezone handling):** In UTC+0 (UK), UTC epoch == local epoch. Does FW 1.6.6 display UTC epoch directly (meaning non-UTC zones like Thailand UTC+7 need `epoch + tzOffset`), or does it read timezone elsewhere? → *Test with a temporary timezone shift on phone (`UTC+7`) and verify on-lens clock!*
- **H3 (ACK & Eye order):** Does `0x06 0x16` need `sendBothSequential` (Left → ACK → Right → ACK) and a follow-up `22 05` nudge to repaint immediately? → *Send sequentially + log ACK bytes from both stems.*
- **H4 (Right-hand `0x1E` vs Weather icon):** Does sending `0x06 0x16` populate the native left-hand weather icon + temperature immediately without breaking `0x1E` Quick Note slot 1?

---

## 3. DailyDriver Patterns We Are Adapting

| DailyDriver Component | What Works Well There | How We Adapt It to `G1-Companion` |
|---|---|---|
| `GlassesManager.startDashboardClockLoop()` (`GlassesManager.kt:2827`) | Periodic background refresh loop + auto-refresh on connect & settings change | App-scoped 15-min Time+Weather sync loop + `ACTION_TIME_CHANGED` / `ACTION_TIMEZONE_CHANGED` receiver so G1 clock never drifts |
| `GlassesManager` owns connection + head-up outside Compose | Survives screen lock / Activity backgrounding | Move dashboard connect burst & head-up event listeners out of `G1App.kt` into an app-scoped `DashboardSessionController` owned by `G1Repository` |
| `DashboardApp` + `DashboardPayloadBuilder` (`DashboardApp.kt:910-1002`) | Smart priority: newest message notification pinned first, fallback to calendar/widgets, never shows empty placeholders | Optional Phase 3 upgrade for the right-hand `0x1E` panel: pin latest mirrored message or upcoming calendar event when present, else Weather/News/Stocks |
| `WeatherRepository` background prewarm | Fetches weather asynchronously and pushes once cached | Pre-fetch weather on connect + 15 min timer so both `0x06 0x16` and `0x1E` are already updated *before* you tilt your head up |
| `SleepDashboardResetTimer` (`MiniAppEngine.kt:42-70`) | Silently resets dashboard state after 15 s asleep without waking display | If we add multi-card `0x1E` cycling, reset back to primary widget after head stays down for 15 s |

---

## 4. Phased Implementation Plan

### Phase 1 — Fix the Clock & Native Weather Header (`0x06 0x16`) [HIGHEST PRIORITY]
1. **T1.1 — Protocol & Encoder (`DashboardTimeWeatherFrame.kt` + `protocol.kt`):**
   - Add `OutgoingPacketType.DASHBOARD_TIME_WEATHER`, `OutgoingPacketType.DASHBOARD_SETTINGS` (fixing the `SET_DISPLAY_SETTINGS` mismatch), and `IncomingPacketType.DASHBOARD_RESPONSE` (`0x06` ACK matcher).
   - Create `DashboardTimeWeatherFrame.build(...)` matching the exact 22-byte FW 1.6.6 capture + WMO code → G1 Weather Icon ID (`0x00..0x10`, with night detection `0x01` for clear skies after sunset).
   - Add unit test `DashboardTimeWeatherFrameTest.kt` pinning the exact captured 22-byte hex frame from `MIGRATION_STATE.md:810` byte-for-byte.
2. **T1.2 — Sequential BLE Transport (`G1.kt`, `G1Repository.kt`):**
   - Add `sendDashboardTimeWeather(bytes)` using `sendBothSequential`.
   - Upgrade `sendDashboardSettings`, `sendDashboardLayout`, `sendDashboardContent`, `sendDashboardNudge` to `sendBothSequential` (or ACK-paced sequential writes) so both stems stay in sync.
3. **T1.3 — Wire Time+Weather Sync & Settings (`DashboardPrefs`, `G1DashboardSettingsScreen`):**
   - Add `24H / 12H` time format (defaulting to Android `DateFormat.is24HourFormat(ctx)`) and `°C / °F` unit preferences.
   - Push `0x06 0x16` on connect immediately (with cached weather or `icon=0x00` if no weather yet), then re-push as soon as fresh Open-Meteo weather arrives.
   - **Device Test Gate #1:** Check on real G1 glasses:
     - Is the time now exact?
     - Does `0x06 0x16` show the native weather icon + temperature?
     - Test changing phone timezone (e.g. UTC+7) to verify H2 (UTC vs local-offset epoch)!

### Phase 2 — Fix Look-Up & Connect Reliability (App-Scoped Controller)
1. **T2.1 — Extract `DashboardSessionController` owned by `G1Repository`:**
   - Move the post-connect dashboard sequence (`0x04` → `0x06 0x16` → `0x06 0x07` → `0x06 0x0C` → `0x1E` → `0x22`) out of `G1App.kt` into `DashboardSessionController` behind a single `Mutex`, so connect init, reconnect recovery, and `HeadUpNewsController` never race.
   - Respect `displayManager.isInNativeMode()` before every dashboard write.
2. **T2.2 — Fix Head-Up / Head-Down Event Collection:**
   - Collect merged `deviceEvents` (both Left and Right stems) inside `DashboardSessionController` (survives backgrounding).
   - Handle **both** `G1Event.OpenDashboard` (`F5 1E`) and `G1Event.HeadUp` (`F5 02`) with a ~500 ms dedupe window so one look-up never triggers twice.
   - Handle **both** `G1Event.CloseDashboard` (`F5 1F`) and `G1Event.HeadDown` (`F5 03`).
3. **T2.3 — Background Pre-Warm & Periodic Sync (DailyDriver pattern):**
   - Run a 15-minute periodic loop (while connected & not in native mode) to refresh Weather + re-sync `0x06 0x16` time/weather + update `0x1E` **in the background** so look-up is instant.
   - Register `ACTION_TIME_CHANGED` / `ACTION_TIMEZONE_CHANGED` broadcast receiver to re-sync `0x06 0x16` immediately on timezone/clock change.
   - **Device Test Gate #2:** Test look-up with phone screen locked, after auto-reconnect, after exiting Translate/AI, and across mode switches (Full / Dual / Minimal).

### Phase 3 — DailyDriver-Inspired Right Panel (`0x1E`) Polish (Optional after Gates #1–#2 Pass)
1. **T3.1 — Smart `0x1E` Card Priority:**
   - Add an optional "Smart / Alerts" mode or pin incoming high-priority notifications (from existing `NotificationMirrorService`) and upcoming calendar events (`CalendarContract`, optional permission) to `0x1E` slot 1, falling back to News / Stocks / Weather detail.
2. **T3.2 — Optional Look-Up / Tap Cycling + 15s Sleep Reset:**
   - Adapt DailyDriver's `SleepDashboardResetTimer` (15 s after `CloseDashboard`, silently reset the `0x1E` slot back to the primary widget for the next look-up).

### Phase 4 — Escape Hatch (ONLY if Native `0x06` Fails Device Verification)
- If FW 1.6.6 rejects or mis-renders native `0x06 0x16` even after testing H1/H2/H3, pivot to **Option B** (DailyDriver's `0x08` host head-up + `0x4E` custom two-corner text HUD, with proper G1 proportional pixel-width measurement instead of naive space padding).

---

## 5. Verification & Tracking Discipline
- Every change gets a targeted unit test (`./gradlew :app:testDebugUnitTest --tests "com.jstar.g1companion.dashboard.*"`).
- Every hardware test on the real G1 glasses gets logged in `plan/dashboard-fix/CHECKLIST.md` under **Experiment Log** with exact hex bytes sent, ACK received, and eyes-on result (`WORKS` / `PARTIAL` / `FAILED`).
- If an experiment makes the glasses worse or fails, revert that hypothesis cleanly and mark `[!] FAILED` in `CHECKLIST.md` so we never repeat dead ends.

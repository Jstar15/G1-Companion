# Even Realities G1 — Complete Verified BLE Protocol Map (FW 1.6.6)

> **Capture Source:** Official Even Realities Android App (`com.even.g1`) on Pixel 7 (Android 16)  
> **Glasses Firmware:** `ver 1.6.6, JBD DeviceID 4010` (`net build time: 2025-10-22 14:21:16`)  
> **BLE Service:** Nordic UART Service (`6E400001-B5A3-F393-E0A9-E50E24DCCA9E`), Write `6E400002`, Notify `6E400003`  
> **Golden Flow-Control Rule (Why Official Never Glitches):**  
> Never fire blind timed delays or blast L & R simultaneously on text/control streams. Official app strictly sends **Left → waits for matching `0xC9` / status ACK (~22–45ms) → Right → waits for matching ACK (~35–90ms)**. This enables **6–10 updates/sec** with zero glitches.

---

## 1. Translate (`0x39`, `0x50`, `0x1C`, `0x0F`, `0x0D`, `0x0E`, `0x18`)

Uses a **dedicated native split-pane Translate UI** with **independent top (`0x0F`) and bottom (`0x0D`) text updates** — NOT `0x4E` or `0x15`.

### 1.1 Lifecycle
| Step | Dir | Side | Cmd | Hex Payload | ACK / Response | Notes |
|---|---|---|---|---|---|---|
| 1. Wake / Sync | TX | L, R | `0x39` | `39 05 00 <seq> 01` | `39 05 00 <seq> 01 00` | Shared wake/sync before every active feature |
| 2. Session Init | TX | **R only** | `0x50` | `50 06 00 00 01 01` | `50 06 00 00 01 01` | Shared by Translate, Transcribe, Teleprompt, Navigate |
| 3. Set Languages | TX | L, R | `0x1C` | `1c 00 <srcLang> <dstLang>` | `1c c9 00 ...` | **Verified IDs:** `0x02`=EN, `0x03`=JP, `0x06`=DE |
| 4. Mic ON | TX | **R only** | `0x0E` | `0e 01` | `0e c9 01 ...` | Starts right-stem mic (`0xF1` audio packets) |
| 5. Clear Top Pane | TX | L, R | `0x0F` | `0f <seq> 01 00 00 00 00 0d` | `0f c9 <seq> 01 ...` | Clears Original pane (`\r`) |
| 6. Clear Bottom Pane | TX | L, R | `0x0D` | `0d <seq> 01 00 00 00 00 0d` | `0d c9 <seq> 01 ...` | Clears Translated pane (`\r`) |
| 7. Stream Updates | TX | L → R | `0x0F` / `0x0D` | See §1.2 | `<cmd> c9 <seq> <tot>` | Independent partial pane updates (17–29B, ~110ms RTT) |
| 8. Mic OFF | TX | **R only** | `0x0E` | `0e 00` | `0e c9 00 ...` | Stops mic |
| 9. Exit Mode | TX | **R only** | `0x18` | `18` | `18 c9 00 ...` | Exits back to idle |

### 1.2 Split-Pane Text Packet Format (`0x0F` Top / `0x0D` Bottom)
```
Byte 0:   0x0F (Top/Original) or 0x0D (Bottom/Translated)
Byte 1:   seq         — Independent incrementing uint8 per pane
Byte 2:   totalPkts   — Total packets (0x01 for single packet)
Byte 3:   pktIdx      — 0-based packet index (0x00)
Byte 4:   paneFlag    — 0x00 on 0x0F (and clear packets); 0x02 on 0x0D text updates
Byte 5-6: 0x00 0x00   — Reserved
Byte 7..: UTF-8 text  — Line breaks use 0x0D ('\r'); pad with trailing "\r " ghost lines (top-aligned) so Row 1 stays fixed when Row 2–3 append (leading " \r \r" bottom-aligns and causes Row 1 to jump)
```

---

## 2. Transcribe (`0x39`, `0x50`, `0x52`, `0x53`, `0x0E`)

### 2.1 Lifecycle
| Step | Dir | Side | Cmd | Hex Payload | ACK / Response | Notes |
|---|---|---|---|---|---|---|
| 1. Wake / Sync | TX | L, R | `0x39` | `39 05 00 <seq> 01` | `39 05 00 <seq> 01 00` | — |
| 2. Session Init | TX | **R only** | `0x50` | `50 06 00 00 01 01` | `50 06 00 00 01 01` | — |
| 3. Start | TX | L, R | `0x52` | `52 06 00 <seq> 01 01` | `52 07 00 <seq> 01 c9 01` | `sub=0x01, state=0x01` (Active) |
| 4. Mic ON | TX | **R only** | `0x0E` | `0e 01` | `0e c9 01 ...` | — |
| 5. Stream Text | TX | L → R | `0x52` | See §2.2 (`sub=0x02`) | `52 0a 00 <seq> 02 <tot> <cur> c9` | ~100–130ms/pkt (~8–10 updates/sec!) |
| 6. Heartbeat (5s) | TX | L, R | `0x53` | `53 06 00 <seq> 03 00` | `53 07 00 <seq> 03 c9 00` | Shares `<seq>` with `0x52` |
| 7. Pause | TX | L, R | `0x52` | `52 06 00 <seq> 01 03` | `52 07 00 <seq> 01 c9 03` | `state=0x03` + `0x0E 00` |
| 8. End / Exit | TX | L, R | `0x52` | `52 06 00 <seq> 01 00` | `52 07 00 <seq> 01 c9 00` | `state=0x00` + `0x0E 00` |

### 2.2 Transcribe Streaming Text Format (`0x52`, `sub=0x02`)
```
Byte 0:    0x52       — Command ID
Byte 1-2:  uint16 LE  — Total packet length
Byte 3:    uint8      — Sequence number (shared with 0x52 ctrl & 0x53 heartbeat)
Byte 4:    0x02       — Sub-command: Stream Text
Byte 5-6:  uint16 LE  — Total parts (0x0002 = upper history + lower live tail)
Byte 7-8:  uint16 LE  — Current part, 1-based (0x0001 or 0x0002)
Byte 9-10: uint16 LE  — Init/Reset flag: 0x0001 on first frame, 0x0000 on live updates (in-place, no flicker!)
Byte 11:   0x00       — Reserved
Byte 12..: UTF-8 text — Uses 0x0A ('\n') for line breaks
```

---

## 3. Even AI (`0x56`, `0x54`, `0x55`) — Replaces Legacy `0x4E`

### 3.1 Lifecycle
| Step | Dir | Side | Cmd | Hex Payload | ACK / Response | Notes |
|---|---|---|---|---|---|---|
| 0. Hardware Wake | RX | L, R | `0xF5` | `f5 1e ...` / `f5 1f ...` | — | `0x1E`=TouchBar hold, `0x1F`=release |
| 1. AI Prep | TX | L, R | `0x56` | `56 06 00 00 08 00` | `56 07 00 00 08 00 00` | Sent once on wake |
| 2. Listening | TX | L, R | `0x54` | `54 06 00 <seq> 01 03` | `54 07 00 <seq> 01 c9 03` | `sub=0x01, state=0x03` |
| 3. Thinking | TX | L, R | `0x54` | `54 08 00 <seq> 01 01 00 00` | `54 07 00 <seq> 01 c9 01` | `sub=0x01, state=0x01` |
| 4. Display Init | TX | L, R | `0x54` | `54 0c 00 <seq> 02 01 00 01 00 01 00 00` | `54 0a 00 <seq> 02 01 00 01 00 c9` | `sub=0x02` |
| 5. Stream Text | TX | L → R | `0x54` | See §3.2 (`sub=0x03`) | `54 0a 00 <seq> 03 01 00 01 00 c9` | ~140–190ms/pkt (~6–7 updates/sec) |
| 6. Heartbeat (5s) | TX | L, R | `0x55` | `55 06 00 <hbSeq> 05 <hbSeq>` | `55 07 00 <hbSeq> 05 c9 <hbSeq>` | Every 5.0s |
| 7. Exit | TX | L, R | `0x54` | `54 06 00 <seq> 01 00` | `54 07 00 <seq> 01 c9 00` | `sub=0x01, state=0x00` |

### 3.2 Even AI Streaming Text Format (`0x54`, `sub=0x03`)
```
Byte 0:    0x54       — Command ID
Byte 1-2:  uint16 LE  — Total packet length
Byte 3:    uint8      — Sequence number
Byte 4:    0x03       — Sub-command: Stream Text
Byte 5-6:  uint16 LE  — Total chunks (0x0001)
Byte 7-8:  uint16 LE  — Current chunk, 1-based (0x0001)
Byte 9-10: uint16 LE  — Offset/scroll (0x0000)
Byte 11:   0xFF       — Display flags
Byte 12..: UTF-8 text — Uses 0x0A ('\n') for line breaks
```

---

## 4. Teleprompt (`0x39`, `0x50`, `0x09`, `0x24`, `0x25`)

| Action | Side | Cmd | Hex Payload | ACK | Notes |
|---|---|---|---|---|---|
| Init + Text | L, R | `0x09` | `09 <len_u16> <seq> 01 <tot_u16> <cur_u16> 01 80 00 <utf8>` | `09 <len_u16> <seq> 01 <tot_u16> <cur_u16> 00` | `sub=0x01`, `0x80` = init flag |
| Scroll Update | L, R | `0x09` | `09 <len_u16> <seq> 07 <tot_u16> <cur_u16> 07 00 00 <utf8>` | `09 <len_u16> <seq> 07 <tot_u16> <cur_u16> 00` | `sub=0x07` |
| Pause / Pos | L, R | `0x24` | `24 12 00 <seq> 06 01 00 00 00 00 00 00 00 00 11 00 00 00` | `24 12 00 <seq> 06 01` | Pauses auto-scroll |
| Heartbeat (2s) | **R only** | `0x25` | `25 06 00 <seq> 04 <seq>` | `25 06 00 <seq> 04 <seq>` | Every 2.0s |
| End / Exit | L, R | `0x09` | `09 06 00 <seq> 05 01` | `09 06 00 <seq> 05 01` | `sub=0x05` |

---

## 5. Navigate (`0x39`, `0x50`, `0x0A`)

| Sub-Cmd | Side | Hex Format | Notes |
|---|---|---|---|
| `0x00` Start | L, R | `0a 06 00 <seq> 00 01` | Enters Navigate UI |
| `0x01` Turn Info | L, R | `0a <len_u16> <seq> 01 <turnIcon> <dist_u16> <unit_u16> <eta>\0<mileage>\0<street>` | e.g. `03` = Turn Right, `"1 hr 3 min\03.4mi\0Perry Road"` |
| `0x02` Mini-Map | L & R | `0a <len_u16> <seq> 02 0b 00 <idx_u16> <RLE 1-bit bitmap>` | **11 packets (~2KB, ~400ms)** — partial mini-map region! |
| `0x03` Overview Map | L & R | `0a c3 00 <seq> 03 5a 00 <idx_u16> 00 <1-bit bitmap>` | 90 packets (Head-Up full overview map) |
| `0x04` Heartbeat (1s) | **R only** | `0a 06 00 <seq> 04 <hbSeq>` | Every 1.0s |
| `0x05` Exit | L, R | `0a 06 00 <seq> 05 01` | Clean exit from Navigate |

---

## 6. Dashboard (`0x06`, `0x22`, `0x04`) & QuickNote (`0x1E`)

### 6.1 Dashboard (`0x06` + `0x22`)
| Sub-Cmd | Side | Hex Format | Notes |
|---|---|---|---|
| `0x06 sub=0x06` | L, R | `06 07 00 <seq> 06 <mode> <pane>` | **Display Mode:** `0x00`=Full, `0x01`=Dual, `0x02`=Minimal |
| `0x06 sub=0x01` | L, R | `06 16 00 <seq> 01 <unixSec_u32_LE> <unixMs_u64_LE?> <icon> <tempC> <isF> <is12h>` | Time + Weather sync (22 bytes) |
| `0x06 sub=0x03` | L, R | `06 0c 00 <seq> 03 01 00 01 00 00 04 01` | Calendar / Left pane update |
| `0x06 sub=0x07` | L, R | `06 <len_u16> <seq> 07 <tot_u16> <idx_u16> <data>` | Widget / Map bitmap (28 packets = ~5KB for Map widget) |
| `0x22` Show/Refresh | **R only** | `22 05 00 <seq> 01` | Commits/displays updated Dashboard |
| `0x04` App Config | L | `04 01 00 <utf8_json>` | Syncs `{"calendar_enable":false,...}` |

### 6.2 QuickNote (`0x1E`)
```
1e <len_u16> <seq> 03 01 00 01 00 <slot_1..4> <action_01=set> <titleLen_u8> <titleUtf8> <bodyLen_u16> <bodyUtf8>
```
Example: `1e 1c 00 7c 03 01 00 01 00 01 01 08 "Greeting" 06 00 "Hello."`

---

## 7. Device Settings, Queries & Hardware Controls

| Cmd | Side | TX Hex | RX / ACK | Function |
|---|---|---|---|---|
| `0x03` | L, R | `03 0c 00` (ON) / `03 0a 00` (OFF) | `03 c9 ...` | **Silent Mode** (Note: **3 bytes** in official app vs 2 bytes in v1) |
| `0x08` | L, R | `08 06 00 00 03 <mode>` | Echo | **HeadUp Control:** `0x00`=Dashboard, `0x02`=None |
| `0x23` | L, R | `23 74` | ASCII string (200B) | **Firmware Version** (`net build time: ..., ver 1.6.6, JBD DeviceID 4010`) |
| `0x26` | L, R | `26 06 00 <seq> 05 <feat>` | `26 06 00 <seq> 05 c9` | **Double-Tap Custom Feature:** `0x00`=None, `0x02`=Translate |
| `0x26` | L | `26 08 00 01 02 00 <h> <d>` | `26 ... c9` | **Display Height & Depth** (already in v1) |
| `0x29` | R | `29` | `29 65 <val> <auto>` | **Get Brightness** (already in v1) |
| `0x2B` | L, R | `2b` | `2b 69 <state> ...` | **Get Silent Mode** (already in v1) |
| `0x2C` | L, R | `2c 01` | `2c 66 <batt%> ...` | **Battery & Stem Status** (polled every 10s; 2 bytes `2c 01`) |
| `0x32` | R | `32` | `32 c9 ...` | **Get Head-Up Angle** (already in v1) |
| `0x37` | L, R | `37` | `37 37 ...` | **Case / Charging / Hardware Status** |
| `0x3B` | R | `3b` | `3b ...` | **Get Display Settings** (already in v1) |
| `0x4F` | L | `4f 01 0f` | `4f c9 ...` | **Notification Auto-Display** (already in v1) |
| `0xF5` | *(RX)* | — | `f5 <event> ...` | **Glasses Events:** `0x02`/`0x03` wear/head-up, `0x04` Left triple-tap (Silent Mode toggle), `0x0A` status, `0x17` Left press & hold (Left only), `0x18` Left press & hold released (Left only), `0x1E` TouchBar hold, `0x1F` TouchBar release |

---

## 8. Live Hardware Verification Results (2026-12-05 — ALL 3 PASSED!)
1. **Translate (`0x39` + `0x50` + `0x1C` + `0x0F` / `0x0D`) — VERIFIED ON GLASSES:**
   - With `1c 00 <src> <dst>`, `0x0F` alone renders reliably on both eyes in **1 single packet (~110ms RTT)** (`L=true R=true`).
   - `0x0D` alone is ignored by FW `1.6.6` unless paired immediately after a matching `0x0F` with the same `seq` (and `0x0D` then overwrites `0x0F`).
   - For translated-only HUD display, sending translated phrases over **`0x0F`** with a FIFO minimum reading-time queue (`1200ms + 35ms/char`, clamped `1.5s–4.5s`) gives smooth, readable flow at half the BLE bandwidth!
2. **Transcribe (`0x39` + `0x50` + `0x52` + `0x53`) — VERIFIED ON GLASSES:**
   - Sending **Part 1 (`02 00 01 00`) followed by Part 2 (`02 00 02 00`)** on every redraw (matching the official app) commits cleanly at **~180–220ms RTT** (`L=true R=true`).
   - *Important Finding:* Sending Part 2 alone without Part 1 gets dropped/misaligned by FW `1.6.6` during live speech — always send the complete 2-part pair using a `CONFLATED` channel so stale intermediate words are skipped!
3. **Even AI (`0x56` + `0x54` + `0x55`) — VERIFIED ON GLASSES:**
   - Full state machine (`Listening` → `Thinking` → `Display Init` → `sub=0x03` streaming) works on both eyes at **104–150ms RTT** (`L=true R=true`), ~5x faster than legacy `0x4E` + 600ms throttle.
4. **Transport Fix (`G1Device.kt`):**
   - Fixed a queue-wedging bug where a timed-out `sendRequestForResponse()` left `currentRequest` stuck for 5 seconds; timeouts now cleanly clear and advance the queue.
5. **Glasses Mic Activation Order (`0x0E 01`):**
   - `0x0E 01` (Mic ON, R stem only) **must** be sent **after** `0x39 → 0x50 → 0x1C` (Translate) or `0x39 → 0x50 → 0x52 01` (Transcribe) completes. Sending `0x0E 01` before mode init races with firmware startup and drops mic audio.
   - Following this exact order allows activating the G1 microphone **directly from a UI button** as well as via Head-Up (`0xF5 1E` / `OpenDashboard`).
6. **Dual-Eye Bitmap Speedup (`0x15` for Unsupported Scripts like Thai):**
   - Unlike text/control packets (which require strict **L → ACK → R → ACK** sequential flow), bulk 1-bit `0x15` BMPs (576×136 = ~9.8KB, 51 packets/eye) stream **2× faster (~1.0s vs ~2.2s)** and stay visually synchronized when Left and Right stems are transmitted **in parallel** (`awaitAll`), matching how the official app streams Navigate/Dashboard bitmaps.
7. **Closed-Loop `WAKE_SYNC` (`0x39`) & `SESSION_INIT` (`0x50`) Recovery (2026-12-06):**
   - `0x39` returns device state in `bytes[5]`: `0x00` = idle/ready, `0x07` = Silent Mode active, `0x06`/`0x0B` = busy native transition.
   - If `0x39` does not return `0x00` (e.g. after Left triple-tap `0xF5 0x04` toggles Silent Mode), `0x50` fails (`R=false` / `bytes[5]=0x02`) and subsequent mode starts (including Navigate `0x0A`) fail on the Right lens. Always clear Silent Mode (`03 0A 00`) / Exit (`0x18`) and poll until `0x39 -> 0x00` and `0x50 -> 0x01` before starting Translate, Transcribe, Teleprompt, or Navigate.
8. **Left Stem Hardware Shortcuts (FW `1.6.6`):**
   - Left stem double-tap emits no `0xF5` event while idle; Left triple-tap (`0xF5 0x04`) toggles hardware Silent Mode; Left press & hold emits `0xF5 0x17` (held) and `0xF5 0x18` (released) on the Left lens only. Triggering custom shortcuts on `0xF5 0x18` prevents native Even AI from overwriting the HUD on release.
9. **Navigate (`0x0A`) Packet Priority:**
   - Send the 11-packet mini-map (`sub=0x02`, ~350–400ms) **before** the 90-packet Head-Up Overview Card (`sub=0x03`) on route start so the live street mini-map appears immediately instead of queueing behind the overview bitmap.

---

## Dashboard & Widget Frames (decoded 2026-12-12)

All frames below were captured by **driving the shipped Even app one tap at a time** and diffing its
BLE writes, then reproduced byte-for-byte in our app (pinned by unit tests).

### Display mode + widget slot

```
06 07 00 <seq> 06 <mode> <slot>
```

| Field | Values |
|---|---|
| `mode` | `00` Full · `01` Dual · `02` Minimal |
| `slot` | `00` calendar · `01` quick note · `03` map · `04` news |

Sent on connect, on any mode/widget change, and (in the shipped app) on head-up tilt.
The earlier assumption that the mode lived in the trailing byte of a `06 0c` frame was wrong - that
frame is the combine-card update, and it is why only "Full" ever appeared to work.

### Dashboard content frame

```
06 0c 00 <seq> 03 01 00 01 00 00 <slot> 01
```

Sent when the lens should draw the selected widget. Firing it **without** content leaves the panel on
"No data selected", so it must be gated on real data.

### Settings blob (panel flags + dashboard mode)

```
04 01 00 {"calendar_enable":false,"call_enable":true,"msg_enable":true,"ios_mail_enable":true,
          "dashboard_combine_mode":"full|dual|minimal",
          "dashboard_main_widget_mode":"quick_note|news|map"}
```

JSON key names recovered from the APK strings; values are the app's Dart enum names.

### Widget text (placeholder mechanism - does NOT paint the panel)

```
1e <len> 00 <seq> 03 01 00 01 00 <slot> 01 <keyLen> <key> <valLenLo> <valLenHi> <value>
```

Captured example: `1e 1c 00 32 03 01 00 01 00 01 01 08 "Greeting" 06 00 "Hello."`
Useful for text-only HUD messages, not for the dashboard widget surface.

### Display nudges

```
22 05 00 <seq> 01      display nudge, sent around dashboard updates
39 05 00 <seq> 01      wake / mode sync
06 16 00 <seq> 01 <epoch seconds BE32> <field2 BE32> a2 01 00 00 05 0a 00 00 02
```

The `06 16` frame accompanies dashboard updates and carries an epoch-seconds timestamp.

### Bitmap widget panel (`06 bd`) - NOT decoded

189-byte frames, e.g.:

```
06 bd 00 <seq> 07 1c 00 06 00 7f 00 80 01 00 00 00 00 80 3f ...
```

Contain 32-bit floats and a raster. This is the only content that actually fills the firmware's
widget panel. **We could not recover the full payloads**: the shipped app's own log truncates every
write to 28 bytes, and the phone's HCI snoop log (`btsnooz_hci.log`) contained **zero outgoing ATT
writes** across three capture attempts, so the raster never reached us.

## Capture methodology - what works and what does not

1. **Best method:** drive the shipped app from `adb` one tap at a time, clear `logcat` before each
   tap, and diff the writes. This is how the mode/widget frames and the teleprompter protocol were
   decoded.
2. **The shipped app's log truncates payloads at 28 bytes** (`ble_L`/`ble_R` tags), so large frames
   (>= 100 bytes) can never be read from logcat - only their headers.
3. **`adb bugreport` + btsnoop** did not help on this device: the log rotates fast (~64 KB) and the
   captured windows contained no host->controller writes at all.
4. **Only one app can hold the glasses at a time.** If our app is connected, the shipped app sends
   nothing (and vice versa). Always `adb shell am force-stop <other app>` before capturing.

## Telemetry events (already implemented)

Case/charging/battery arrive as `F5` device events a few seconds after connecting:

| Frame | Meaning |
|---|---|
| `F5 0A <pct>` | glasses battery |
| `F5 0F <pct>` | case battery |
| `F5 0E 00/01` | case charging |
| `F5 09 00/01` | glasses-side charging |
| `F5 08` / `F5 0B` | lid open / lid closed-charging |

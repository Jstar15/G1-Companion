# Even Realities G1 — Verified BLE Protocol Map (FW 1.6.6)

This map documents **what G1 Companion actually sends and accepts** on FW `1.6.6`. It was audited against
the implementation and the pinned protocol tests, not just captures.

- **Source of truth:** `app/src/main/java/com/example/fahrplan/core/protocol.kt` (packet encoders),
  `core/G1.kt` (transport/session/mode lifecycles), `dashboard/DashboardLayoutFrame.kt`,
  `dashboard/DashboardContentFrame.kt`
- **Pinned by tests:** `core/NavigateProtocolTest.kt`, `core/TeleprompterPacketTest.kt`,
  `ui2/DashboardLayoutFrameTest.kt`
- **Last audited:** 2026-12-14
- **Glasses:** FW `ver 1.6.6, JBD DeviceID 4010` (`net build time: 2025-10-22 14:21:16`)
- **Test device:** Google Pixel 7, Android 16

**Legend:** ✅ implemented and/or covered by a packet test · 📷 observed in captures but not implemented ·
⚠️ capture-only or still uncertain

---

## 0. Transport, framing and flow control

- **Service:** Nordic UART `6E400001-B5A3-F393-E0A9-E50E24DCCA9E`
- **Write:** `6E400002-B5A3-F393-E0A9-E50E24DCCA9E`
- **Notify:** `6E400003-B5A3-F393-E0A9-E50E24DCCA9E`
- Two independent stems (Left/Right). Commands that must update both eyes are sent
  **Left → wait ACK → Right → wait ACK** (`sendBothSequential`), never blasted together.
- Right-only commands use `sendRightAck`.
- Most multi-byte lengths are **uint16 little-endian**; sequence numbers are uint8 and wrap per mode.
- The app treats **any response with the matching command byte as an ACK**. Exact ACK body bytes are
  informational, not parsed field-by-field.

### Session handshake

| Step | Dir | Side | Bytes | Meaning |
|---|---|---|---|---|
| Wake / mode sync | TX | L, R | `39 05 00 <seq> 01` | ACK bytes[5] = state: `00` ready, `07` silent mode, `06`/`0B` busy |
| Session init | TX | **R only** | `50 06 00 00 01 01` | ACK bytes[5] must be `01` |
| Exit | TX | L, R | `18` | Leaves a native mode |

`wakeAndInitSession()` retries: it polls `0x39` until both stems report `00`, clears Silent Mode
(`03 0A 00`) or sends Exit (`18`) when busy, then requires `0x50` status `01` before starting
Translate, Transcribe, Teleprompt or Navigate.

---

## 1. Translate — `0x1C / 0x0F / 0x0D / 0x0E / 0x18` ✅

Native split-pane Translate UI: independent **top/original** and **bottom/translated** panes.

### Lifecycle

| Step | Side | Bytes | Notes |
|---|---|---|---|
| Wake + init | L, R then R | `39 05 00 <seq> 01`, `50 06 00 00 01 01` | `wakeAndInitSession()` |
| Set languages | L, R | `1C 00 <src> <dst>` | **4-byte frame, no length field** |
| Clear top | L, R | `0F <seq> 01 00 00 00 00 0D` | `\r` because text begins at byte 7 |
| Clear bottom | L, R | `0D <seq> 01 00 00 00 00 0D` | clear flag `00` |
| Mic ON | **R only** | `0E 01` | 2-byte frame |
| Text updates | L, R sequential | see below | Top and bottom can share a seq |
| Mic OFF | **R only** | `0E 00` | |
| Exit | **R only** | `18` | `stopNativeTranslate()` |

**Language IDs implemented:** `0x02` = English, `0x03` = Japanese, `0x06` = German. Anything else
falls back to `0x02`. For Thai, the app sends **already-translated text** and does not rely on the
glasses' own translation engine.

### Text packet format

```
0x0F  <seq> <totalPkts> <pktIdx> 00 00 00 <UTF-8, \n -> \r>
0x0D  <seq> <totalPkts> <pktIdx> <flag> 00 00 <UTF-8, \n -> \r>
```

- No length field; 7-byte header then text.
- `flag` = `0x02` for bottom text, `0x00` for a bottom-pane clear.
- `totalPkts`/`pktIdx` are 1/0 for a single packet.
- The app pads to three lines with trailing `"\r "` ghost lines so Row 1 stays anchored.
- `updateTranslatePair()` sends top and bottom with the **same seq**; `updateTranslateTop()` and
  `updateTranslateBottom()` increment independently.
- Historical observation (FW 1.6.6): a bottom-only `0x0D` can be ignored unless paired with a top
  frame using the same seq. The current app always pairs them when both panes are needed.

---

## 2. Transcribe — `0x52 / 0x53 / 0x0E` ✅

### Lifecycle

| Step | Side | Bytes | Notes |
|---|---|---|---|
| Wake + init | L, R then R | `39 …`, `50 …` | |
| Start | L, R | `52 06 00 <seq> 01 01` | `sub=01`, state `01` |
| Text | L, R sequential | see below | `sub=02` |
| Heartbeat (5 s) | L, R | `53 06 00 <seq> 03 00` | shares the `0x52` seq counter |
| Pause | L, R | `52 06 00 <seq> 01 03` | packet encoder supports it; no caller today |
| End | L, R | `52 06 00 <seq> 01 00` | `stopNativeTranscribe()` |

### Streaming text format (`sub=02`)

```
0x52 <len_u16_LE> <seq> 02 <totalParts_u16_LE> <currentPart_u16_LE>
     <firstFrame: 01|00> 00 00 <UTF-8>
```

- Header is **12 bytes**; `len` counts the whole frame.
- `firstFrame` is **one byte at offset 9**; offsets 10–11 are reserved `00 00`.
- `totalParts` is normally `2`: part 1 = upper history, part 2 = lower live tail.
- `currentPart` is 1-based.
- The app sends both parts on every redraw (`updateTranscribeBoth`).
- `updateTranscribePart2Only()` exists but sending part 2 alone is known to misalign the firmware
  during live speech; use the complete pair.

---

## 3. Even AI — `0x56 / 0x54 / 0x55` ✅

| Step | Side | Bytes | Notes |
|---|---|---|---|
| AI prep | L, R | `56 06 00 00 08 00` | sent once at start |
| Listening | L, R | `54 06 00 <seq> 01 03` | |
| Thinking | L, R | `54 08 00 <seq> 01 01 00 00` | 8-byte state frame |
| Display init | L, R | `54 0C 00 <seq> 02 01 00 01 00 01 00 00` | `sub=02` |
| Stream text | L, R sequential | see below | `sub=03` |
| Heartbeat (5 s) | L, R | `55 06 00 <hbSeq> 05 <hbSeq>` | separate hb counter |
| Exit | L, R | `54 06 00 <seq> 01 00` | |

### Streaming text format (`sub=03`)

```
0x54 <len_u16_LE> <seq> 03 <totalChunks_u16_LE> <currentChunk_u16_LE>
     00 00 FF <UTF-8>
```

- Header 12 bytes; the app appends `\n` to each streamed text call.
- `totalChunks`/`currentChunk` are `1/1` for the normal single-chunk stream.
- `FF` at offset 11 is the display flag.

`startNativeEvenAI()` clears a stuck Silent Mode/busy state first, sends `0x56`, then Listening.
Heartbeats are scheduled separately.

---

## 4. Teleprompt — `0x09 / 0x24 / 0x25` ✅

Verified byte-for-byte against live `com.even.g1` captures on FW `1.6.6` (2026-12-20). All multi-stem
writes use **Left → ACK → Right → ACK** (`sendBothSequential`). A single wrapping uint8 `seq`
counter is shared across `0x09`, `0x24`, and `0x25` within a session.

### Lifecycle

| Step | Side | Exact Bytes | Observed ACK |
|---|---|---|---|
| Wake + init | L, R then R | `39 05 00 <seq> 01`, `50 06 00 00 01 01` | `39 05 00 <seq> 01 00`, `50 06 00 00 01 01` |
| Start / Init (`sub=01`) | L, R seq (per chunk) | `09 <len_u16_LE> <seq> 01 <tot_u16_LE> <idx_u16_LE> 01 <modeFlag> <progressPct> <UTF-8>` | `09 <len_u16_LE> <seq> 01 <tot> <idx> 00` (10 B) |
| Mic ON (AI mode only) | **R only** | `0E 01` | `0E C9 01 …` |
| Auto / AI update (`sub=07`) | L, R seq (per chunk) | `09 <len_u16_LE> <seq> 07 <tot_u16_LE> <idx_u16_LE> <progressPct> 00 00 <UTF-8>` | `09 <len_u16_LE> <seq> 07 <tot> <idx> 00` (10 B) |
| Manual update (`sub=03`) | L, R seq (per chunk) | `09 <len_u16_LE> <seq> 03 <tot_u16_LE> <idx_u16_LE> <progressPct> 00 00 <UTF-8>` | `09 <len_u16_LE> <seq> 03 <tot> <idx> 00` (10 B) |
| Pause (`0x24`) | L, R seq | `24 12 00 <seq> 06 01 00 00 00 00 00 00 00 00 03 00 00 00` (18 B) | `24 12 00 <seq> 06 01` (6 B) |
| Resume (`0x24`) | L, R seq | `24 12 00 <seq> 06 00 00 00 00 00 00 00 00 00 04 00 00 00` (18 B) | `24 12 00 <seq> 06 00` (6 B) |
| Heartbeat (`0x25`, every 2 s) | **R only** | `25 06 00 <seq> 04 <seq>` (6 B) | `25 06 00 <seq> 04 <seq>` (6 B) |
| Mic OFF (AI mode only) | **R only** | `0E 00` | `0E C9 00 …` |
| Exit (`sub=05`) | L, R seq | `09 06 00 <seq> 05 01` (6 B) | `09 06 00 <seq> 05 01` (6 B) |

### Field details (verified captures)

- **Header is 12 bytes** (`len_u16_LE = 12 + utf8Bytes.size`).
- **`<tot_u16_LE>` / `<idx_u16_LE>`:** 1-based chunk index (e.g. `02 00` total, `01 00` then `02 00`).
  Each visible window (~5–7 lines) is split into chunks of ≤110 UTF-8 bytes.
- **`<modeFlag>` (byte 10 on `sub=01`):**
  - `0x80` = **Auto** (`09 1d 00 0e 01 02 00 01 00 01 80 00 "\nWelcome to G1.\n"`)
  - `0x81` = **Manual** (`09 2e 00 09 01 02 00 01 00 01 81 00 …`)
  - `0x82` = **AI** (`09 55 00 05 01 02 00 01 00 01 82 1d …`)
- **`<progressPct>` (`0..100`):** Byte **11** on `sub=01` init (`0x00` = 0%, `0x46` = 70%, `0x1d` = 29%),
  and byte **9** on `sub=07` / `sub=03` updates (`0x07` = 7%, `0x15` = 21%, `0x5c` = 92%).
- **Width slider centering:** Narrower widths wrap text at fewer characters per line and pad each
  line with leading ASCII spaces (`0x20`) to optically center the text column on the 576 px lens.
- **Dashboard restore:** After `09 06 00 <seq> 05 01`, the official app re-pushes `06 07` / `06 16` /
  `06 0c` / `22 05` so the glasses return cleanly to the synced Dashboard.

---

## 5. Navigate — `0x0A` ✅

| Sub | Side | Bytes | Notes |
|---|---|---|---|
| `00` Start | L, R | `0A 06 00 <seq> 00 01` | `startNativeNavigate()` retries once |
| `01` Turn info | L, R | see below | |
| `02` Mini-map | L & R in parallel | `0A <len_u16_LE> <seq> 02 <total_u16_LE> <idx_u16_LE> <data>` | 185-byte chunks, 1-based idx |
| `03` Overview | L & R in parallel | `0A <len_u16_LE> <seq> 03 <total_u16_LE> <idx_u16_LE> 00 <data>` | 185-byte chunks, 1-based idx |
| `04` Heartbeat (1 s) | **R only** | `0A 06 00 <seq> 04 <hbSeq>` | |
| `05` Exit | L, R | `0A 06 00 <seq> 05 01` | |

### Turn-info payload

```
0A <len_u16_LE> <seq> 01 <turnIcon> <distance_u16_LE> 0A 00
   <duration>\0<remaining>\0<street>\0<nextTurnDistance>\0<arrivalTime>\0
```

- Header is 10 bytes; `len` counts the whole frame.
- Offset 8–9 is the **constant `0A 00`** seen in FW 1.6.6 captures. It is **not** the
  `G1DistanceUnit` enum; that enum only changes the text suffix in `<nextTurnDistance>`.
- String order is duration, remaining distance, street, next-turn distance, arrival time.
- If `etaText` looks like a clock time, it is written to `<arrivalTime>` and `<duration>` is left
  empty; otherwise it is written to `<duration>`.
- Turn icons: `01` straight, `02` slight right, `03` right, `04` sharp right, `05` U-turn,
  `06` sharp left, `07` left, `08` slight left, `09` roundabout, `0A` arrive.

On route start the app sends the mini-map first, then the overview, so the street map appears before
the 90-packet overview frame is queued.

---

## 6. Dashboard and Quick Note — `0x04 / 0x06 / 0x22 / 0x1E` ✅ (subset)

### Settings blob (`04 01 00`)

```
04 01 00 {"calendar_enable":false,"call_enable":true,"msg_enable":true,
          "ios_mail_enable":true,"dashboard_combine_mode":"full|minimal"}
```

Sent sequentially to both stems (`sendBothSequential`). The app writes exactly these five keys; it
does **not** send a `dashboard_main_widget_mode` key.

### Time & Weather Sync (`06 16 00 <seq> 01 …`) ✅

Verified on FW `1.6.6` (2026-12-20, both Left & Right stems return `06 16 00 <seq> 01 00`):

```
TX  : 06 16 00 <seq> 01 <epochSec_u32_LE> <epochMs_u64_LE> <iconId> <tempC_i8> <unit> <timeFmt> 02
ACK : 06 16 00 <seq> 01 00
```

- `epochSec` / `epochMs`: local wall-clock epoch (`utcMs + TimeZone.getDefault().getOffset(utcMs)`).
- `iconId`: `00` None, `01` Night, `02` Clouds, `03` Drizzle, `04` Heavy Drizzle, `05` Rain,
  `06` Heavy Rain, `07` Thunder, `08` Thunderstorm, `09` Snow, `0A` Mist, `0B` Fog, `0C` Sand,
  `0D` Squalls, `0E` Tornado, `0F` Freezing, `10` Sunny.
- `unit`: `00` = °C, `01` = °F; `timeFmt`: `00` = 24H, `01` = 12H.
- Sent on connect, every 15 minutes in the background, on system time/timezone change, and on
  manual sync via `DashboardTimeWeatherFrame`.

### Layout (`06 07 00 <seq> 06 <wireCode> 02`)

```
Full    : 06 07 00 <seq> 06 00 02
Minimal : 06 07 00 <seq> 06 02 02
```

Dual (`0x01`) was removed from the UI because it rendered identically to Full on FW 1.6.6;
`DashboardDisplayMode.wireCode` preserves `0x02` for Minimal. The final byte is the fixed value
`02` in the current frame (a pane/card selector), **not** the widget slot. The app sends layout on
connect and whenever the dashboard mode changes.

### Content (`06 0C 00 <seq> 03 01 00 01 00 00 <slot> 01`)

Sent after layout for Full/Dual so the lens leaves its "Loading" state. The app uses
`slot = 00` (`SLOT_CALENDAR`) only; this produces a stable empty panel rather than a real widget.

### Nudge (`22 05 00 <seq> 01`)

Sent to both stems after layout/content changes.

### Quick Note & Dashboard Widgets (`0x1E`) ✅

- **Incoming trigger:** dedicated `21 <b1> <state>` packets (`state=01` pressed, `00` released),
  parsed by `QuickNotePacket`. This is not an `F5` device event.
- **Outbound Dashboard Quick Note (`0x1E`, L → ACK → R → ACK via `sendDashboardQuickNote`):**
  Writes directly into the firmware's native right-hand Dashboard panel (which defaults to
  `"Greeting / No quick note yet"`), followed by a `22 05` display nudge. Used by the app's
  **Weather**, **News**, and **Stocks** Dashboard widgets (slot 1):

```
Set   : 1E <lenLo> <lenHi> <seq> 03 01 00 01 00 <slot> 01 <titleLen> <titleUTF8> <bodyLenLo> <bodyLenHi> <bodyUTF8>
Clear : 1E 10 00 <seq> 03 01 00 01 00 <slot> 00 01 00 01 00 00
ACK   : 1E <lenLo> <lenHi> <seq> 03 01 00 01 00 00
```

- Pinned byte-for-byte in `DashboardNewsServiceTest` against captured FW 1.6.6 frames
  (`1e 1c 00 32 … 08 "Greeting" 06 00 "Hello."` and `1e 10 00 29 … 03 00 …`).
- **Warning:** Do **not** send `0x15` (`displayBitmap`) on `OpenDashboard` while the firmware
  Dashboard is open — FW 1.6.6 trips its internal Even AI fallback and locks up the lens. Keep
  Dashboard widgets strictly on `0x1E` text slots.
- **Head-up tilt ownership:** Both `F5 02` (`HeadUp`) and `F5 1E` (`OpenDashboard`) belong to
  the Dashboard (`HEAD_UP_TILT`) and must not fire app shortcuts like Companion AI.

### Not implemented / not decoded

- `06 bd` widget raster / panel content: proprietary; not recovered.
- `06 0b`/other dashboard sub-frames: not implemented.
- Head-up `0x08` control (`08 06 00 00 03 <mode>`): **not implemented**.
- `0x26` "double-tap custom feature": **not implemented**. In this app `0x26` is display
  height/depth (and a separate mic-head-lift frame, below).
- `0x37` case/charging status request: **not implemented**; case telemetry arrives as `F5` events.

---

## 7. Notifications — `0x4B / 0x4C / 0x4F` ✅

### Send notification (`0x4B`, left stem)

```
4B 00 <chunkCount> <chunkIndex> <JSON chunk, max 180 bytes>
```

Each chunk is ACKed before the next with a 20 ms gap. JSON root:

```json
{"ncs_notification":{"msg_id":123,"action":0,"app_identifier":"…","title":"…",
"subtitle":"","message":"…","time_s":1700000000,"date":"2026-12-13 02:00:00",
"display_name":"G1 App"}}
```

### Clear notification (`0x4C`, left stem)

```
4C <msgId as big-endian uint32>
```

### Auto-display (`0x4F`)

```
4F <enabled 00|01> <timeoutSeconds 00..FF>
```

Sent to **both** stems by `setNotificationAutoDisplay`.

---

## 8. Device settings, queries and hardware controls

| Cmd | Side | Exact bytes | Response / notes |
|---|---|---|---|
| `0x03` Silent Mode | L, R | `03 0C 00` ON / `03 0A 00` OFF | 3-byte frame |
| `0x2B` Query Silent Mode | L, R | `2B` | `2B 69 <state>`; app returns null if no stem answers |
| `0x29` Get brightness | **R** | `29` | `29 65 <brightness 0..42> <auto 0|1>` |
| `0x01` Set brightness | **R** | `01 <brightness 0..42> <auto>` | |
| `0x32` Get head-up angle | **R** | `32` | `32 C9 <angle>` |
| `0x0B` Set head-up angle | **R** | `0B <angle 0..60> 01` | |
| `0x10` Calibrate head-up | **R** | `10 01` clear / `10 02` set | |
| `0x3B` Get display settings | **R** | `3B` | height/depth |
| `0x26` Set display height/depth | **R** | `26 08 00 <seq> 02 <preview> <height 0..8> <depth 1..9>` | |
| `0x26` Mic head-lift | **R** | `26 06 00 00 08 <01|00>` | 6-byte frame; enable/disable head-lift mic |
| `0x2C` Battery request | L, R | `2C` | **1 byte**; response `2C 66 <pct> …` |
| `0x4F` Notification auto-display | L, R | `4F <enabled> <timeout>` | |

### `0xF5` device events

| Sub | Meaning |
|---|---|
| `00` | Touchpad double-tap |
| `01` | Touchpad single-tap |
| `02` / `03` | Head-up / head-down |
| `04` / `05` | Touchpad triple-tap |
| `06` / `07` | Worn / not worn |
| `08` | Case lid open |
| `09` | Glasses-side charging (`payload 00/01`) |
| `0A` | Glasses battery percent |
| `0B` | Case lid closed-charging |
| `0E` | Case charging (`payload 00/01`) |
| `0F` | Case battery percent |
| `11` | BLE paired success |
| `12` | Right touchpad gesture |
| `17` / `18` | Left touchpad press-and-hold / released |
| `1E` / `1F` | Open / close dashboard |
| `20` | Translate/Transcribe double-tap |

---

## 9. Bitmap HUD — `0x15 / 0x16 / 0x20` ✅

Used for Thai/CJK/Arabic and other non-Latin text, and for the Navigate mini-map/overview.

```
First 0x15 : 15 <seq=00> 00 1C 00 00 <up to 194 bytes>
Next  0x15 : 15 <seq> <up to 194 bytes>
End        : 20 0D 0E
CRC        : 16 <CRC32 big-endian>
```

- First packet includes the 4-byte storage address `00 1C 00 00`; later packets do not.
- `0x15` sequence starts at 0 and increments.
- CRC is calculated over `00 1C 00 00` + the complete bitmap, **not** over the `0x15` headers.
- The app uploads both eyes in parallel, then sends the same CRC to both.
- After a bitmap, the firmware may drop the right-eye mic, so `displayBitmap()` re-asserts `0E 01`.

### Bitmap findings (FW 1.6.6, from video-frame experiments)

- **CRC reply:** each lens answers the CRC with `16 <crc4> <status>`; byte 5 is `C9` = accepted, `CA` = rejected.
  A lens shows the picture only after it answers `C9`. Sending the CRC and never checking the reply leaves
  one eye blank.
- **Mic must be off:** the right lens rejects every bitmap while the glasses' mic is on. Send mic off
  (`0E 00`) before the upload and re-assert `0E 01` afterwards.
- **Dense pictures:** mostly blank frames (text) are accepted on the first try at 10-30 ms per packet. Dense
  pictures were rejected on the first two uploads and accepted on the third, regardless of packet delay
  (10-30 ms), extra pauses at 4 KB boundaries, lighter outline-style images, or sending to one eye only.
  Re-sending only the CRC never helped; the whole upload (data, `20 0D 0E`, `16`) has to repeat.
- **Timing:** 10 ms per packet was rejected for dense frames. About 20 ms per packet plus repeat-until-`C9`
  gave both eyes in step, at roughly 10 s per picture, so full-motion video is not practical.
- **Leaving native modes:** `stopNativeMode()` tears down asynchronously; wait ~800 ms before the first
  bitmap or the first frame is wiped by a late `0x18` exit.

---

## 10. Verified behaviour notes (FW 1.6.6)

1. **Translate:** `0x0F` alone renders reliably; `0x0D` can require the matching top frame/seq.
   The app uses top text for Latin targets and bitmap mode for unsupported scripts.
2. **Transcribe:** always send the complete part 1 + part 2 pair per redraw; part 2 alone can
   misalign during live speech.
3. **Even AI:** the full Listening → Thinking → Display Init → `sub=03` stream sequence works on
   both eyes; the app drives it from the assistant pipeline.
4. **Glasses mic order:** `0E 01` must come **after** wake/init and the mode's start frame
   (`1C` for Translate, `52 01` for Transcribe), otherwise mic audio is dropped.
5. **Wake/session recovery:** after a Silent Mode toggle (`F5 04`), `0x39` can return `07` and
   `0x50` can return `02`; clear Silent Mode / Exit and retry until `39 → 00` and `50 → 01`.
6. **Left stem:** triple-tap emits `F5 04`; press-and-hold `F5 17` / release `F5 18`; double-tap
   is not emitted while idle.
7. **Live map priority:** send the ~11-packet mini-map before the ~90-packet overview so the street
   map appears immediately.
8. **Even AI streaming BLE pacing (`0x54`):** throttle consecutive `sub=03` (`streamEvenAIText`)
   writes to at least **350 ms** apart and finish on the active teleprompter roller rather than
   cancelling and re-sending `EvenAIDisplayInit` mid-response; faster back-to-back writes desync
   Left and Right eyes on long multi-line answers.
9. **Mode-entry `0xF5-00` echo:** when entering Even AI (`0x54`) from an idle or recently nudged
   dashboard state, the Right stem can emit `F5 00` ~40 ms after `EvenAIDisplayInit`. Ignore
   `F5 00` within 1.5 s of `startNative*Mode()` so it is not misread as `RIGHT_DOUBLE_TAP`
   (`CANCEL_ALL`).
10. **Post-connect dashboard burst (`0x04 / 0x06 / 0x22`):** never send the delayed dashboard
    layout/nudge burst after connect if a native mode (`Translate`, `Transcribe`, `AI`, `Navigate`)
    is already active, or it pulls the lens back into head-up-gated dashboard standby until the
    user looks up.
11. **Translate ONNX streaming:** wait until `TranslatedPhrase.isFinal == true` before sending
    `0x0F` to the lens; sending partial NLLB hypotheses marks the phrase as sent on the first token
    and drops the rest of the sentence.

---

## 11. Capture methodology and limits

1. **Best method:** drive the shipped app from `adb`, clear `logcat` before each tap, and diff its
   writes. This is how the dashboard layout and teleprompter page/window frames were recovered.
2. **Payload truncation:** the shipped app logs only ~28 bytes of each write (`ble_L`/`ble_R`), so
   large frames can only be inferred from their headers plus renderer/raster knowledge.
3. **`adb bugreport` + btsnoop:** did not yield useful host→controller writes on this device.
4. **One owner at a time:** if the official app holds the glasses, this app's writes are dropped (and
   vice versa). Force-stop the other app before capturing.
5. **Unknown dashboard raster:** the `06 bd` widget payload contains floats + a bitmap and remains
   unrecovered; this is why the app configures layout/content but not live dashboard widgets.

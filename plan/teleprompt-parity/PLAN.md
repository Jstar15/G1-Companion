# G1 Native Teleprompt Parity Plan (`teleprompt-parity`)

**Target repo:** `/home/jordan/workspace/G1-Companion`  
**Reference:** Live ADB + `ble_L`/`ble_R` captures from `com.even.g1` on Pixel 7 + Even Realities G1 FW `1.6.6` (2026-12-20).  
**Goal:** Replace `G1-Companion`'s custom `0x4E` teleprompter workaround with the **exact native G1 FW `1.6.6` Teleprompt BLE protocol (`0x09 / 0x24 / 0x25`)** and achieve **visual + behavioural parity** with the official Even Realities G1 Teleprompt UI across Files, Settings, Reader/Viewport, Width slider, Edit mode, Auto mode, Manual mode, and voice-following AI mode.

---

## 1. Verified FW `1.6.6` Native Teleprompt BLE Protocol (Captured Live 2026-12-20)

All multi-stem frames are sent **Left → ACK → Right → ACK** (`sendBothSequential`). `seq` is a wrapping uint8 shared across `0x09`, `0x24`, and `0x25`.

| Step | Side | Exact Frame | Observed ACK |
|---|---|---|---|
| Handshake | L, R then R | `39 05 00 <seq> 01` → `50 06 00 00 01 01` | `39 05 00 <seq> 01 00` / `50 06 00 00 01 01` |
| Init (`sub=0x01`) | L, R seq / chunk | `09 <len_u16_LE> <seq> 01 <tot_u16_LE> <idx_u16_LE> 01 <modeFlag> <progressPct> <UTF-8>` | `09 <len_u16_LE> <seq> 01 <tot> <idx> 00` (10 B) |
| Mic ON (AI mode) | R | `0E 01` | `0E C9 01 …` |
| Auto / AI Update (`sub=0x07`) | L, R seq / chunk | `09 <len_u16_LE> <seq> 07 <tot_u16_LE> <idx_u16_LE> <progressPct> 00 00 <UTF-8>` | `09 <len_u16_LE> <seq> 07 <tot> <idx> 00` (10 B) |
| Manual Update (`sub=0x03`) | L, R seq / chunk | `09 <len_u16_LE> <seq> 03 <tot_u16_LE> <idx_u16_LE> <progressPct> 00 00 <UTF-8>` | `09 <len_u16_LE> <seq> 03 <tot> <idx> 00` (10 B) |
| Pause (`0x24`) | L, R seq | `24 12 00 <seq> 06 01 00 00 00 00 00 00 00 00 03 00 00 00` | `24 12 00 <seq> 06 01` (6 B) |
| Resume (`0x24`) | L, R seq | `24 12 00 <seq> 06 00 00 00 00 00 00 00 00 00 04 00 00 00` | `24 12 00 <seq> 06 00` (6 B) |
| Heartbeat (`0x25`, every 2 s) | R | `25 06 00 <seq> 04 <seq>` | `25 06 00 <seq> 04 <seq>` (6 B) |
| Mic OFF (AI mode) | R | `0E 00` | `0E C9 00 …` |
| Exit (`sub=0x05`) | L, R seq | `09 06 00 <seq> 05 01` | `09 06 00 <seq> 05 01` (6 B) |

- `<modeFlag>` on `sub=0x01`: **`0x80` = Auto**, **`0x81` = Manual**, **`0x82` = AI**.
- Width slider narrows the column symmetrically by wrapping at fewer chars/line and prepending leading ASCII spaces (`0x20`) to center each line on the 576 px lens.

---

## 2. Implementation Tasks

### Phase 1 — Protocol, Transport & DisplayManager Integration
- **T1.1 (`docs/G1_BLE_PROTOCOL_MAP.md`):** Document the verified FW `1.6.6` `0x09 / 0x24 / 0x25` Teleprompt protocol with captured frames.
- **T1.2 (`protocol.kt` + `TeleprompterPacketTest.kt`):** Add `TeleprompterModeWire`, `TeleprompterInitChunkPacket`, `TeleprompterUpdateChunkPacket` (`0x07` Auto/AI, `0x03` Manual), `TeleprompterPausePacket` (`0x24`), `TeleprompterNativeExitPacket` (`09 06 00 <seq> 05 01`), `TeleprompterChunker`, and `0x09`/`0x24`/`0x25` incoming ACK routing. Pin every captured frame byte-for-byte in unit tests.
- **T1.3 (`G1.kt`, `G1Repository.kt`, `G1DisplayManager.kt`):** Add `DisplayMode.NATIVE_TELEPROMPT`, sequential `startNativeTeleprompt` / `updateNativeTeleprompt` / `setTelepromptPaused` / `sendTelepromptHeartbeat` / `stopNativeTeleprompt`, and 2-second `0x25 04` Right-stem heartbeat loop.

### Phase 2 — Data, Layout, Width Centering & AI Voice Matcher
- **T2.1 (`TelepromptScripts.kt`, `TelepromptSettings.kt`):** Persist `createdAtMillis`, `lastLineIndex`, `widthFraction`, `autoResumeToLastPosition`, and `sortBy` (`LAST_MODIFIED` / `CREATED_TIME`).
- **T2.2 (`TelepromptLayout` + `TelepromptVoiceMatcher` + unit tests):** Implement centered width-padded window formatter (`0x20` leading spaces matching official captures) and pure sliding-window voice-following matcher for **AI mode**.

### Phase 3 — Official Even Realities UI Parity
- **T3.1 (`G1TelepromptScreen.kt`):** Exact Files list + `...` top dropdown sheet (`Auto-Resume to Last Position` switch, `Multiple Selection` batch delete mode, `Sort: Last Modified / Created Time` with yellow checkmark) + `New` / `Import` bottom bar.
- **T3.2 (`G1TelepromptEditorScreen.kt`):** Split Reader/Preview mode (matching `04_script_view.png`, `06_running_auto.png`, `09_paused.png`, `10_width_mid.png`, `11_running_manual.png`, `12_running_ai.png`) with:
  - 5-line active lens highlight band (bright active lines, dimmed surrounding lines)
  - Live `|↔|` width slider (`icon_teleprompt_width`) narrowing & centering text in real time
  - `Continue from Last View` link when saved position exists
  - Idle bar: `Settings` + `Start`; Auto/AI running bar: `Pause`/`Play` + `End`; Manual running bar: full-width `End`
  - Tap text → **Edit Mode** (`13_edit_mode.png`) with Undo / Redo / `Done`, editable title + dashed divider + full-height editor
- **T3.3 (`G1TelepromptSettingsScreen.kt`):** Official bottom-sheet layout (`Scrolling Text` AI/Manual/Auto + subtitle, `Speed` turtle-to-rabbit slider + `Reading Speed` + `H:MM:SS` estimate in Auto mode, `Countdown` 0s/5s/10s, `Loop` Off/On, `Confirm`).
- **T3.4 (`G1TelepromptRoute.kt` + `G1App.kt`):** Wire full native `0x09`/`0x24`/`0x25` controller (zero `0x4E` hacks!), Manual swipe & G1 TouchBar tap scrolling, Auto timed scrolling with native `0x24` Pause/Resume, AI voice-following scrolling, position auto-save/resume, and dashboard restore on Exit.

### Phase 4 — Build, Test & Live Device Verification
- **T4.1:** Run unit tests (`TeleprompterPacketTest`, `TelepromptLayoutTest`, `TelepromptTextTest`, `TelepromptVoiceMatcherTest`, `core.*`).
- **T4.2:** Force-stop `com.even.g1`, build & install `G1-Companion` debug APK on Pixel 7, verify UI screenshots side-by-side against captured reference shots, and verify live `0x09`/`0x24`/`0x25` TX+ACKs on the connected G1 glasses!

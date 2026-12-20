# G1 Native Teleprompt Parity — Checklist

- [x] **CAPTURE** Drive official `com.even.g1` via ADB and capture UI screenshots (`01`–`13`) + full `ble_L`/`ble_R` hex traces for Auto (`0x80`/`0x07`), Manual (`0x81`/`0x03`), AI (`0x82`/`0x0E`), Pause/Resume (`0x24`), Heartbeat (`0x25`), Width centering (`0x20`), and Exit (`09 06 00 <seq> 05 01`).
- [x] **T1.1** Update `docs/G1_BLE_PROTOCOL_MAP.md` Section 4 with verified FW `1.6.6` Teleprompt protocol.
- [x] **T1.2** Implement `0x09` (sub `0x01`/`0x03`/`0x05`/`0x07`), `0x24` (Pause/Resume), `0x25` (Heartbeat), `TeleprompterChunker`, and ACK decoders in `protocol.kt` + pin all captured frames in `TeleprompterPacketTest.kt`.
- [x] **T1.3** Wire sequential native Teleprompt methods in `G1.kt`, `G1Repository.kt`, and `G1DisplayManager.kt` (`DisplayMode.NATIVE_TELEPROMPT` + 2 s `0x25` heartbeat).
- [x] **T2.1** Extend `TelepromptScript` (`createdAtMillis`, `lastLineIndex`) and `TelepromptSettings` (`widthFraction`, `autoResumeToLastPosition`, `sortBy`).
- [x] **T2.2** Add optical width-centering formatter (`TelepromptLayout`) and AI voice-following matcher (`TelepromptVoiceMatcher`) + unit tests.
- [x] **T3.1** Upgrade `G1TelepromptScreen.kt` (Files list + `...` dropdown sheet with Auto-Resume, Multiple Selection, Sort).
- [x] **T3.2** Upgrade `G1TelepromptEditorScreen.kt` (Reader with 5-line lens band, `|↔|` width slider, `Continue from Last View`, mode-accurate Pause/Play/End controls, and Edit Mode with Undo/Redo/Done).
- [x] **T3.3** Upgrade `G1TelepromptSettingsScreen.kt` (official bottom-sheet style with turtle/rabbit Speed slider, mode descriptions, `H:MM:SS` estimate, Countdown, Loop, Confirm).
- [x] **T3.4** Rewire `G1TelepromptRoute.kt` + `G1App.kt` to use 100% native `0x09`/`0x24`/`0x25` protocol across Auto, Manual (swipe + TouchBar), and AI (live speech-following) modes.
- [x] **T4.1** Run unit tests (0 failures, 0 errors).
- [x] **T4.2** Install on Pixel 7, verify UI screenshots against official captures, and verify live G1 BLE TX+ACKs (`WAKE_SYNC L=0x00 R=0x00`, `SESSION_INIT status=0x01`, `TELEPROMPTER_PAGE L=true R=true`, `TELEPROMPTER_WINDOW L=true R=true`, `TELEPROMPTER_MANUAL_UPDATE L=true R=true`, `TELEPROMPTER_PAUSE L=true R=true`, `TELEPROMPTER_TICK R=true`, `TELEPROMPTER_EXIT L=true R=true`, and clean Dashboard restore).

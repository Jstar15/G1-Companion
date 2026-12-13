# G1 Core Architecture & Protocol Reference

This document explains the low-level hardware integration, audio DSP pipeline, and BLE architecture for the **Even Realities G1** companion app (FW `1.6.6`).

For full byte-level packet tables and sniffed ACKs, see [`G1_BLE_PROTOCOL_MAP.md`](./G1_BLE_PROTOCOL_MAP.md).

## 1. Core BLE Package: `com.jstar.g1companion.core`

The core package acts as a hardware abstraction layer (HAL) for the G1 glasses, converting high-level UI/session operations into flow-controlled Bluetooth LE (BLE) packets.

| Class | Responsibility |
| :--- | :--- |
| `G1` | **The Coordinator.** Manages Left & Right stems, closed-loop `wakeAndInitSession()` (`0x39` + Silent Mode `03 0A 00` recovery + `0x50`), native FW `1.6.6` modes (Translate `0x0F`/`0x0D`, Transcribe `0x52`/`0x53`, Even AI `0x56`/`0x54`/`0x55`, Navigate `0x0A`), and parallel `0x15` BMP streaming. |
| `G1Device` | **The Stem Controller.** Manages per-stem GATT state, battery/status queries, `[L]`/`[R]` `0xF5` hardware events, and serialized request/response ACKs with clean timeout recovery. |
| `G1BLEManager` | **The BLE Driver.** Handles scanning, dual-stem GATT connection, MTU negotiation (251 bytes), and high-priority connection parameters. |
| `G1DisplayManager` | **The HUD Orchestrator.** Owns active native mode lifecycle, heartbeats, unified HUD text width (`18–50 chars/line`), `TranslateHudBuffer` (top-aligned 3-line pane with ghost-line padding), and automatic 1-bit BMP fallback for non-Latin scripts (e.g. Thai). |
| `Protocol` | **The Binary Definitions.** Immutable packet builders for FW `1.6.6` commands, `0xF5` events, and Nordic UART UUIDs. |

## 2. Bluetooth LE Interface

G1 uses the Nordic UART Service (NUS) over BLE on both Left and Right stems:

- **Service UUID:** `6E400001-B5A3-F393-E0A9-E50E24DCCA9E`
- **Write Characteristic:** `6E400002-B5A3-F393-E0A9-E50E24DCCA9E`
- **Read/Notify Characteristic:** `6E400003-B5A3-F393-E0A9-E50E24DCCA9E`
- **MTU:** Requested at **251 bytes** for low-latency text, 1-bit BMP, and mic audio frames.

## 3. Flow Control & Hardware Nuances (FW `1.6.6`)

- **Strict Sequential Flow for Text & Control (`L → ACK → R → ACK`):** All text and state-machine commands (`0x0F`, `0x52`, `0x54`, `0x0A`, `0x39`) send Left, await matching ACK, then send Right and await ACK. Never blast L & R simultaneously on text/control streams.
- **Parallel Dual-Eye Flow for Bulk Bitmaps (`awaitAll`):** 1-bit monochrome BMPs (`0x15` for Thai/non-Latin HUD, `0x0A sub=0x02/0x03` for Navigate maps) transmit to Left and Right in parallel (~2× faster, visually synchronized).
- **Closed-Loop Wake & Silent Mode Recovery (`wakeAndInitSession()`):** Before starting Translate, Transcribe, Teleprompt, or Navigate, `G1` polls `WAKE_SYNC` (`0x39`), clears Silent Mode (`03 0A 00`) or exits busy modes (`0x18`) if `bytes[5] != 0x00`, and verifies `SESSION_INIT` (`0x50` → `0x01`).
- **Right-Stem Microphone Ordering (`0x0E 01`):** High-quality `0xF1` audio streams from the **Right** stem only. `0x0E 01` must be sent **after** mode init completes.
- **Hardware Stem Events (`0xF5`):** `0x04` = Left triple-tap (Silent Mode toggle), `0x17` = Left press & hold (Left only), `0x18` = Left press & hold released (default AI Assistant shortcut trigger), `0x02`/`0x03` = wear/head-up tilt.

## 4. Audio DSP & On-Device Neural Pipeline

Incoming audio from **G1 Glasses mic**, **Phone mic**, or **Bluetooth mic** flows through a unified real-time DSP + neural analysis chain:

1. **Pre-Processing DSP:** High-Pass Filter (HPF), **DeepFilterNet** (adjustable strength), **RNNoise** (480-sample / 960-byte frames via JNI), and speech-gated **Auto-Gain Control (AGC) + soft-knee limiter**.
2. **Auto-Adaptive Audio (YAMNet):** `RawAudioSideTap` feeds raw PCM into on-device **YAMNet** to classify environment (Clear Speech, Music/Café, Outdoor) and automatically tune filter strengths.
3. **On-Device Speaker Change Detection (`SpeakerChangeDetector`):** Runs asynchronously off `RawAudioSideTap` using bundled **3D-Speaker CAM++ INT8** (`speaker_campplus_int8.onnx`, 80-bin Log-Mel Fbank → 512-D speaker embeddings) + 4-slot LRU `SpeakerChangeTracker` to detect new speakers without slowing down ASR.
4. **Android 13+ Native Speech Routing:** Streams processed DSP audio directly into Android's `SpeechRecognizer` via `EXTRA_AUDIO_SOURCE`.

---
*Updated: 2026-12-06 (FW 1.6.6 / v1.4)*

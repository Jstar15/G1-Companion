# G1 Core Architecture & Protocol Reference

This document explains the low-level hardware integration and communication protocol for the G1 glasses.

## 1. Package Overview: `com.example.fahrplan.core`

The core package acts as a hardware abstraction layer (HAL) for the G1 glasses, converting high-level commands into Bluetooth LE (BLE) packets.

| Class | Responsibility |
| :--- | :--- |
| `G1` | **The Coordinator.** Orchestrates the connection and synchronization of both the Left and Right stems. |
| `G1Device` | **The Stem Controller.** Manages the state, battery checks, and request/response queue for a single physical stem. |
| `G1BLEManager` | **The BLE Driver.** Handles low-level GATT connection, MTU requests (251 bytes), and high-priority connection modes. |
| `Protocol` | **The Binary Definition.** Defines the packet structure, command bytes, and UUIDs used for UART communication. |

## 2. Bluetooth LE Interface

G1 uses a standard UART-over-BLE profile.

- **Service UUID:** `6E400001-B5A3-F393-E0A9-E50E24DCCA9E`
- **Write Characteristic:** `6E400002-...`
- **Read/Notify Characteristic:** `6E400003-...`
- **MTU:** Requested at **251 bytes** to allow for high-bandwidth audio and multi-line text transmission.

## 3. Communication Protocol

### Outgoing Packets (Phone → Glasses)
Packets are sent as raw byte arrays. Most commands start with a specific header byte.

| Command | Hex Header | Mode / Data |
| :--- | :--- | :--- |
| **Send Text** | `0x4E` | `0x71` for standard display, `0x31` for AI/Native mode. Followed by text bytes. |
| **Microphone** | `0x0E` | Controls hardware mic state (0x01 on / 0x00 off). |
| **Battery** | `0x2C` | Triggers a battery level response. |
| **Exit** | `0x18` | Returns glasses to the home screen and clears memory. |

### Incoming Packets (Glasses → Phone)

| Event | Hex Header | Data Structure |
| :--- | :--- | :--- |
| **Audio Data** | `0xF1` | Byte 1: Sequence ID. Bytes 2+: **16-bit 24kHz Mono PCM** data. |
| **TouchBar** | `0x21` | Byte 2: State (`0x01` pressed, `0x00` released). Exposed as `quickNoteEvents`. |
| **Battery** | `0x2C 0x66` | Byte 2: Battery percentage (0-100). |

## 4. Audio Processing & RNNoise

To ensure high-quality transcription in noisy environments, the app integrates the **RNNoise** C library via JNI.

- **Implementation:** `RNNoiseHelper.kt` handles the conversion between 16-bit PCM bytes and the float arrays required by the C++ engine.
- **Constraints:** RNNoise operates strictly on frames of **480 samples** (960 bytes for 16-bit audio).
- **Process:** 
    1. Incoming 24kHz PCM data from the glasses is buffered.
    2. Data is converted to Float segments.
    3. The C++ `rnnoise` function processes the audio in-place to remove background noise.
    4. Cleaned Floats are converted back to PCM bytes for the Whisper service.
- **Toggle:** Noise reduction can be toggled in the UI via `LiveTranscriptionManager.rnNoiseEnabled`.

## 5. Hardware Nuances

- **Dual-Stem Logic:** The G1 glasses are effectively two separate BLE devices. The `G1` class ensures that commands like `displayTextPage` are sent to **both** stems simultaneously via Kotlin `awaitAll` to keep the OLED displays in sync.
- **Microphone:** High-quality 24kHz audio is only streamed from the **Right** stem.
- **Stability Gap:** The glasses require a small "recovery gap" (~50-100ms) between high-speed packet transmissions to prevent BLE buffer overruns.
- **Auto-Connect:** The `G1BLEManager` uses `useAutoConnect(true)` to maintain connection stability if the user temporarily moves out of range.

---
*Created on: 2026-08-22*

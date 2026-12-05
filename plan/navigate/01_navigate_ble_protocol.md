# Task 01: Native G1 Navigate BLE Protocol (`0x0A`)

## Goal
Implement the verified FW `1.6.6` Even Realities G1 Navigate BLE packet encoders and high-level `G1.kt` transport methods from `G1_BLE_PROTOCOL_MAP.md` §5.

## Protocol Specification (`G1_BLE_PROTOCOL_MAP.md` §5)
All Navigate packets use command byte `0x0A` with standard `0x0A <len_u16_LE> <seq> <subCmd> ...`:
1. **Start Navigate (`sub=0x00`, L → ACK → R → ACK):**
   `0a 06 00 <seq> 00 01`
2. **Turn Info (`sub=0x01`, L → ACK → R → ACK):**
   `0a <len_u16_LE> <seq> 01 <turnIcon_u8> <dist_u16_LE> <unit_u16_LE> <eta>\0<remaining>\0<street>`
   - Turn icon codes (mapped enum `G1TurnIcon`): Straight (`0x01`), Slight Right (`0x02`), Turn Right (`0x03`), Sharp Right (`0x04`), U-Turn (`0x05`), Sharp Left (`0x06`), Turn Left (`0x07`), Slight Left (`0x08`), Roundabout (`0x09`), Arrive (`0x0A`).
   - Unit codes: Meters (`0x0001`), Kilometers (`0x0002`), Feet (`0x0003`), Miles (`0x0004`).
3. **Mini-Map Chunk (`sub=0x02`, L & R parallel):**
   `0a <len_u16_LE> <seq> 02 <totalChunks_u16_LE> <chunkIdx_u16_LE> <bitmapSlice>`
   - Splits raw 1-bit mini-map payload into <=190-byte chunks (typically 11 packets = ~2KB, ~400ms).
4. **Heartbeat (`sub=0x04`, Right stem only, every 1.0s):**
   `0a 06 00 <seq> 04 <hbSeq>`
5. **Exit Navigate (`sub=0x05`, L → ACK → R → ACK):**
   `0a 06 00 <seq> 05 01`

## Target Files
- `app/src/main/java/com/example/fahrplan/core/protocol.kt`
  - Add `OutgoingPacketType.NAV_CTRL`, `NAV_TURN`, `NAV_MAP`, `NAV_HEARTBEAT` (mapped to `0x0A`).
  - Add `G1TurnIcon`, `G1DistanceUnit`, `NavigateStartPacket`, `NavigateTurnInfoPacket`, `NavigateMiniMapChunkPacket`, `NavigateHeartbeatPacket`, `NavigateExitPacket`.
- `app/src/main/java/com/example/fahrplan/core/G1.kt`
  - Add `navSeq` & `navHbSeq` counters.
  - Add `startNativeNavigate()`, `updateNavigateTurnInfo(...)`, `sendNavigateMiniMap(payload: ByteArray)`, `sendNavigateHeartbeat()`, `stopNativeNavigate()`.

## Unit Tests
- `app/src/test/java/com/example/fahrplan/core/NavigateProtocolTest.kt`
  - Verify exact byte encoding, little-endian length headers, null-delimited UTF-8 strings (`eta\0remaining\0street`), chunk index math, and heartbeat/exit packets.

## Verification Command
```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"; $proj = "C:\Users\Jordan\Desktop\g1_glasses\android\g1-android"; Push-Location $proj; & "$env:JAVA_HOME\bin\java.exe" -classpath "$proj\gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain :app:testDebugUnitTest --tests "com.example.fahrplan.core.NavigateProtocolTest" --no-daemon; $ec = $LASTEXITCODE; Pop-Location; exit $ec
```

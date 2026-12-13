# Hardening v2.3 — Backlog / Deferred Items

Anything discovered but **not** fixed in the current atomic commit lives here: bugs, refactor
opportunities, risky/ambiguous changes, and items that require manual human input (keystore,
`applicationId` rename, physical G1 glasses / Pixel 7 hardware).

Format per entry:

```
## [B-n] <short title>
- **Discovered during:** T<x.y>
- **Severity:** critical / high / medium / low
- **Files:** path:line
- **Why deferred:** unsure / needs hardware / needs sign-off / out of scope for atomic task
- **Options:** ...
```

---

## [B-1] SentencePiece encode appends to a pre-filled 1024-element vector
- **Discovered during:** T1.2
- **Severity:** high (local NLLB translation input)
- **Files:** `app/src/main/cpp/sentencepiece/src/SentencePieceProcessorInterface.cpp` (`encodeNative`), `app/src/main/java/com/example/fahrplan/translator/Tokenizer.kt`
- **Detail:** `SentencePieceProcessor::Encode(input, std::vector<int>*)` **appends**; it does not clear. `encodeNative` passes `std::vector<int> ids(1024, 0)`, so every encode returns 1024 zeros followed by the real token ids, and `Tokenizer.tokenize()` then adds 1 and remaps `1 -> 3`. The local NLLB encoder is therefore fed ~1024 bogus BOS-like tokens before the sentence.
- **Why deferred:** Removing the prefix changes the token stream that the local NLLB path feeds to the model. It needs a device A/B (translate a fixed sentence with both builds and compare output) before shipping; T1.2 was a pure safety change.
- **Options:** (a) `std::vector<int> ids; ids.reserve(...)` — one-line fix, needs the A/B above. (b) Leave it and disable local NLLB if the output is confirmed unusable.

## [B-2] `CacheContainerNative.cpp` has no Java counterpart (dead native code)
- **Discovered during:** T1.3
- **Severity:** low
- **Files:** `app/src/main/cpp/sentencepiece/src/CacheContainerNative.cpp`
- **Detail:** The JNI symbols target `com.example.fahrplan.translator.CacheContainerNative`, which does not exist in `app/src/main/java`. The file is compiled into `liblc3.so` but can never be called. It was hardened in T1.3 as instructed, but deleting it would remove ~200 lines of unreachable code.
- **Why deferred:** Deleting compiled native code was out of scope for T1.3 (hardening) and the file is referenced by `CMakeLists.txt`.
- **Options:** Delete the file and its `CMakeLists.txt` entry, or keep it if a future NLLB cache path needs it.

## [B-3] `NavigateTurnInfoPacket` distance-unit byte is hand-written
- **Discovered during:** T3.2
- **Severity:** medium
- **Files:** `app/src/main/java/com/example/fahrplan/core/protocol.kt:1076-1110`
- **Detail:** The frame writes a literal `0x0A` at byte 8 and `0x00` at byte 9. `G1DistanceUnit` carries a `code` (`METERS 0x0001`, `KILOMETERS 0x0002`, `FEET 0x0003`, `MILES 0x0004`) that is never used. The plan asked for `distanceUnit.code`, but the wire layout is not documented anywhere in the repo and guessing would change what the lens renders.
- **Why deferred:** needs hardware + a protocol capture (the current literal works on FW 1.6.6 for all units, so the field may not be the unit at all).
- **Options:** (a) Capture a ride with Google Maps with km and mi cues and diff the bytes. (b) Leave as-is.

## [B-4] `DashboardSettingsPacket` reuses `OutgoingPacketType.SET_DISPLAY_SETTINGS`
- **Discovered during:** T3.2
- **Severity:** low/medium
- **Files:** `app/src/main/java/com/example/fahrplan/core/protocol.kt:1185+`
- **Detail:** The dashboard settings packet is typed as `SET_DISPLAY_SETTINGS` (0x26), so its response is matched against a pending display-height request. There is no dedicated `DASHBOARD_SETTINGS` enum value.
- **Why deferred:** adding the value also needs an `IncomingPacketType` mapping and a response parser; without hardware to confirm the response opcode this would create an unmatched-response path.
- **Options:** (a) Add `DASHBOARD_SETTINGS` + a response type once a capture exists. (b) Leave the shared type (responses are fire-and-forget today).

## [B-5] Not every BLE TX path goes through `bleTxMutex`
- **Discovered during:** T3.3
- **Severity:** medium
- **Files:** `app/src/main/java/com/example/fahrplan/core/G1.kt`
- **Detail:** `sendBothSequential`/`sendRightAck`/`displayBitmap`/the teleprompter/navigate chunk paths take `bleTxMutex`, but ~15 one-shot helpers (`stopDisplaying`, `setSilentMode`, `setMicrophoneHeadLift`, dashboard sends, teleprompter page/tick, …) send directly. Wrapping them is *not* a mechanical change: `kotlinx.coroutines.sync.Mutex` is not reentrant, and several of these helpers are called from inside parts of `wakeAndInitSession`/`startNativeTeleprompt` that already hold it, so a blanket wrap would deadlock on hardware.
- **Why deferred:** no G1 glasses are connected, so a deadlock or dropped-packet regression could not be detected. `sendBothParallel` was extracted, which makes a later, careful pass much smaller.
- **Options:** (a) Wrap only the leaf helpers that are provably never called under the lock (audit each call site; needs hardware for G4). (b) Replace the Mutex with a reentrant lock/actor-based TX queue.

## [B-6] "`startNativeEvenAI` timeout `-1`" — no such timeout exists
- **Discovered during:** T3.3
- **Severity:** low
- **Files:** `app/src/main/java/com/example/fahrplan/core/G1.kt:726`
- **Detail:** The plan asks to fix a `-1` timeout default in `startNativeEvenAI`; the current code uses explicit `400L`/`250L` timeouts and no `-1` appears anywhere under `core/`. Either the item was already fixed before `fd8ce5f` or it referred to a different symbol.
- **Why deferred:** nothing to change without guessing at intent.
- **Options:** Confirm with the reviewer whether this referred to `wakeAndInitSession`'s `initTimeoutMs` or an older revision.

## [B-7] Hardware verification deferred (G3/G4/G5)
- **Discovered during:** T3.x (and applies to Phase 1–3 changes)
- **Severity:** high (merge gate, not a code defect)
- **Files:** `HANDOFF_FOR_REVIEW.md` → "Hardware Tests Needed Before Merge"
- **Detail:** A Pixel 7 is connected (Audio Lab baselines were run), but **no Even Realities G1 glasses are paired**. Every Phase 3 change (Silent Mode, reconnect, mode switching, FGS microphone type) is therefore source-verified only.
- **Why deferred:** needs the physical G1 pair.
- **Options:** Run the G4 matrix from `HANDOFF_FOR_REVIEW.md` before merging to `main`.

## [B-8] Phase 5–7 status (tracked in `CHECKLIST.md`)
- **Discovered during:** Phase 3 close-out
- **Detail:** See the per-task rows; anything marked `[?] BACKLOG` there has its reason in this file.

# Fix Audio Source Toggle for Live Translation and Voice Notes

The audio source toggle (Phone vs. Glasses) and the Noise Reduction toggle are currently ineffective because the selected settings are not being propagated from the ViewModels to their respective Managers (`LiveTranscriptionManager` and `MicLoopbackManager`).

## User Review Required

> [!IMPORTANT]
> The toggles in the UI for switching between Phone and Glasses mic were being ignored because the managers were always defaulting to `AudioSource.PHONE`. This fix ensures the managers are updated with the correct source before starting audio operations.

## Proposed Changes

### ViewModels

#### [MODIFY] [LiveTranslationViewModel.kt](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/java/com/example/fahrplan/viewmodel/LiveTranslationViewModel.kt)
- Update `startLiveTranscription()` to set `liveTranscriptionManager.activeSource` and `liveTranscriptionManager.rnNoiseEnabled` based on current settings.

#### [MODIFY] [VoiceNotesViewModel.kt](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/java/com/example/fahrplan/viewmodel/VoiceNotesViewModel.kt)
- Update `startMicRecording()` to set `micLoopbackManager.activeSource` and `micLoopbackManager.rnNoiseEnabled` based on current settings.

## Verification Plan

### Automated Tests
- N/A (UI and hardware interaction)

### Manual Verification
1. Open **Live Translation** screen.
2. Toggle **Mic Source** to "G1 Glasses".
3. Start translation and verify it uses the glasses microphone (should see amplitude responding to glasses, not phone).
4. Toggle **AI Noise Reduction** and verify it affects the audio quality/processing.
5. Repeat for **Voice Notes** screen.

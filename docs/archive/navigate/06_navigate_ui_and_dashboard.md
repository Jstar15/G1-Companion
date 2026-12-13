# Task 06: Navigate Screen, ViewModel, Dashboard Tile & Hardware Verification

## Goal
Build the user-facing **Navigate** screen, wire it to the Home Dashboard, and verify live end-to-end on the Pixel 7 + Even Realities G1 glasses with real Google Maps navigation.

## Design
1. **`NavigateViewModel.kt`:**
   - Exposes `isNavigating`, `isConnected`, `hasNotificationAccess`, `currentCue`, `miniMapPreview`, `roadCount`, `autoStartOnGoogleMaps`, `statusText`.
   - Supports **Start / Stop Navigate** plus **Open Google Maps** shortcut button.
   - Optional **Auto-Mirror Google Maps** mode: when glasses are connected and Google Maps starts navigating, automatically starts G1 Navigate HUD and exits cleanly when Google Maps finishes.
2. **`NavigateScreen.kt`:**
   - Permission checklist cards (1-tap **Grant Notification Access** if not enabled, 1-tap **Location Permission** check).
   - Live G1 HUD preview card showing the current turn arrow, distance, street name, ETA, and the real-time 1-bit heading-up mini-map bitmap side-by-side.
   - **Open Google Maps** button + **Start / Stop G1 Mirror** toggle + **Test Demo Turn** button (lets user verify `0x0A` turn card + mini-map on the glasses right from their desk without walking outside!).
3. **Navigation & Home Dashboard (`HomeScreen.kt`, `G1App.kt`, `MainActivity.kt`):**
   - Add **Navigate** tile to `HomeScreen.kt` (icon `Icons.Default.Navigation`, subtitle `"Google Maps + Map"`).
   - Register `Screen.Navigate` in `G1App.kt` and `NavigateViewModel` in `MainActivity.kt`.

## Target Files
- `app/src/main/java/com/example/fahrplan/viewmodel/NavigateViewModel.kt`
- `app/src/main/java/com/example/fahrplan/ui/screens/NavigateScreen.kt`
- `app/src/main/java/com/example/fahrplan/ui/screens/HomeScreen.kt`
- `app/src/main/java/com/example/fahrplan/ui/navigation/G1App.kt`
- `app/src/main/java/com/example/fahrplan/MainActivity.kt`

## Verification & Hardware Gate
1. Run targeted unit tests (`NavigateProtocolTest`, `GoogleMapsNotificationParserTest`, `OsmRoadFetcherTest`, `MiniMapRendererTest`, `NavigateControllerTest`, `G1DisplayManagerTest`) — 0 failures.
2. Install debug APK on Pixel 7 (`:app:installDebug`).
3. Verify on live G1 glasses:
   - Tap **Test Demo Turn** → confirm `0x0A` turn card + mini-map renders on both lenses.
   - Start a real Google Maps walking/driving route → confirm live turn updates + heading-up mini-map stream to glasses and exit cleanly when stopped.

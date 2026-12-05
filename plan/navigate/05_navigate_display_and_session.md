# Task 05: Navigate Display Mode & Live Session Controller

## Goal
Wire `DisplayMode.NATIVE_NAVIGATE` into `G1DisplayManager.kt` and build `NavigateController.kt` to orchestrate Google Maps notifications, GPS + compass heading, OSM road fetching, and G1 HUD streaming cleanly.

## Design
1. **`G1DisplayManager.kt` (`DisplayMode.NATIVE_NAVIGATE`):**
   - `startNativeNavigateMode()`: cancels prior jobs, sets `DisplayMode.NATIVE_NAVIGATE`, calls `g1.startNativeNavigate()`, and starts the **1.0-second Right-stem heartbeat** (`g1.sendNavigateHeartbeat()`).
   - `updateNavigateTurn(cue: NavigationCue)`: conflated/deduped dispatch to `g1.updateNavigateTurnInfo(...)` (or `0x15` bitmap fallback if `isUnsupportedScript(cue.streetName)`).
   - `updateNavigateMiniMap(miniMapBytes: ByteArray)`: conflated dispatch throttled to >=1.5s to `g1.sendNavigateMiniMap(miniMapBytes)`.
   - `stopNativeMode()`: handles `DisplayMode.NATIVE_NAVIGATE` by calling `g1.stopNativeNavigate()`.
2. **`NavigateController.kt`:**
   - Observes `GoogleMapsNavBus.currentCue`.
   - Subscribes to Android `LocationManager` (`GPS_PROVIDER` + `NETWORK_PROVIDER`, 1s / 2m updates) and `SensorManager` (`TYPE_ROTATION_VECTOR` azimuth fallback when speed < 1.2 m/s, GPS bearing when moving).
   - Calls `OsmRoadFetcher.getRoadsAround(location)` on `Dispatchers.IO`.
   - Renders heading-up mini-map via `MiniMapRenderer` (both `previewBitmap: StateFlow<Bitmap?>` for UI and packed 1-bit bytes for G1).
   - Clean start/stop lifecycle with zero memory/sensor leaks.

## Target Files
- `app/src/main/java/com/example/fahrplan/core/G1DisplayManager.kt`
- `app/src/main/java/com/example/fahrplan/navigate/NavigateController.kt`

## Unit Tests
- `app/src/test/java/com/example/fahrplan/navigate/NavigateControllerTest.kt`
  - Test heading source selection (compass when stationary vs GPS bearing when moving) and cue deduplication/throttling logic.

## Verification Command
```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"; $proj = "C:\Users\Jordan\Desktop\g1_glasses\android\g1-android"; Push-Location $proj; & "$env:JAVA_HOME\bin\java.exe" -classpath "$proj\gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain :app:testDebugUnitTest --tests "com.example.fahrplan.navigate.NavigateControllerTest" --tests "com.example.fahrplan.core.G1DisplayManagerTest" --no-daemon; $ec = $LASTEXITCODE; Pop-Location; exit $ec
```

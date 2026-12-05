# Task 04: Heading-Up 1-Bit Mini-Map Bitmap Renderer

## Goal
Render a crisp, high-contrast heading-up 1-bit monochrome mini-map from `LocalRoadSnapshot` + live GPS position + compass/GPS heading + active `NavigationCue`, ready for both the phone UI preview and G1 glasses BLE streaming (`0x0A sub=0x02` or `0x15` fallback).

## Design
1. **Pure Projection & Rotation Math (`MiniMapProjection` inside `MiniMapRenderer.kt`):**
   - Converts `(lat, lon)` relative to `userLocation` into local East/North meters (`dx`, `dy`).
   - Rotates by `-headingDegrees` so **straight ahead is always UP** on the glasses.
   - Maps meters within `viewRadiusMeters` (default `140m` walking, `260m` driving) to pixel coordinates `(px, py)` with user anchor at `(width / 2, height * 0.70)` (more forward look-ahead!).
2. **1-Bit Monochrome Rendering (`MiniMapRenderer.kt`):**
   - Renders road polylines with road-class stroke weights (major roads thicker, residential/footways thinner).
   - Highlights any road whose name matches `cue?.streetName` with bold double-width/dashed contrast.
   - Draws a crisp upward navigation chevron at the user position anchor.
   - Packs pixels into:
     - Android `Bitmap` (for instant live preview on `NavigateScreen`).
     - Packed 1-bit monochrome byte buffer (`pack1BitMonochrome`) suitable for G1 `0x0A sub=0x02` mini-map transfer (136×136 = 2,312 bytes = ~12 BLE packets, ~400ms!).

## Target Files
- `app/src/main/java/com/example/fahrplan/navigate/MiniMapRenderer.kt`

## Unit Tests
- `app/src/test/java/com/example/fahrplan/navigate/MiniMapRendererTest.kt`
  - Test North/East meter projection and heading-up rotation (0°, 90°, 180°, 270°).
  - Verify user center maps to `(width / 2, height * 0.70)` and a point 70m directly ahead maps directly above the user anchor regardless of heading.
  - Verify 1-bit packing byte length and bit order on a synthetic pixel grid.

## Verification Command
```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"; $proj = "C:\Users\Jordan\Desktop\g1_glasses\android\g1-android"; Push-Location $proj; & "$env:JAVA_HOME\bin\java.exe" -classpath "$proj\gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain :app:testDebugUnitTest --tests "com.example.fahrplan.navigate.MiniMapRendererTest" --no-daemon; $ec = $LASTEXITCODE; Pop-Location; exit $ec
```

# Temporary Bitmap Display Test Page

Add a short-lived Compose screen that renders a Thai text sample into a bitmap, converts it to the 1-bit payload format, and sends it to the glasses display using `g1.displayBitmap(payloadBmp)`. This is meant as a temporary test page and should be easy to remove later.

## User Review Required

> [!WARNING]
> This will add a new navigation route and a visible test screen in the app UI.

> [!IMPORTANT]
> The test page will send the bitmap immediately when opened, so launching the screen will trigger hardware/display side effects.

## Open Questions

> [!IMPORTANT]
> Where should this test page be exposed from: Home screen button only, or also as a direct navigation route for debugging?

> [!IMPORTANT]
> Should the page auto-send on open only once, or provide a manual button to re-send the bitmap?

## Proposed Changes

### Navigation and entry point

#### [MODIFY] [G1App.kt](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/java/com/example/fahrplan/ui/navigation/G1App.kt)
- Add a new route for the temporary bitmap test page.
- Wire the new screen into the existing NavHost.
- Add a home-screen shortcut so it is easy to open during testing.

#### [MODIFY] [HomeScreen.kt](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/java/com/example/fahrplan/ui/screens/HomeScreen.kt)
- Add a new menu button for the temporary test page.
- Keep the rest of the home layout unchanged.

### Temporary test screen

#### [NEW] [BitmapDisplayTestScreen.kt](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/java/com/example/fahrplan/ui/screens/BitmapDisplayTestScreen.kt)
- Create a simple screen with a back button and a send button.
- Generate the Thai text bitmap using `G1BitmapRenderer`.
- Convert it to the 1-bit payload and call `g1.displayBitmap(payloadBmp)`.
- Show lightweight status text so it is obvious whether the send action ran.

### ViewModel or dependency wiring

#### [MODIFY] [MainActivity.kt](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/java/com/example/fahrplan/MainActivity.kt)
- Make the `G1`/repository instance available to the new screen through the existing app wiring pattern if needed.
- Keep the existing ViewModel factory behavior intact.

## Verification Plan

### Automated Tests
- Run a Gradle build for the app module.

### Manual Verification
- Open the new page from the app UI.
- Confirm the Thai text is rendered and sent to the display.
- Verify the back navigation still works and the app remains stable after sending.

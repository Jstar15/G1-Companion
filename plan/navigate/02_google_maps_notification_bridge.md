# Task 02: Google Maps Notification Bridge & Parser

## Goal
Intercept live turn-by-turn navigation notifications from the official Google Maps Android app (`com.google.android.apps.maps`) without any API keys, and parse them into clean domain models.

## Design
1. **Pure Parser (`GoogleMapsNotificationParser.kt`):**
   - Input: `title`, `text`, `subText`, `bigText` strings extracted from `Notification.extras` (pure Kotlin, zero Android framework dependency so it's 100% unit-testable).
   - Output: `NavigationCue(turnIcon, distanceValue, distanceUnit, streetName, etaText, remainingDistanceText, rawInstruction)` or `null` if not an active nav notification.
   - Handles both metric (`150 m`, `1.2 km`) and imperial (`300 ft`, `0.4 mi`), walking/driving/cycling phrasing (`Turn right onto Perry Road`, `Head north on Sukhumvit Rd`, `In 200 m, turn left`, `Take the 2nd exit at the roundabout`, `Arrive at destination`), and ETA/remaining lines (`12 min · 1.4 km · 19:52 ETA`).
2. **Notification Listener (`GoogleMapsNotificationListener.kt`):**
   - Extends `android.service.notification.NotificationListenerService`.
   - Filters `sbn.packageName == "com.google.android.apps.maps"` and `sbn.isOngoing`.
   - Emits parsed `NavigationCue?` to a singleton `StateFlow<NavigationCue?>` (`GoogleMapsNavBus.currentCue`) and `StateFlow<Boolean>` (`GoogleMapsNavBus.isServiceConnected`).
   - Clears `currentCue` to `null` in `onNotificationRemoved` when Google Maps navigation ends.
   - Helper `isNotificationAccessEnabled(context: Context): Boolean` + Intent helper for `Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`.
3. **Manifest Registration (`AndroidManifest.xml`):**
   - Register `.navigate.GoogleMapsNotificationListener` with `android.permission.BIND_NOTIFICATION_LISTENER_SERVICE` and `<action android:name="android.service.notification.NotificationListenerService" />`.

## Target Files
- `app/src/main/java/com/example/fahrplan/navigate/GoogleMapsNotificationParser.kt`
- `app/src/main/java/com/example/fahrplan/navigate/GoogleMapsNotificationListener.kt`
- `app/src/main/AndroidManifest.xml`

## Unit Tests
- `app/src/test/java/com/example/fahrplan/navigate/GoogleMapsNotificationParserTest.kt`
  - Test metric & imperial distance parsing, turn direction inference (left/right/slight/sharp/u-turn/roundabout/arrive/straight), ETA/remaining extraction, non-ASCII street names, and ignoring non-navigation notifications.

## Verification Command
```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"; $proj = "C:\Users\Jordan\Desktop\g1_glasses\android\g1-android"; Push-Location $proj; & "$env:JAVA_HOME\bin\java.exe" -classpath "$proj\gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain :app:testDebugUnitTest --tests "com.example.fahrplan.navigate.GoogleMapsNotificationParserTest" --no-daemon; $ec = $LASTEXITCODE; Pop-Location; exit $ec
```

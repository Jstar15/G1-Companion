# Redesign Homepage with Real-time Statuses

Redesign the app's homepage to a modern Material 3 aesthetic, featuring a real-time status header for Bluetooth connection and battery levels, and a 2-column grid of buttons with icons.

## User Review Required

> [!IMPORTANT]
> The new design uses Material 3 components and icons. Ensure the project has the necessary dependencies (they seem to be present based on `HomeScreen.kt`).

## Proposed Changes

### Core Layer

#### [MODIFY] [G1Repository.kt](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/java/com/example/fahrplan/core/G1Repository.kt)
- Add a flow to expose the current `G1.State` (connection status and battery) to ViewModels.

#### [NEW] [HomeViewModel.kt](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/java/com/example/fahrplan/viewmodel/HomeViewModel.kt)
- Create a new ViewModel to provide data specifically for the redesigned homepage.

#### [MODIFY] [MainActivity.kt](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/java/com/example/fahrplan/MainActivity.kt)
- Update `G1ViewModelFactory` to support `HomeViewModel`.

### UI Layer

#### [MODIFY] [HomeScreen.kt](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/java/com/example/fahrplan/ui/screens/HomeScreen.kt)
- Redesign the UI with a Status Header and a 2-column Button Grid.
- Integrate `HomeViewModel` to display real-time statuses.

#### [MODIFY] [G1App.kt](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/java/com/example/fahrplan/ui/navigation/G1App.kt)
- Inject and pass `HomeViewModel` to `HomeScreen`.

### Manifest

#### [MODIFY] [AndroidManifest.xml](file:///C:/Users/Jordan/Desktop/g1_glasses/android/g1-android/app/src/main/AndroidManifest.xml)
- Ensure all required Bluetooth permissions are declared.

## Verification Plan

### Automated Tests
- N/A (UI-centric change, manual verification preferred for layout).

### Manual Verification
1.  Launch the app and observe the "Disconnected" status in the header.
2.  Connect to G1 glasses and verify the status changes to "Connected" and the battery percentage appears.
3.  Verify the 2-column grid layout and button icons on different screen sizes.

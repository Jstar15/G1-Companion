# 📋 Project Implementation Checklist — G1 Hybrid Navigate (Google Maps + Live OSM Mini-Map)

> **Active Pointer:** `COMPLETED — Ready for final live G1 hardware sign-off & commit`  
> **Progress:** `6 / 6 Completed (100%)`  
> **Last Verified:** `2026-12-05 20:33:23`

---

## Architecture Overview
Hybrid navigation for Even Realities G1 (FW `1.6.6`):
1. **Google Maps** handles destination search, walking/driving/cycling routing, live traffic, and rerouting.
2. **`GoogleMapsNotificationListener`** (`NotificationListenerService`) intercepts Google Maps' ongoing navigation notification in real time (turn icon, distance, street name, ETA, remaining mileage).
3. **`OsmRoadFetcher`** + **`MiniMapRenderer`** independently track phone GPS (`LocationManager`) + heading (`SensorManager` / GPS bearing), fetch lightweight nearby OpenStreetMap street vectors (free, zero API keys, cached locally), and draw a crisp heading-up 1-bit monochrome mini-map bitmap.
4. **`G1DisplayManager` (`DisplayMode.NATIVE_NAVIGATE`)** drives the verified FW `1.6.6` `0x0A` Navigate protocol (`Start`, `TurnInfo`, `MiniMap`, `1s Right Heartbeat`, `Exit`).

---

## Execution Status

| Task | Title | Status | Target Files | Unit Test File | Verified |
|---|---|---|---|---|---|
| 01 | Native G1 Navigate BLE Protocol (`0x0A`) | [x] Completed | `core/protocol.kt`, `core/G1.kt` | `test/.../core/NavigateProtocolTest.kt` | Exit 0 (5 tests) |
| 02 | Google Maps Notification Bridge & Parser | [x] Completed | `navigate/GoogleMapsNotificationParser.kt`, `navigate/GoogleMapsNotificationListener.kt`, `AndroidManifest.xml` | `test/.../navigate/GoogleMapsNotificationParserTest.kt` | Exit 0 (4 tests) |
| 03 | Free OSM Local Road Vector Fetcher & Cache | [x] Completed | `navigate/OsmRoadModels.kt`, `navigate/OsmRoadFetcher.kt` | `test/.../navigate/OsmRoadFetcherTest.kt` | Exit 0 (3 tests) |
| 04 | Heading-Up 1-Bit Mini-Map Bitmap Renderer | [x] Completed | `navigate/MiniMapRenderer.kt` | `test/.../navigate/MiniMapRendererTest.kt` | Exit 0 (3 tests) |
| 05 | Navigate Display Mode & Live Session Controller | [x] Completed | `core/G1DisplayManager.kt`, `navigate/TileMiniMapFetcher.kt` | `test/.../navigate/TileMiniMapTest.kt` | Exit 0 (2 tests) |
| 06 | Navigate Screen, ViewModel, Dashboard Tile & Hardware Verification | [x] Completed | `viewmodel/NavigateViewModel.kt`, `ui/screens/NavigateScreen.kt`, `ui/screens/HomeScreen.kt`, `ui/navigation/G1App.kt`, `MainActivity.kt` | All 4 Navigate unit test suites + Pixel 7 visual screencap | Exit 0 (16 tests) |

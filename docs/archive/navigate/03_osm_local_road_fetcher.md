# Task 03: Free OSM Local Road Vector Fetcher & Cache

## Goal
Fetch lightweight nearby street geometry around the user's live GPS coordinates from free OpenStreetMap Overpass API (zero API keys, zero billing) with smart spatial caching so network calls only happen every ~180 meters of movement.

## Design
1. **Domain Models (`OsmRoadModels.kt`):**
   - `GeoPoint(val lat: Double, val lon: Double)`
   - `RoadClass { MAJOR, SECONDARY, RESIDENTIAL, FOOTWAY }`
   - `RoadSegment(val name: String?, val roadClass: RoadClass, val points: List<GeoPoint>)`
   - `LocalRoadSnapshot(val center: GeoPoint, val radiusMeters: Double, val roads: List<RoadSegment>, val fetchedAtMs: Long)`
   - Pure Haversine distance helper `distanceMeters(a: GeoPoint, b: GeoPoint): Double`.
2. **Fetcher & Spatial Cache (`OsmRoadFetcher.kt`):**
   - Uses existing `OkHttpClient` (with `SafeProxySelector()`).
   - Overpass query fetches only `way["highway"](around:300,lat,lon); out geom;` (tiny JSON payload, typically 8–25 KB).
   - Pure JSON parser `parseOverpassJson(json: String): List<RoadSegment>` so parsing is 100% unit-testable offline.
   - Spatial cache rule: returns cached `LocalRoadSnapshot` immediately if `distanceMeters(current, cached.center) < 180.0`.
   - Rate-limit guard: minimum 8s cooldown between network requests; gracefully returns last cached snapshot on network timeout/failure so navigation never stalls.

## Target Files
- `app/src/main/java/com/example/fahrplan/navigate/OsmRoadModels.kt`
- `app/src/main/java/com/example/fahrplan/navigate/OsmRoadFetcher.kt`

## Unit Tests
- `app/src/test/java/com/example/fahrplan/navigate/OsmRoadFetcherTest.kt`
  - Test Overpass JSON parsing (road names, highway classification, coordinate lists, malformed JSON resilience).
  - Test Haversine distance calculation and spatial cache hit (<180m) vs cache miss (>=180m).

## Verification Command
```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21"; $proj = "C:\Users\Jordan\Desktop\g1_glasses\android\g1-android"; Push-Location $proj; & "$env:JAVA_HOME\bin\java.exe" -classpath "$proj\gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain :app:testDebugUnitTest --tests "com.example.fahrplan.navigate.OsmRoadFetcherTest" --no-daemon; $ec = $LASTEXITCODE; Pop-Location; exit $ec
```

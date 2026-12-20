package com.jstar.g1companion.viewmodel

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jstar.g1companion.BuildConfig
import com.jstar.g1companion.core.G1DistanceUnit
import com.jstar.g1companion.core.G1TurnIcon
import com.jstar.g1companion.navigate.DestinationInfo
import com.jstar.g1companion.navigate.DestinationRouteFetcher
import com.jstar.g1companion.navigate.GeoMath
import com.jstar.g1companion.navigate.GeoPoint
import com.jstar.g1companion.navigate.GoogleMapsNavBus
import com.jstar.g1companion.navigate.HeadUpNavCardRenderer
import com.jstar.g1companion.navigate.MiniMapMath
import com.jstar.g1companion.navigate.MiniMapRenderer
import com.jstar.g1companion.navigate.NavigationCue
import com.jstar.g1companion.navigate.NavigationMotionFilter
import com.jstar.g1companion.navigate.OffRouteDetector
import com.jstar.g1companion.navigate.OsrmStep
import com.jstar.g1companion.navigate.TileMiniMapFetcher
import com.jstar.g1companion.repository.G1Repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

class NavigateViewModel(
    application: Application,
    private val repository: G1Repository
) : AndroidViewModel(application) {

    companion object {
        /** Phone preview resolution: crisp at 3x the 136 px lens bitmap. */
        const val PREVIEW_SIZE = MiniMapMath.DEFAULT_SIZE * 3
        private const val TAG = "NavigateViewModel"
        /** Debug-only ADB broadcast action to spoof GPS fixes while walking/reroute testing. */
        const val ACTION_DEBUG_MOCK_GPS = "com.jstar.g1companion.DEBUG_MOCK_GPS"
    }

    private val prefs = application.getSharedPreferences("g1_settings", Context.MODE_PRIVATE)
    private val tileMiniMapFetcher = TileMiniMapFetcher()
    private val streetRouteFetcher = DestinationRouteFetcher()
    private val locationToolService = com.jstar.g1companion.navigate.LocationToolService(application)
    private val motionFilter = NavigationMotionFilter()
    private val offRouteDetector = OffRouteDetector()
    private val locationManager = application.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val sensorManager = application.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    val isConnected: StateFlow<Boolean> = repository.isConnected
    val currentCue: StateFlow<NavigationCue?> = GoogleMapsNavBus.currentCue

    /**
     * True while a navigation is actually running (mirrored cue or our own OSRM route).
     *
     * Background GPS/IMU used to be gated on the persistent Maps-Mirror preference, so they kept
     * running with the screen gone and no route active.
     */
    fun hasActiveNavigation(): Boolean =
        currentCue.value != null || _isOwnNavigating.value
    /** Destination read from Google Maps' Directions UI by the Accessibility service. */
    val googleDestination: StateFlow<String?> = GoogleMapsNavBus.destinationName

    private val _googleDestinationAddress = MutableStateFlow<String?>(null)
    /** Full geocoded address for [googleDestination], filled automatically after Google selects it. */
    val googleDestinationAddress: StateFlow<String?> = _googleDestinationAddress.asStateFlow()
    val isListenerConnected: StateFlow<Boolean> = GoogleMapsNavBus.isListenerConnected

    private val _isMapsMirrorEnabled = MutableStateFlow(prefs.getBoolean("maps_mirror_enabled", false))
    val isMapsMirrorEnabled: StateFlow<Boolean> = _isMapsMirrorEnabled.asStateFlow()

    private val _hasNotificationAccess = MutableStateFlow(GoogleMapsNavBus.isNotificationAccessEnabled(application))
    val hasNotificationAccess: StateFlow<Boolean> = _hasNotificationAccess.asStateFlow()

    private val _hasAccessibilityAccess = MutableStateFlow(
        com.jstar.g1companion.navigate.GoogleMapsAccessibilityService.isEnabled(application)
    )
    val hasAccessibilityAccess: StateFlow<Boolean> = _hasAccessibilityAccess.asStateFlow()

    private val _isMirroringActive = MutableStateFlow(false)
    val isMirroringActive: StateFlow<Boolean> = _isMirroringActive.asStateFlow()

    private val _statusText = MutableStateFlow("Toggle Maps ON, then start navigation in Google Maps")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    // Our own OSRM navigation (destination entered in the app). Exact route + exact cues.
    private data class OwnNavigation(
        val route: List<GeoPoint>,
        val steps: List<OsrmStep>,
        val distanceMeters: Double,
        val durationSeconds: Double,
        val destinationName: String,
        val destinationAddress: String,
        val destinationPoint: GeoPoint
    )

    private var ownNav: OwnNavigation? = null
    private val _isOwnNavigating = MutableStateFlow(false)
    val isOwnNavigating: StateFlow<Boolean> = _isOwnNavigating.asStateFlow()

    private val _ownNavStatus = MutableStateFlow<String?>(null)
    val ownNavStatus: StateFlow<String?> = _ownNavStatus.asStateFlow()

    private val _ownDestinationAddress = MutableStateFlow<String?>(null)
    val ownDestinationAddress: StateFlow<String?> = _ownDestinationAddress.asStateFlow()

    private val _ownCue = MutableStateFlow<NavigationCue?>(null)
    val ownCue: StateFlow<NavigationCue?> = _ownCue.asStateFlow()

    @Volatile private var lastOwnCueKey: String? = null

    private val _destinationSuggestions = MutableStateFlow<List<DestinationInfo>>(emptyList())
    val destinationSuggestions: StateFlow<List<DestinationInfo>> = _destinationSuggestions.asStateFlow()

    private val _selectedDestination = MutableStateFlow<DestinationInfo?>(null)
    /** Suggestion chosen from autocomplete; waits for the user to press Start. */
    val selectedDestination: StateFlow<DestinationInfo?> = _selectedDestination.asStateFlow()

    private val _isSearchingDestinations = MutableStateFlow(false)
    val isSearchingDestinations: StateFlow<Boolean> = _isSearchingDestinations.asStateFlow()

    private var destinationSearchJob: Job? = null

    // Live OSM Mini-Map preview state
    private val _miniMapPreview = MutableStateFlow<Bitmap?>(null)
    val miniMapPreview: StateFlow<Bitmap?> = _miniMapPreview.asStateFlow()

    // Live 488x136 Head-Up Summary Card preview state
    private val _overviewMapPreview = MutableStateFlow<Bitmap?>(null)
    val overviewMapPreview: StateFlow<Bitmap?> = _overviewMapPreview.asStateFlow()

    @Volatile private var lastHeadUpCueKey: String? = null
    @Volatile private var lastHeadUpSentMs: Long = 0L
    @Volatile private var lastResolvedStreet: String? = null
    @Volatile private var targetStreetPoint: GeoPoint? = null
    @Volatile private var explicitDestinationPoint: GeoPoint? = null
    @Volatile private var explicitDestinationSetMs: Long = 0L
    @Volatile private var pendingDestinationQuery: String? = null
    @Volatile private var activeRoutePoints: List<GeoPoint> = emptyList()
    @Volatile private var lastRenderedFrameKey: String? = null
    @Volatile private var lastHandledCueKey: String? = null
    @Volatile private var instructionCardinalBearing: Float? = null

    private val _roadCount = MutableStateFlow(0)
    val roadCount: StateFlow<Int> = _roadCount.asStateFlow()

    private val _headingDegrees = MutableStateFlow(0f)
    val headingDegrees: StateFlow<Float> = _headingDegrees.asStateFlow()

    private val _isDrivingZoom = MutableStateFlow(false)
    val isDrivingZoom: StateFlow<Boolean> = _isDrivingZoom.asStateFlow()

    private val _mapStatus = MutableStateFlow("Acquiring GPS...")
    val mapStatus: StateFlow<String> = _mapStatus.asStateFlow()

    private val _isRedrawingMap = MutableStateFlow(false)
    val isRedrawingMap: StateFlow<Boolean> = _isRedrawingMap.asStateFlow()

    private val _mapRedrawCount = MutableStateFlow(0)
    val mapRedrawCount: StateFlow<Int> = _mapRedrawCount.asStateFlow()

    @Volatile private var lastGeoPoint: GeoPoint? = null
    @Volatile private var isLocationActive = false
    @Volatile private var isSimulatingWalk = false
    @Volatile private var isDebugMockGpsActive = false
    @Volatile private var lastAcceptedFixTimeMs = 0L
    @Volatile private var lastHighAccuracyFixMs = 0L
    @Volatile private var isRerouting = false
    private var simWalkJob: Job? = null
    private var rerouteJob: Job? = null
    private val mapRenderSignals = Channel<Unit>(Channel.CONFLATED)

    private val debugMockGpsReceiver: BroadcastReceiver? = if (BuildConfig.DEBUG) {
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ACTION_DEBUG_MOCK_GPS) return
                if (intent.getBooleanExtra("clear", false)) {
                    isDebugMockGpsActive = false
                    Log.i(TAG, "DEBUG_MOCK_GPS cleared; resuming real GPS")
                    return
                }
                val lat = intent.getDoubleExtra("lat", intent.getFloatExtra("lat", Float.NaN).toDouble())
                val lon = intent.getDoubleExtra("lon", intent.getFloatExtra("lon", Float.NaN).toDouble())
                if (lat.isNaN() || lon.isNaN()) return
                val acc = intent.getFloatExtra("accuracy", 6f)
                val speed = intent.getFloatExtra("speed", 1.4f)
                val bearing = intent.getFloatExtra("bearing", Float.NaN)
                val loc = Location("debug_mock").apply {
                    latitude = lat
                    longitude = lon
                    accuracy = acc
                    this.speed = speed
                    if (!bearing.isNaN()) this.bearing = bearing
                    time = System.currentTimeMillis()
                }
                isDebugMockGpsActive = true
                Log.i(TAG, "DEBUG_MOCK_GPS fix: lat=%.6f lon=%.6f speed=%.1f acc=%.1f".format(lat, lon, speed, acc))
                onLocationUpdate(loc, fromMock = true)
            }
        }
    } else null

    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private var smoothedCompassDeg: Float = Float.NaN

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
            // When actively navigating along a locked route (or simulating a walk), route/GPS bearing
            // owns heading — ignore noisy indoor magnetic compass completely so the map NEVER jitters
            // while stationary and Left/Right turns always match the real road!
            if (isSimulatingWalk || (_isMirroringActive.value && activeRoutePoints.size >= 2)) return
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
            // Prevent gimbal lock when the phone is held upright in hand or in a car mount
            val matrixToUse = if (abs(rotationMatrix[7]) > 0.707f) {
                SensorManager.remapCoordinateSystem(
                    rotationMatrix,
                    SensorManager.AXIS_X,
                    SensorManager.AXIS_Z,
                    remappedMatrix
                )
                remappedMatrix
            } else {
                rotationMatrix
            }
            SensorManager.getOrientation(matrixToUse, orientationAngles)
            val rawDeg = ((Math.toDegrees(orientationAngles[0].toDouble()) + 360.0) % 360.0).toFloat()
            val smoothDeg = if (smoothedCompassDeg.isNaN()) {
                rawDeg
            } else {
                NavigationMotionFilter.blendAngle(smoothedCompassDeg, rawDeg, 0.25f)
            }
            smoothedCompassDeg = smoothDeg

            val state = motionFilter.onCompassHeading(smoothDeg, System.currentTimeMillis()) ?: return
            _headingDegrees.value = state.headingDegrees
            if (state.shouldRedraw) {
                lastGeoPoint = state.position
                rerenderMiniMap()
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val locationListener = LocationListener { location ->
        onLocationUpdate(location)
    }

    init {
        if (debugMockGpsReceiver != null) {
            val filter = IntentFilter(ACTION_DEBUG_MOCK_GPS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                application.registerReceiver(debugMockGpsReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                application.registerReceiver(debugMockGpsReceiver, filter)
            }
        }
        // Single conflated worker guarantees only one mini-map render + BLE send runs at a time (zero BLE pileups)
        viewModelScope.launch(Dispatchers.IO) {
            for (signal in mapRenderSignals) {
                rerenderMiniMapNow()
            }
        }
        // Keep own-navigation BLE mirroring synced if the glasses connect after a route starts
        viewModelScope.launch {
            repository.isConnected.collect { connected ->
                if (ownNav != null) {
                    _isMirroringActive.value = connected
                    if (connected && !repository.displayManager.isNavigateModeActive()) {
                        repository.displayManager.startNativeNavigateMode()
                        lastOwnCueKey = null
                        lastRenderedFrameKey = null
                        lastGeoPoint?.let { updateOwnCue(it) }
                        rerenderMiniMap()
                    }
                }
            }
        }
        // Automatically resolve full multi-road route whenever Accessibility reads the destination in Google Maps
        viewModelScope.launch(Dispatchers.IO) {
            GoogleMapsNavBus.destinationName.collect { destName ->
                if (!destName.isNullOrBlank()) {
                    resolveExplicitDestination(destName)
                }
            }
        }
        viewModelScope.launch {
            combine(
                _isMapsMirrorEnabled,
                repository.isConnected,
                GoogleMapsNavBus.currentCue
            ) { enabled, connected, cue ->
                Triple(enabled, connected, cue)
            }.collect { (enabled, connected, cue) ->
                handleStateChange(enabled, connected, cue)
            }
        }
    }

    private suspend fun handleStateChange(enabled: Boolean, connected: Boolean, cue: NavigationCue?) {
        // Our own navigation owns the HUD; ignore Google Maps cues while it is running.
        if (ownNav != null) return
        if (!enabled) {
            if (_isMirroringActive.value || repository.displayManager.isNavigateModeActive()) {
                repository.displayManager.stopNativeMode()
                _isMirroringActive.value = false
            }
            _statusText.value = "Maps mirror is OFF"
            return
        }

        if (!connected) {
            _isMirroringActive.value = false
            _statusText.value = "Waiting for G1 glasses connection..."
            return
        }

        if (cue == null) {
            if (_isMirroringActive.value || repository.displayManager.isNavigateModeActive()) {
                repository.displayManager.stopNativeMode()
                _isMirroringActive.value = false
            }
            lastHandledCueKey = null
            lastRenderedFrameKey = null
            // Preserve explicitDestinationPoint during the 15s Google Maps launch handoff
            // (Google Maps briefly removes its old notification before posting the new route).
            val launchAgeMs = System.currentTimeMillis() - explicitDestinationSetMs
            if (explicitDestinationPoint == null || launchAgeMs > 15_000L) {
                activeRoutePoints = emptyList()
                targetStreetPoint = null
                lastResolvedStreet = null
                explicitDestinationPoint = null
            }
            _statusText.value = "Ready — start navigation in Google Maps"
            return
        }

        val justStarted = !repository.displayManager.isNavigateModeActive()
        if (justStarted) {
            Log.i(TAG, "Starting native 0x0A Navigate HUD for Google Maps")
            lastHeadUpCueKey = null
            lastRenderedFrameKey = null
            _mapRedrawCount.value = 0
            startMapPreview()
            repository.displayManager.startNativeNavigateMode()
        }
        _isMirroringActive.value = true
        _statusText.value = "Mirroring Google Maps to G1"

        val cueKey = "${cue.turnIcon}|${cue.distanceValue}|${cue.distanceUnit}|${cue.streetName}|${cue.etaText}"
        val cueChanged = justStarted || cueKey != lastHandledCueKey
        lastHandledCueKey = cueKey
        if (!cueChanged) return

        repository.displayManager.updateNavigateTurn(cue)
        if (justStarted) {
            // Wait briefly for target road / full destination route before sending the first mini-map frame
            withTimeoutOrNull(2_000L) { resolveTargetStreetGuidanceAsync(cue) }
            rerenderMiniMap()
        } else {
            resolveTargetStreetGuidance(cue)
        }
    }

    @SuppressLint("MissingPermission")
    /** Starts our own OSRM navigation to a searched destination (exact route + exact cues). */
    fun startOwnNavigation(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val selected = _selectedDestination.value
        if (selected != null && selected.address.equals(q, ignoreCase = true)) {
            startNavigationTo(selected)
            return
        }
        _selectedDestination.value = null
        startMapPreview()
        _ownNavStatus.value = "Searching for \"$q\"..."
        viewModelScope.launch(Dispatchers.IO) {
            val origin = lastGeoPoint
            if (origin == null) {
                _ownNavStatus.value = "Waiting for a GPS fix..."
                return@launch
            }
            val destination = resolveDestinationInfo(q, origin)
            if (destination == null) {
                _ownNavStatus.value = "Destination not found"
                return@launch
            }
            beginNavigation(destination, origin)
        }
    }

    /** Starts immediately from an autocomplete suggestion (already geocoded). */
    fun startNavigationTo(destination: DestinationInfo) {
        startMapPreview()
        viewModelScope.launch(Dispatchers.IO) {
            val origin = lastGeoPoint
            if (origin == null) {
                _ownNavStatus.value = "Waiting for a GPS fix..."
                return@launch
            }
            beginNavigation(destination, origin)
        }
    }

    /** Selects a suggestion without navigating; the user presses Start when ready. */
    fun selectDestination(destination: DestinationInfo) {
        _selectedDestination.value = destination
        _ownDestinationAddress.value = destination.address
        _ownNavStatus.value = null
        clearDestinationSuggestions()
    }

    /** Debounced address autocomplete for the Navigate search field. */
    fun searchDestinations(query: String) {
        destinationSearchJob?.cancel()
        val q = query.trim()
        if (_selectedDestination.value?.address != q) {
            _selectedDestination.value = null
        }
        if (q.length < 2) {
            _destinationSuggestions.value = emptyList()
            _isSearchingDestinations.value = false
            return
        }
        destinationSearchJob = viewModelScope.launch(Dispatchers.IO) {
            delay(350L)
            _isSearchingDestinations.value = true
            val suggestions = streetRouteFetcher.searchSuggestions(q, lastGeoPoint, limit = 6)
            if (isActive) {
                _destinationSuggestions.value = suggestions
                _isSearchingDestinations.value = false
            }
        }
    }

    fun clearDestinationSuggestions() {
        destinationSearchJob?.cancel()
        _destinationSuggestions.value = emptyList()
        _isSearchingDestinations.value = false
    }

    private suspend fun beginNavigation(destination: DestinationInfo, origin: GeoPoint) {
        _ownNavStatus.value = "Routing to ${destination.name}..."
        val route = streetRouteFetcher.fetchRouteWithSteps(
            origin = origin,
            destination = destination.point,
            driving = _isDrivingZoom.value
        )
        if (route == null || route.points.size < 2) {
            _ownNavStatus.value = "No route found to ${destination.name}"
            return
        }
        ownNav = OwnNavigation(
            route = route.points,
            // Some OSRM responses omit steps; keep a synthetic depart step so the HUD always
            // receives a turn/status payload instead of staying on the overview screen.
            steps = route.steps.ifEmpty {
                listOf(OsrmStep(route.distanceMeters, "depart", "", destination.name))
            },
            distanceMeters = route.distanceMeters,
            durationSeconds = route.durationSeconds,
            destinationName = destination.name,
            destinationAddress = destination.address,
            destinationPoint = destination.point
        )
        motionFilter.resetRouteProgress()
        offRouteDetector.reset()
        explicitDestinationPoint = destination.point
        pendingDestinationQuery = null
        activeRoutePoints = route.points
        lastRenderedFrameKey = null
        lastOwnCueKey = null
        _isOwnNavigating.value = true
        _ownDestinationAddress.value = destination.address
        com.jstar.g1companion.service.NavigationForegroundService.start(getApplication(), destination.address)
        _selectedDestination.value = null
        clearDestinationSuggestions()
        _ownNavStatus.value = "To ${destination.address} · " +
            String.format(java.util.Locale.US, "%.1f km", route.distanceMeters / 1000.0)
        _statusText.value = "Navigating to ${destination.name}"
        if (repository.isConnected.value && !repository.displayManager.isNavigateModeActive()) {
            repository.displayManager.startNativeNavigateMode()
        }
        _isMirroringActive.value = repository.isConnected.value
        // Cue + map first: they are small and replace the glasses' "route is being generated"
        // screen immediately. The 16 KB overview is uploaded afterwards.
        updateOwnCue(origin)
        rerenderMiniMap()
        val overview = tileMiniMapFetcher.renderOverview(
            location = origin,
            headingDegrees = _headingDegrees.value,
            destination = destination.point,
            routePoints = route.points,
            zoom = 15
        )
        if (overview != null) {
            repository.displayManager.updateNavigateOverview(overview.g1Bytes)
            overview.previewBitmap.recycle()
        }
    }

    private var returningFromNavigationSettings = false

    fun markNavigationSettingsOpened() {
        returningFromNavigationSettings = true
    }

    /** True when Navigate is being re-entered via Back from its own settings page. */
    fun consumeReturnFromNavigationSettings(): Boolean {
        val wasReturning = returningFromNavigationSettings
        returningFromNavigationSettings = false
        return wasReturning
    }

    /**
     * Fresh Navigate window: drop any previous destination/route and stale Google selection.
     * Called when Navigate is opened from outside (not when returning from its settings page).
     */
    fun resetForFreshNavigation() {
        if (ownNav != null) stopOwnNavigation()
        ownNav = null
        _isOwnNavigating.value = false
        _ownCue.value = null
        _ownNavStatus.value = null
        _ownDestinationAddress.value = null
        _selectedDestination.value = null
        _googleDestinationAddress.value = null
        _destinationSuggestions.value = emptyList()
        explicitDestinationPoint = null
        pendingDestinationQuery = null
        activeRoutePoints = emptyList()
        lastOwnCueKey = null
        lastRenderedFrameKey = null
        GoogleMapsNavBus.publishDestination(null)
        if (repository.displayManager.isNavigateModeActive()) {
            repository.displayManager.stopNativeMode()
        }
        _isMirroringActive.value = false
        _statusText.value = "Ready — search a destination"
        rerenderMiniMap()
    }

    fun stopOwnNavigation() {
        rerouteJob?.cancel()
        rerouteJob = null
        isRerouting = false
        isDebugMockGpsActive = false
        offRouteDetector.reset()
        motionFilter.resetRouteProgress()
        ownNav = null
        _isOwnNavigating.value = false
        _ownCue.value = null
        _ownNavStatus.value = "Navigation stopped"
        _ownDestinationAddress.value = null
        clearDestinationSuggestions()
        explicitDestinationPoint = null
        activeRoutePoints = emptyList()
        lastRenderedFrameKey = null
        lastOwnCueKey = null
        if (repository.displayManager.isNavigateModeActive()) {
            repository.displayManager.stopNativeMode()
        }
        _isMirroringActive.value = false
        com.jstar.g1companion.service.NavigationForegroundService.stop(getApplication())
        _statusText.value = "Navigation stopped"
    }

    private fun updateOwnCue(pos: GeoPoint) {
        val nav = ownNav ?: return
        val snap = NavigationMotionFilter.snapToRoute(pos, nav.route, maxSnapMeters = 80.0)
        // At the start of a route (or briefly after a GPS jump) snapping can fail; still show the
        // first step so the glasses never remain on "Your route is being generated".
        val progress = snap?.progressMeters ?: 0.0
        val step = nav.steps.firstOrNull { it.endDistanceMeters > progress + 2.0 }
            ?: nav.steps.lastOrNull()
            ?: return
        val remaining = (nav.distanceMeters - progress).coerceAtLeast(0.0)
        val isArrive = step.type.equals("arrive", true) || remaining < 25.0
        val distance = if (isArrive) remaining else (step.endDistanceMeters - progress).coerceAtLeast(0.0)
        val unit = if (distance >= 1000.0) G1DistanceUnit.KILOMETERS else G1DistanceUnit.METERS
        val value = if (unit == G1DistanceUnit.KILOMETERS) {
            (distance / 1000.0).roundToInt().coerceAtLeast(1)
        } else {
            distance.roundToInt()
        }
        val etaMinutes = if (nav.distanceMeters > 0.0) {
            ((nav.durationSeconds * remaining / nav.distanceMeters) / 60.0).roundToInt()
        } else 0
        val road = if (isArrive) "Destination" else step.roadName.ifBlank { "your route" }
        val cue = NavigationCue(
            turnIcon = if (isArrive) G1TurnIcon.ARRIVE else ownIcon(step),
            distanceValue = value,
            distanceUnit = unit,
            streetName = road,
            etaText = if (etaMinutes >= 60) {
                "${etaMinutes / 60} h ${etaMinutes % 60} min"
            } else {
                "$etaMinutes min"
            },
            remainingDistanceText = ownDistanceText(remaining),
            rawInstruction = if (isArrive) "Arrive at destination" else ownInstruction(step)
        )
        val key = "${cue.turnIcon.code}|${(distance / 10.0).toInt()}|$road"
        if (key == lastOwnCueKey) return
        lastOwnCueKey = key
        _ownCue.value = cue
        Log.i(TAG, "Own cue: ${cue.distanceValue}${cue.distanceUnit} ${cue.streetName} ${cue.turnIcon}")
        if (repository.isConnected.value) {
            repository.displayManager.updateNavigateTurn(cue)
        }
    }

    private fun ownIcon(step: OsrmStep): G1TurnIcon {
        val type = step.type.lowercase()
        val modifier = step.modifier.lowercase()
        return when {
            type == "arrive" -> G1TurnIcon.ARRIVE
            type == "roundabout" || type == "rotary" -> G1TurnIcon.ROUNDABOUT
            modifier.contains("uturn") || modifier.contains("u-turn") -> G1TurnIcon.U_TURN
            modifier.contains("sharp right") -> G1TurnIcon.SHARP_RIGHT
            modifier.contains("sharp left") -> G1TurnIcon.SHARP_LEFT
            modifier.contains("slight right") || modifier.contains("keep right") -> G1TurnIcon.SLIGHT_RIGHT
            modifier.contains("slight left") || modifier.contains("keep left") -> G1TurnIcon.SLIGHT_LEFT
            modifier.contains("right") -> G1TurnIcon.TURN_RIGHT
            modifier.contains("left") -> G1TurnIcon.TURN_LEFT
            else -> G1TurnIcon.STRAIGHT
        }
    }

    private fun ownInstruction(step: OsrmStep): String {
        val road = step.roadName.ifBlank { "the road" }
        val modifier = step.modifier.lowercase()
        return when {
            step.type == "arrive" -> "Arrive at destination"
            step.type == "roundabout" || step.type == "rotary" -> "Take the roundabout onto $road"
            step.type == "merge" -> "Merge onto $road"
            modifier.contains("sharp right") -> "Sharp right onto $road"
            modifier.contains("sharp left") -> "Sharp left onto $road"
            modifier.contains("slight right") || modifier.contains("keep right") -> "Keep right onto $road"
            modifier.contains("slight left") || modifier.contains("keep left") -> "Keep left onto $road"
            modifier.contains("right") -> "Turn right onto $road"
            modifier.contains("left") -> "Turn left onto $road"
            else -> "Continue on $road"
        }
    }

    private fun ownDistanceText(meters: Double): String = when {
        meters >= 1000.0 -> String.format(java.util.Locale.US, "%.1f km", meters / 1000.0)
        else -> "${meters.roundToInt()} m"
    }

    fun startMapPreview() {
        if (isLocationActive) return
        val ctx = getApplication<Application>()
        val fineGranted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted && !coarseGranted) {
            _mapStatus.value = "Location permission needed for live mini-map"
            return
        }

        isLocationActive = true
        _mapStatus.value = "Fetching nearby roads..."

        val rotSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rotSensor != null) {
            sensorManager.registerListener(sensorListener, rotSensor, SensorManager.SENSOR_DELAY_UI)
        }

        try {
            val providers = buildList {
                // FUSED_PROVIDER (API 31+) combines GPS + Wi-Fi + cell + IMU cleanly for walking
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    add(LocationManager.FUSED_PROVIDER)
                }
                add(LocationManager.GPS_PROVIDER)
                add(LocationManager.NETWORK_PROVIDER)
            }
            var bestLast: Location? = null
            var subscribedAny = false
            for (provider in providers) {
                val enabled = runCatching { locationManager.isProviderEnabled(provider) }.getOrDefault(false)
                if (!enabled) continue
                runCatching {
                    locationManager.requestLocationUpdates(provider, 1_000L, 1f, locationListener, Looper.getMainLooper())
                    subscribedAny = true
                }
                val last = runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull()
                if (last != null && (bestLast == null || last.time > bestLast.time)) {
                    bestLast = last
                }
            }
            if (!subscribedAny) {
                Log.w(TAG, "No enabled location providers available")
                _mapStatus.value = "Enable Location / GPS"
                isLocationActive = false
                runCatching { sensorManager.unregisterListener(sensorListener) }
                return
            }
            if (bestLast != null) {
                onLocationUpdate(bestLast)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Location subscription failed: ${e.message}")
            _mapStatus.value = "GPS unavailable"
            // Release the latch: the old code left isLocationActive = true forever, so a later
            // startMapPreview() returned immediately and the map never recovered.
            isLocationActive = false
            runCatching { locationManager.removeUpdates(locationListener) }
            runCatching { sensorManager.unregisterListener(sensorListener) }
        }
    }

    fun stopMapPreview() {
        if (!isLocationActive) return
        isLocationActive = false
        try {
            locationManager.removeUpdates(locationListener)
        } catch (_: Exception) {}
        try {
            // The rotation vector sensor runs at SENSOR_DELAY_UI (16 Hz) and was only unregistered
            // here, so any path that left it registered kept burning battery.
            sensorManager.unregisterListener(sensorListener)
        } catch (_: Exception) {}
    }

    private fun onLocationUpdate(location: Location, fromMock: Boolean = false) {
        if (isSimulatingWalk) return
        if (!fromMock && isDebugMockGpsActive) return

        val nowMs = System.currentTimeMillis()
        val provider = location.provider ?: ""
        val isHighAccProvider = fromMock ||
            provider == LocationManager.GPS_PROVIDER ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && provider == LocationManager.FUSED_PROVIDER)

        // Ignore stale or coarse NETWORK_PROVIDER fixes whenever live GPS/FUSED is actively delivering
        if (!fromMock) {
            if (!isHighAccProvider && (nowMs - lastHighAccuracyFixMs) < 10_000L) {
                return
            }
            if (location.time > 0L && lastAcceptedFixTimeMs > 0L && location.time + 2_000L < lastAcceptedFixTimeMs) {
                return
            }
        }
        if (isHighAccProvider) {
            lastHighAccuracyFixMs = nowMs
        }
        if (location.time > 0L) {
            lastAcceptedFixTimeMs = maxOf(lastAcceptedFixTimeMs, location.time)
        }

        val raw = GeoPoint(location.latitude, location.longitude)
        val bearing = if (location.hasBearing()) location.bearing else null
        val state = motionFilter.onGpsFix(
            rawPos = raw,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else 20f,
            speedMps = if (location.hasSpeed()) location.speed else 0f,
            bearingDegrees = bearing,
            nowMs = nowMs,
            routePoints = activeRoutePoints
        ) ?: return

        lastGeoPoint = state.position
        _headingDegrees.value = state.headingDegrees
        if (ownNav != null) updateOwnCue(state.position)
        val pendingDest = pendingDestinationQuery
        if (pendingDest != null && explicitDestinationPoint == null) {
            pendingDestinationQuery = null
            viewModelScope.launch(Dispatchers.IO) { resolveExplicitDestination(pendingDest) }
        }
        // Check off-route against RAW GPS fix (before road-snapping pulls us back toward the old street)
        maybeRerouteIfOffPath(raw)
        if (state.shouldRedraw) {
            rerenderMiniMap()
        }
    }

    private fun maybeRerouteIfOffPath(pos: GeoPoint, force: Boolean = false) {
        val currentOwn = ownNav
        val dest = currentOwn?.destinationPoint ?: explicitDestinationPoint ?: return
        if (isRerouting && !force) return

        val now = System.currentTimeMillis()
        if (!force && !offRouteDetector.shouldReroute(pos, activeRoutePoints, now)) return

        offRouteDetector.markRerouteStarted(now)
        isRerouting = true
        rerouteJob?.cancel()
        rerouteJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                if (currentOwn != null) {
                    Log.i(TAG, "Off-route detected (${pos.lat}, ${pos.lon}) -> recalculating route to ${currentOwn.destinationName}")
                    _ownNavStatus.value = "Recalculating route..."
                    val fresh = streetRouteFetcher.fetchRouteWithSteps(
                        origin = pos,
                        destination = dest,
                        driving = _isDrivingZoom.value
                    )
                    // Ensure user didn't stop navigation while OSRM request was in flight
                    if (ownNav == null) return@launch
                    if (fresh != null && fresh.points.size >= 2) {
                        ownNav = currentOwn.copy(
                            route = fresh.points,
                            steps = fresh.steps.ifEmpty {
                                listOf(OsrmStep(fresh.distanceMeters, "depart", "", currentOwn.destinationName))
                            },
                            distanceMeters = fresh.distanceMeters,
                            durationSeconds = fresh.durationSeconds
                        )
                        activeRoutePoints = fresh.points
                        motionFilter.resetRouteProgress()
                        lastOwnCueKey = null
                        lastRenderedFrameKey = null
                        _ownNavStatus.value = "Rerouted · To ${currentOwn.destinationAddress} · " +
                            String.format(java.util.Locale.US, "%.1f km", fresh.distanceMeters / 1000.0)
                        Log.i(TAG, "Recalculated own route (${fresh.points.size} pts, ${fresh.distanceMeters.roundToInt()} m)")
                        updateOwnCue(pos)
                        rerenderMiniMap()
                        val overview = tileMiniMapFetcher.renderOverview(
                            location = pos,
                            headingDegrees = _headingDegrees.value,
                            destination = dest,
                            routePoints = fresh.points,
                            zoom = 15
                        )
                        if (overview != null) {
                            repository.displayManager.updateNavigateOverview(overview.g1Bytes)
                            overview.previewBitmap.recycle()
                        }
                    } else {
                        _ownNavStatus.value = "Off route — retrying recalculation..."
                    }
                } else {
                    val freshRoute = streetRouteFetcher.fetchRoutePolyline(
                        origin = pos,
                        destination = dest,
                        driving = _isDrivingZoom.value
                    )
                    if (freshRoute.size >= 2) {
                        activeRoutePoints = freshRoute
                        motionFilter.resetRouteProgress()
                        lastRenderedFrameKey = null
                        rerenderMiniMap()
                    }
                }
            } finally {
                isRerouting = false
            }
        }
    }

    fun toggleZoomMode() {
        _isDrivingZoom.value = !_isDrivingZoom.value
        val pos = lastGeoPoint
        if (pos != null && explicitDestinationPoint != null) {
            maybeRerouteIfOffPath(pos, force = true)
        } else {
            rerenderMiniMap()
        }
    }

    private fun resolveTargetStreetGuidance(cue: NavigationCue) {
        viewModelScope.launch(Dispatchers.IO) {
            resolveTargetStreetGuidanceAsync(cue)
        }
    }

    @Suppress("DEPRECATION")
    /** Country of the current position, used to disambiguate landmark names like "Big Ben". */
    private fun countryNameFor(origin: GeoPoint): String? = try {
        if (!android.location.Geocoder.isPresent()) null
        else android.location.Geocoder(getApplication(), java.util.Locale.getDefault())
            .getFromLocation(origin.lat, origin.lon, 1)
            ?.firstOrNull()
            ?.countryName
    } catch (_: Exception) {
        null
    }

    private suspend fun resolveDestinationInfo(query: String, origin: GeoPoint): DestinationInfo? {
        // Photon ranks local matches first and knows landmarks by name ("Big Ben" -> London).
        streetRouteFetcher.searchPhoton(query, origin, limit = 1).firstOrNull()?.let { return it }
        val country = countryNameFor(origin)
        val queries = buildList {
            if (!country.isNullOrBlank()) add("$query, $country")
            add(query)
        }
        for (q in queries) {
            val info = streetRouteFetcher.searchDestination(
                query = q,
                biasNear = origin,
                boxHalfDeg = 0.5
            )
            if (info != null) return info
        }
        return geocodeWithAndroidLocal(query, origin)
            ?: streetRouteFetcher.searchDestination(query, biasNear = null, boxHalfDeg = 0.0)
    }

    private fun geocodeWithAndroidLocal(query: String, near: GeoPoint?): DestinationInfo? {
        return try {
            if (!android.location.Geocoder.isPresent()) return null
            val geocoder = android.location.Geocoder(getApplication(), java.util.Locale.getDefault())
            val results = if (near != null) {
                val d = 0.25
                geocoder.getFromLocationName(query, 5, near.lat - d, near.lon - d, near.lat + d, near.lon + d)
            } else {
                geocoder.getFromLocationName(query, 5)
            } ?: return null
            if (results.isEmpty()) return null
            val chosen = if (near == null) {
                results.first()
            } else {
                results.minByOrNull {
                    GeoMath.distanceMeters(near, GeoPoint(it.latitude, it.longitude))
                } ?: return null
            }
            val point = GeoPoint(chosen.latitude, chosen.longitude)
            val shortName = chosen.featureName ?: chosen.locality ?: query
            val address = runCatching { chosen.getAddressLine(0) }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: listOfNotNull(chosen.featureName, chosen.locality, chosen.adminArea, chosen.countryName)
                    .joinToString(", ")
                    .ifBlank { query }
            DestinationInfo(shortName, point, address)
        } catch (e: Exception) {
            Log.w(TAG, "Android Geocoder failed for '$query': ${e.message}")
            null
        }
    }

    private suspend fun resolveExplicitDestination(destQuery: String) {
        val origin = lastGeoPoint
        if (origin == null) {
            pendingDestinationQuery = destQuery
            startMapPreview()
            return
        }
        _mapStatus.value = "Finding route to $destQuery..."
        // Prefer OpenStreetMap, appending the current country so landmark names like "Big Ben"
        // resolve to the local London clock rather than other places with the same name.
        val info = resolveDestinationInfo(destQuery, origin)
        if (info == null) {
            Log.w(TAG, "Could not geocode destination '$destQuery'")
            _mapStatus.value = "Route not found for '$destQuery' (street map only)"
            return
        }
        _googleDestinationAddress.value = info.address
        val point = info.point
        explicitDestinationPoint = point
        explicitDestinationSetMs = System.currentTimeMillis()
        Log.i(TAG, "Resolved full destination '$destQuery' -> ${info.address} (${point.lat}, ${point.lon})")
        val freshRoute = streetRouteFetcher.fetchRoutePolyline(
            origin = origin,
            destination = point,
            driving = _isDrivingZoom.value
        )
        if (freshRoute.size >= 2) {
            activeRoutePoints = freshRoute
            lastRenderedFrameKey = null
            Log.i(TAG, "Fetched full route polyline (${freshRoute.size} points) for '$destQuery'")
            rerenderMiniMap()
        } else {
            _mapStatus.value = "Route not found for '$destQuery' (street map only)"
        }
    }

    private suspend fun resolveTargetStreetGuidanceAsync(cue: NavigationCue) {
        instructionCardinalBearing = GeoMath.parseCardinalBearing(cue.rawInstruction)
        val origin = lastGeoPoint ?: return

        if (explicitDestinationPoint == null) {
            val detected = GoogleMapsNavBus.destinationName.value ?: pendingDestinationQuery
            if (!detected.isNullOrBlank()) {
                resolveExplicitDestination(detected)
                return
            }
        }

        // Only draw a highlighted route when we know the actual final destination (via Accessibility or AI Assistant).
        // Without it, fall back to routing to the next turn street from the live Google Maps cue so the
        // lens still shows a coloured, road-following leg instead of a bare map.
        val explicitDest = explicitDestinationPoint
        if (explicitDest != null) {
            val isRerouting = cue.rawInstruction.contains("rerouting", ignoreCase = true)
            if (activeRoutePoints.size < 2 || isRerouting) {
                maybeRerouteIfOffPath(origin, force = true)
            }
            return
        }
        // No destination: do not draw any route line. Navigate starts blank until the user
        // searches, selects a suggestion, or a Google Maps destination is explicitly used.
    }

    private fun cueDistanceToMeters(value: Int, unit: G1DistanceUnit): Double = when (unit) {
        G1DistanceUnit.METERS -> value.toDouble()
        G1DistanceUnit.KILOMETERS -> value * 1_000.0
        G1DistanceUnit.FEET -> value * 0.3048
        G1DistanceUnit.MILES -> value * 1_609.34
    }

    private fun computeCurrentTargetBearing(origin: GeoPoint?): Float? {
        if (origin != null) {
            val route = activeRoutePoints
            if (route.size >= 2) {
                // Always look 25m FORWARD from the user's snapped position on the route (never backwards!)
                NavigationMotionFilter.computeRouteForwardBearing(origin, route, lookAheadMeters = 25.0)
                    ?.let { return it }
            }
            val target = targetStreetPoint
            if (target != null && GeoMath.distanceMeters(origin, target) >= 5.0) {
                return GeoMath.bearingDegrees(origin, target)
            }
        }
        return instructionCardinalBearing
    }

    private fun rerenderMiniMap() {
        mapRenderSignals.trySend(Unit)
    }

    private suspend fun rerenderMiniMapNow() {
        val pt = lastGeoPoint ?: return
        val route = activeRoutePoints
        // Align heading along the road ahead ONLY when actually on-route (<= 30m); when the user
        // walks off-route, follow their live travel heading so they clearly see themselves moving
        // away from the route until rerouting completes.
        val isOnRoute = route.size >= 2 &&
            NavigationMotionFilter.snapToRoute(pt, route, maxSnapMeters = 30.0) != null
        val routeBearing = if (isOnRoute) computeCurrentTargetBearing(pt) else null
        val heading = routeBearing ?: _headingDegrees.value
        if (routeBearing != null) {
            _headingDegrees.value = routeBearing
        }
        // Keep the lens tight in both modes; driving used to zoom out to 15 and looked too far.
        val zoom = 16
        // Deduplicate: skip redundant redraws if position (~3.3m), heading (~8°), zoom, and route haven't changed
        val routeFingerprint = if (route.size >= 2) {
            "${route.size}:${(route.first().lat * 10_000).toInt()}:${(route[route.size / 2].lat * 10_000).toInt()}:${(route.last().lat * 10_000).toInt()}"
        } else "0"
        val frameKey = "${(pt.lat * 33_000).toInt()}|${(pt.lon * 33_000).toInt()}|${(heading / 8f).toInt()}|$zoom|$routeFingerprint"
        if (frameKey == lastRenderedFrameKey && _miniMapPreview.value != null) return

        _isRedrawingMap.value = true
        _mapStatus.value = "Redrawing mini-map..."
        try {
            val targetBearing = computeCurrentTargetBearing(pt)
            // Lens first: the 136 px render is cheap and must feel immediate. Rendering the large
            // preview first used to delay every lens update by a full tile stitch + rotation.
            val lensBmp = tileMiniMapFetcher.renderHeadingUpMiniMap(
                location = pt,
                headingDegrees = heading,
                zoom = zoom,
                size = MiniMapMath.DEFAULT_SIZE,
                routePoints = route,
                targetBearingDeg = targetBearing,
                // Lens stays tightly zoomed (same 0.75 px/tile px as the phone) so the road fills
                // the small display, matching the map that looked good earlier.
                viewScale = 0.75f
            )
            if (lensBmp != null &&
                _isMirroringActive.value &&
                repository.displayManager.isNavigateModeActive()
            ) {
                val rle = MiniMapRenderer.toG1RleBytes(lensBmp)
                repository.displayManager.updateNavigateMiniMap(rle)
            }
            // The lens render exists only to produce the RLE frame above.
            runCatching { lensBmp?.recycle() }

            // Phone preview: large, crisp, grey palette with a blue highlighted route.
            val previewBmp = tileMiniMapFetcher.renderHeadingUpMiniMap(
                location = pt,
                headingDegrees = heading,
                zoom = zoom,
                size = PREVIEW_SIZE,
                routePoints = route,
                targetBearingDeg = targetBearing,
                foregroundColor = android.graphics.Color.WHITE,
                roadColor = android.graphics.Color.parseColor("#5A5A5A"),
                markerColor = android.graphics.Color.parseColor("#5C8EDC"),
                routeColor = android.graphics.Color.parseColor("#5C8EDC"),
                backgroundColor = android.graphics.Color.parseColor("#232323"),
                drawFrame = false
            )
            if (previewBmp != null) {
                lastRenderedFrameKey = frameKey
                _miniMapPreview.value = previewBmp
                val count = _mapRedrawCount.value + 1
                _mapRedrawCount.value = count
                val routeTag = if (route.size >= 2) " · route locked" else ""
                _mapStatus.value = "Steady (z$zoom · $count redraw${if (count == 1) "" else "s"}$routeTag)"
            } else if (lensBmp == null) {
                _mapStatus.value = "Waiting for road tiles..."
            }
        } finally {
            _isRedrawingMap.value = false
        }
    }

    fun setMapsMirrorEnabled(enabled: Boolean) {
        _isMapsMirrorEnabled.value = enabled
        prefs.edit().putBoolean("maps_mirror_enabled", enabled).apply()
        refreshNotificationAccess()
    }

    fun refreshNotificationAccess() {
        _hasNotificationAccess.value = GoogleMapsNavBus.isNotificationAccessEnabled(getApplication())
        _hasAccessibilityAccess.value = com.jstar.g1companion.navigate.GoogleMapsAccessibilityService.isEnabled(getApplication())
    }

    fun openNotificationAccessSettings() {
        GoogleMapsNavBus.openNotificationAccessSettings(getApplication())
    }

    fun openAccessibilitySettings() {
        com.jstar.g1companion.navigate.GoogleMapsAccessibilityService.openSettings(getApplication())
    }

    fun openGoogleMaps() {
        val ctx = getApplication<Application>()
        val launchIntent = ctx.packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q="))
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // No Maps installed and no handler for the geo: URI throws ActivityNotFoundException.
        runCatching { ctx.startActivity(launchIntent) }
            .onFailure { Log.w(TAG, "Could not open Google Maps: ${it.message}") }
    }

    fun startGoogleMapsNavigation(
        destination: String,
        travelMode: String = "walking",
        mapsUrl: String? = null
    ) {
        val trimmed = destination.trim()
        val directUrl = mapsUrl?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: trimmed.takeIf { it.startsWith("http", ignoreCase = true) }
        if (trimmed.isEmpty() && directUrl == null) return

        setMapsMirrorEnabled(true)
        _isDrivingZoom.value = travelMode.equals("driving", ignoreCase = true)
        explicitDestinationSetMs = System.currentTimeMillis()
        lastResolvedStreet = null
        targetStreetPoint = null
        activeRoutePoints = emptyList()
        if (trimmed.isNotEmpty() && directUrl == null) {
            viewModelScope.launch(Dispatchers.IO) {
                val origin = lastGeoPoint
                val dest = streetRouteFetcher.searchDestination(trimmed, biasNear = origin, boxHalfDeg = 0.25)
                if (dest != null) {
                    explicitDestinationPoint = dest.point
                    explicitDestinationSetMs = System.currentTimeMillis()
                    if (origin != null) {
                        activeRoutePoints = streetRouteFetcher.fetchRoutePolyline(
                            origin = origin,
                            destination = dest.point,
                            driving = _isDrivingZoom.value
                        )
                        lastRenderedFrameKey = null
                        rerenderMiniMap()
                    }
                }
            }
        }
        val ctx = getApplication<Application>()
        val modeCode = com.jstar.g1companion.transcribe.AIToolRegistry.toGoogleMapsModeCode(travelMode)
        val targetUri = if (directUrl != null) {
            Log.i(TAG, "Launching Google Maps via direct URL: $directUrl")
            Uri.parse(directUrl)
        } else {
            Log.i(TAG, "Launching Google Maps navigation: q='$trimmed', mode=$modeCode")
            Uri.parse("google.navigation:q=${Uri.encode(trimmed)}&mode=$modeCode")
        }
        val navIntent = Intent(Intent.ACTION_VIEW, targetUri).apply {
            setPackage("com.google.android.apps.maps")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            ctx.startActivity(navIntent)
            _statusText.value = "Navigating to $trimmed ($travelMode)"
        } catch (e: Exception) {
            Log.w(TAG, "Direct Google Maps navigation intent failed, falling back to geo URI", e)
            val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(trimmed)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            // Same crash class as above: with no Maps and no geo: handler this used to take the app
            // down right after the destination was resolved.
            runCatching { ctx.startActivity(fallback) }
                .onFailure { _statusText.value = "Google Maps is not installed" }
        }
    }

    fun sendDemoTurn() {
        simWalkJob?.cancel()
        simWalkJob = viewModelScope.launch {
            if (!repository.isConnected.value) {
                _statusText.value = "Connect glasses first to test"
                return@launch
            }
            val startPt = lastGeoPoint ?: GeoPoint(52.9548, -1.1581) // Fallback Nottingham center
            val demoRoute = listOf(
                startPt,
                GeoPoint(startPt.lat + 0.0005, startPt.lon + 0.0001),
                GeoPoint(startPt.lat + 0.0010, startPt.lon + 0.0002),
                GeoPoint(startPt.lat + 0.0014, startPt.lon + 0.0008),
                GeoPoint(startPt.lat + 0.0016, startPt.lon + 0.0015)
            )
            activeRoutePoints = demoRoute
            motionFilter.reset()
            isSimulatingWalk = true

            val demoCue = NavigationCue(
                turnIcon = G1TurnIcon.TURN_RIGHT,
                distanceValue = 150,
                distanceUnit = G1DistanceUnit.METERS,
                streetName = "Simulated Walk",
                etaText = "4 min",
                remainingDistanceText = "220 m",
                rawInstruction = "150 m · Turn right"
            )
            if (!repository.displayManager.isNavigateModeActive()) {
                repository.displayManager.startNativeNavigateMode()
            }
            _isMirroringActive.value = true
            _statusText.value = "Simulating GTA walk on G1 (0x0A)..."
            repository.displayManager.updateNavigateTurn(demoCue)

            // Walk smoothly along the demo route with realistic GPS jitter to test road-snapping & smooth updates
            var simTimeMs = System.currentTimeMillis()
            val steps = 16
            for (step in 0..steps) {
                val segF = step.toDouble() / steps * (demoRoute.size - 1)
                val segIdx = segF.toInt().coerceAtMost(demoRoute.size - 2)
                val frac = segF - segIdx
                val a = demoRoute[segIdx]
                val b = demoRoute[segIdx + 1]
                val jitterLon = if (step % 2 == 0) 0.00004 else -0.00004 // ~3m sideways GPS noise
                val rawPos = GeoPoint(
                    lat = a.lat + (b.lat - a.lat) * frac,
                    lon = a.lon + (b.lon - a.lon) * frac + jitterLon
                )
                val segBearing = GeoMath.bearingDegrees(a, b)
                val state = motionFilter.onGpsFix(
                    rawPos = rawPos,
                    accuracyMeters = 10f,
                    speedMps = 1.3f,
                    bearingDegrees = segBearing,
                    nowMs = simTimeMs,
                    routePoints = demoRoute
                )
                if (state != null) {
                    lastGeoPoint = state.position
                    _headingDegrees.value = state.headingDegrees
                    if (state.shouldRedraw) {
                        rerenderMiniMap()
                    }
                }
                val remM = ((steps - step) * 14).coerceAtLeast(10)
                repository.displayManager.updateNavigateTurn(demoCue.copy(distanceValue = remM))
                delay(1_600L)
                simTimeMs += 1_600L
            }
            isSimulatingWalk = false
            _statusText.value = "Simulated walk finished"
        }
    }

    fun stopDemoOrMirror() {
        simWalkJob?.cancel()
        simWalkJob = null
        isSimulatingWalk = false
        activeRoutePoints = emptyList()
        targetStreetPoint = null
        lastResolvedStreet = null
        explicitDestinationPoint = null
        if (repository.displayManager.isNavigateModeActive()) {
            repository.displayManager.stopNativeMode()
        }
        _isMirroringActive.value = false
        _statusText.value = if (_isMapsMirrorEnabled.value) {
            "Ready — start navigation in Google Maps"
        } else {
            "Maps mirror is OFF"
        }
    }

    /**
     * Renders a 576x136 Dashboard BMP (clock + date + location on the left, live heading-up
     * street mini-map on the right) and sends it directly to the G1 lenses via `displayBitmap`.
     */
    suspend fun showDashboardMapGlance(): Boolean {
        val g1 = repository.connectedG1 ?: return false
        val pt = lastGeoPoint ?: resolveLastKnownGeoPoint() ?: return false
        val route = activeRoutePoints
        val heading = if (route.size >= 2) computeCurrentTargetBearing(pt) ?: _headingDegrees.value else _headingDegrees.value
        val bmpBytes = kotlinx.coroutines.withContext(Dispatchers.IO) {
            val lensBmp = tileMiniMapFetcher.renderHeadingUpMiniMap(
                location = pt,
                headingDegrees = heading,
                zoom = 16,
                size = MiniMapMath.DEFAULT_SIZE,
                routePoints = route,
                targetBearingDeg = computeCurrentTargetBearing(pt),
                viewScale = 0.75f
            ) ?: return@withContext null
            try {
                val now = java.util.Date()
                val timeText = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(now)
                val dateText = java.text.SimpleDateFormat("EEE, d MMM", java.util.Locale.US).format(now)
                val label = _ownCue.value?.streetName?.takeIf { it.isNotBlank() } ?: "Live Map"
                val cardinal = headingToCardinal(heading)
                com.jstar.g1companion.core.G1BitmapRenderer.createDashboardMapBmp(
                    miniMap = lensBmp,
                    timeText = timeText,
                    dateText = dateText,
                    locationLabel = label,
                    headingLabel = "Heading $cardinal ${heading.toInt()}°"
                )
            } finally {
                runCatching { lensBmp.recycle() }
            }
        } ?: return false
        return runCatching {
            g1.wakeSync()
            delay(80L)
            g1.displayBitmap(bmpBytes)
        }.getOrDefault(false)
    }

    private fun headingToCardinal(deg: Float): String {
        val norm = ((deg % 360f) + 360f) % 360f
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        return dirs[((norm + 22.5f) / 45f).toInt() % 8]
    }

    @Suppress("MissingPermission")
    private suspend fun resolveLastKnownGeoPoint(): GeoPoint? {
        val app = getApplication<Application>()
        val hasFine = androidx.core.content.ContextCompat.checkSelfPermission(
            app, android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val hasCoarse = androidx.core.content.ContextCompat.checkSelfPermission(
            app, android.Manifest.permission.ACCESS_COARSE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = buildList {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        val bestLast = providers
            .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .maxByOrNull { it.time }
        if (bestLast != null) {
            return GeoPoint(bestLast.latitude, bestLast.longitude).also { lastGeoPoint = it }
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            for (provider in providers) {
                if (!runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)) continue
                val live = kotlinx.coroutines.withTimeoutOrNull(3_500L) {
                    kotlinx.coroutines.suspendCancellableCoroutine<android.location.Location?> { cont ->
                        val signal = android.os.CancellationSignal()
                        cont.invokeOnCancellation { signal.cancel() }
                        try {
                            lm.getCurrentLocation(provider, signal, app.mainExecutor) { loc ->
                                if (cont.isActive) cont.resumeWith(Result.success(loc))
                            }
                        } catch (_: Exception) {
                            if (cont.isActive) cont.resumeWith(Result.success(null))
                        }
                    }
                }
                if (live != null) {
                    return GeoPoint(live.latitude, live.longitude).also { lastGeoPoint = it }
                }
            }
        }
        return null
    }

    override fun onCleared() {
        rerouteJob?.cancel()
        if (debugMockGpsReceiver != null) {
            runCatching { getApplication<Application>().unregisterReceiver(debugMockGpsReceiver) }
        }
        com.jstar.g1companion.service.NavigationForegroundService.stop(getApplication())
        stopMapPreview()
        // Release the tile bitmaps (each 256x256 ARGB) and the stitched grid with the screen.
        runCatching { tileMiniMapFetcher.clearCaches() }
        super.onCleared()
    }
}

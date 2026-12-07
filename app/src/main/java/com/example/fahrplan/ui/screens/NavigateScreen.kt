package com.example.fahrplan.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.RoundaboutRight
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.fahrplan.core.G1DistanceUnit
import com.example.fahrplan.core.G1TurnIcon
import com.example.fahrplan.viewmodel.NavigateViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NavigateScreen(
    navigateViewModel: NavigateViewModel,
    onBack: () -> Unit
) {
    val isMapsMirrorEnabled by navigateViewModel.isMapsMirrorEnabled.collectAsState()
    val isConnected by navigateViewModel.isConnected.collectAsState()
    val hasNotificationAccess by navigateViewModel.hasNotificationAccess.collectAsState()
    val hasAccessibilityAccess by navigateViewModel.hasAccessibilityAccess.collectAsState()
    val isMirroringActive by navigateViewModel.isMirroringActive.collectAsState()
    val currentCue by navigateViewModel.currentCue.collectAsState()
    val statusText by navigateViewModel.statusText.collectAsState()
    val miniMapPreview by navigateViewModel.miniMapPreview.collectAsState()
    val overviewMapPreview by navigateViewModel.overviewMapPreview.collectAsState()
    val headingDegrees by navigateViewModel.headingDegrees.collectAsState()
    val isDrivingZoom by navigateViewModel.isDrivingZoom.collectAsState()
    val mapStatus by navigateViewModel.mapStatus.collectAsState()
    val isRedrawingMap by navigateViewModel.isRedrawingMap.collectAsState()

    val context = LocalContext.current
    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        hasLocationPermission = granted
        if (granted) {
            navigateViewModel.startMapPreview()
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        navigateViewModel.startMapPreview()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                navigateViewModel.refreshNotificationAccess()
                navigateViewModel.startMapPreview()
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                // Keep GPS + compass running in the background while Google Maps Mirror is enabled!
                if (!navigateViewModel.isMapsMirrorEnabled.value) {
                    navigateViewModel.stopMapPreview()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (!navigateViewModel.isMapsMirrorEnabled.value) {
                navigateViewModel.stopMapPreview()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Maps") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Main ON / OFF Toggle Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = if (isMapsMirrorEnabled) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                },
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = if (isMapsMirrorEnabled) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                    }
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Google Maps Mirror",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Automatically stream Google Maps turn-by-turn directions to your G1 glasses (0x0A).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isMapsMirrorEnabled,
                        onCheckedChange = { navigateViewModel.setMapsMirrorEnabled(it) }
                    )
                }
            }

            // Notification Access Permission Banner
            if (!hasNotificationAccess) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.NotificationsActive,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Notification Access Required",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Text(
                            text = "Enable \"G1 Google Maps Mirror\" in Android Notification Access so the app can read live Google Maps directions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Button(
                            onClick = { navigateViewModel.openNotificationAccessSettings() },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Grant Notification Access")
                        }
                    }
                }
            }

            // Location Permission Banner for Live Mini-Map
            if (!hasLocationPermission) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp).fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "Location Access for Mini-Map",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Needed to fetch nearby roads and rotate your live mini-map.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        Button(
                            onClick = {
                                locationPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Allow")
                        }
                    }
                }
            }

            // Live Turn HUD Preview Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "G1 Navigate Preview",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isMirroringActive) "LIVE" else if (isConnected) "IDLE" else "OFFLINE",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isMirroringActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    val cue = currentCue
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Live 136x136 G1 OLED Mini-Map Bitmap Preview
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(136.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.Black),
                                contentAlignment = Alignment.Center
                            ) {
                                val bmp = miniMapPreview
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Live G1 Mini-Map Bitmap",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Fit,
                                        filterQuality = FilterQuality.None
                                    )
                                } else {
                                    Text(
                                        text = mapStatus,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF2EFF7A)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = mapStatus,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isRedrawingMap) FontWeight.Bold else FontWeight.Normal,
                                color = if (isRedrawingMap) Color(0xFFFFB300) else Color(0xFF2EFF7A)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            FilterChip(
                                selected = isDrivingZoom,
                                onClick = { navigateViewModel.toggleZoomMode() },
                                label = {
                                    Text(
                                        text = if (isDrivingZoom) "Drive 260m • ${headingDegrees.toInt()}°" else "Walk 140m • ${headingDegrees.toInt()}°",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }

                        // Turn Info Column
                        Column(modifier = Modifier.weight(1f)) {
                            if (cue != null) {
                                Icon(
                                    imageVector = turnIconVector(cue.turnIcon),
                                    contentDescription = null,
                                    modifier = Modifier.size(38.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "${cue.distanceValue} ${unitLabel(cue.distanceUnit)}",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = cue.streetName,
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "${cue.etaText} • ${cue.remainingDistanceText}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = mapStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    // Live 488x136 Head-Up Overview Map Preview (exact 2-plane G1 aspect ratio)
                    val ovBmp = overviewMapPreview
                    if (ovBmp != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Head-Up Summary Card (488×136 — tilt head up on G1)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(488f / 136f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = ovBmp.asImageBitmap(),
                                contentDescription = "Head-Up Overview Map Preview",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit,
                                filterQuality = FilterQuality.None
                            )
                        }
                    }
                }
            }

            // Conditional Accessibility permission card (only shown until enabled — reads full destination directly from Google Maps)
            if (!hasAccessibilityAccess) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Auto Full-Route Highlighting",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Enable G1 Maps Reader in Accessibility to auto-highlight your full Google Maps route (zero API keys).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(onClick = { navigateViewModel.openAccessibilitySettings() }) {
                            Text("Enable")
                        }
                    }
                }
            }

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = { navigateViewModel.openGoogleMaps() },
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open Maps")
                }
                OutlinedButton(
                    onClick = {
                        if (isMirroringActive && currentCue == null) {
                            navigateViewModel.stopDemoOrMirror()
                        } else {
                            navigateViewModel.sendDemoTurn()
                        }
                    },
                    enabled = isConnected,
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (isMirroringActive && currentCue == null) "Clear HUD" else "Test Turn")
                }
            }
        }
    }
}

private fun unitLabel(unit: G1DistanceUnit): String = when (unit) {
    G1DistanceUnit.METERS -> "m"
    G1DistanceUnit.KILOMETERS -> "km"
    G1DistanceUnit.FEET -> "ft"
    G1DistanceUnit.MILES -> "mi"
}

private fun turnIconVector(icon: G1TurnIcon): ImageVector = when (icon) {
    G1TurnIcon.TURN_RIGHT, G1TurnIcon.SLIGHT_RIGHT, G1TurnIcon.SHARP_RIGHT -> Icons.Default.TurnRight
    G1TurnIcon.TURN_LEFT, G1TurnIcon.SLIGHT_LEFT, G1TurnIcon.SHARP_LEFT -> Icons.Default.TurnLeft
    G1TurnIcon.U_TURN -> Icons.Default.UTurnLeft
    G1TurnIcon.ROUNDABOUT -> Icons.Default.RoundaboutRight
    G1TurnIcon.ARRIVE -> Icons.Default.Flag
    G1TurnIcon.STRAIGHT -> Icons.Default.Straight
}

package com.example.fahrplan.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.fahrplan.R
import com.example.fahrplan.core.G1
import com.example.fahrplan.viewmodel.HomeViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    homeViewModel: HomeViewModel,
    onNavigateToLiveTranslation: () -> Unit,
    onNavigateToMicLoopback: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToDeviceSettings: () -> Unit,
    onNavigateToEventMonitor: () -> Unit,
    onNavigateToDownloader: () -> Unit,
    onNavigateToTextTranslation: () -> Unit,
    onNavigateToLiveTranscription: () -> Unit,
    onNavigateToAIAssistant: () -> Unit,
) {
    val connectionState by homeViewModel.connectionState.collectAsState(initial = null)
    val batteryPercentage by homeViewModel.batteryPercentage.collectAsState(initial = null)
    val isConnecting by homeViewModel.isConnecting.collectAsState()

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_g1_logo),
                            contentDescription = "Logo",
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(id = R.string.app_name),
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Status Header
            StatusHeader(
                connectionState = connectionState,
                batteryPercentage = batteryPercentage,
                isConnecting = isConnecting,
                onConnectClick = { homeViewModel.connect() },
                onDeviceSettingsClick = onNavigateToDeviceSettings
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Primary Hero Card: Live Translation
            Surface(
                onClick = onNavigateToLiveTranslation,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Translate,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                        Spacer(modifier = Modifier.width(16.dp))
                        Column {
                            Text(
                                text = "Live Translation",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = "40+ languages • Phone, BT & G1",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Balanced 2x3 Utility Grid
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                item {
                    HomeMenuButton(
                        text = "AI Assistant",
                        subtitle = "Voice chat • 0x54",
                        icon = Icons.Default.AutoAwesome,
                        onClick = onNavigateToAIAssistant
                    )
                }
                item {
                    HomeMenuButton(
                        text = "Transcription",
                        subtitle = "Live captions",
                        icon = Icons.Default.Subtitles,
                        onClick = onNavigateToLiveTranscription
                    )
                }
                item {
                    HomeMenuButton(
                        text = "Text Translate",
                        subtitle = "Offline lookup",
                        icon = Icons.Default.TextFields,
                        onClick = onNavigateToTextTranslation
                    )
                }
                item {
                    HomeMenuButton(
                        text = "Voice Notes",
                        subtitle = "Record & replay",
                        icon = Icons.Default.Mic,
                        onClick = onNavigateToMicLoopback
                    )
                }
                item {
                    HomeMenuButton(
                        text = "Models",
                        subtitle = "Offline ONNX",
                        icon = Icons.Default.Download,
                        onClick = onNavigateToDownloader
                    )
                }
                item {
                    HomeMenuButton(
                        text = "Events",
                        subtitle = "BLE telemetry",
                        icon = Icons.Default.Monitor,
                        onClick = onNavigateToEventMonitor
                    )
                }
                item {
                    HomeMenuButton(
                        text = "Settings",
                        subtitle = "Audio, BT & API",
                        icon = Icons.Default.Settings,
                        onClick = onNavigateToSettings
                    )
                }
            }
        }
    }
}

@Composable
fun G1GlassesIcon(
    isConnected: Boolean,
    tint: Color,
    lensGlow: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.065f, cap = StrokeCap.Round)

        val lensW = w * 0.34f
        val lensH = h * 0.46f
        val topY = h * 0.28f
        val leftX = w * 0.11f
        val rightX = w - leftX - lensW
        val corner = CornerRadius(w * 0.12f, w * 0.12f)

        // Subtle HUD green/primary lens glow when connected
        if (isConnected) {
            drawRoundRect(
                color = lensGlow.copy(alpha = 0.22f),
                topLeft = Offset(leftX, topY),
                size = Size(lensW, lensH),
                cornerRadius = corner
            )
            drawRoundRect(
                color = lensGlow.copy(alpha = 0.22f),
                topLeft = Offset(rightX, topY),
                size = Size(lensW, lensH),
                cornerRadius = corner
            )
        }

        // Left & right G1 lenses
        drawRoundRect(
            color = tint,
            topLeft = Offset(leftX, topY),
            size = Size(lensW, lensH),
            cornerRadius = corner,
            style = stroke
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(rightX, topY),
            size = Size(lensW, lensH),
            cornerRadius = corner,
            style = stroke
        )

        // Nose bridge
        val bridgeY = topY + lensH * 0.36f
        drawLine(
            color = tint,
            start = Offset(leftX + lensW, bridgeY),
            end = Offset(rightX, bridgeY),
            strokeWidth = w * 0.065f,
            cap = StrokeCap.Round
        )

        // Sleek temple tips
        val templeY = topY + lensH * 0.25f
        drawLine(
            color = tint,
            start = Offset(w * 0.03f, templeY),
            end = Offset(leftX, templeY),
            strokeWidth = w * 0.065f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(rightX + lensW, templeY),
            end = Offset(w * 0.97f, templeY),
            strokeWidth = w * 0.065f,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun StatusHeader(
    connectionState: G1.ConnectionState?,
    batteryPercentage: Int?,
    isConnecting: Boolean,
    onConnectClick: () -> Unit,
    onDeviceSettingsClick: () -> Unit
) {
    val isConnected = connectionState == G1.ConnectionState.CONNECTED
    val statusColor = when (connectionState) {
        G1.ConnectionState.CONNECTED -> MaterialTheme.colorScheme.primary
        G1.ConnectionState.CONNECTING -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.error
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = if (isConnected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = if (isConnected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
            }
        )
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                // Sleek G1 Glasses chip badge
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (isConnected) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    } else {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                    },
                    border = androidx.compose.foundation.BorderStroke(
                        width = 1.dp,
                        color = if (isConnected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)
                        }
                    )
                ) {
                    G1GlassesIcon(
                        isConnected = isConnected,
                        tint = if (isConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        lensGlow = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .width(38.dp)
                            .height(22.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = when (connectionState) {
                                G1.ConnectionState.CONNECTED -> "Even G1 Connected"
                                G1.ConnectionState.CONNECTING -> "Connecting G1..."
                                else -> "G1 Disconnected"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (isConnected && batteryPercentage != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                        ) {
                            Text(
                                text = "Battery $batteryPercentage%",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            if (!isConnected) {
                Button(
                    onClick = onConnectClick,
                    enabled = !isConnecting,
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    if (isConnecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text("Connect", fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                FilledTonalIconButton(
                    onClick = onDeviceSettingsClick,
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Device Settings",
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
fun HomeMenuButton(
    text: String,
    subtitle: String? = null,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(112.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
        )
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
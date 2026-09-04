package com.g1.companion.v2.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.g1.companion.v2.dto.Subtitle
import com.g1.companion.v2.enums.AudioSourceType
import com.g1.companion.v2.enums.Language
import com.g1.companion.v2.ui.components.AudioWaveformVisualizer
import com.g1.companion.v2.ui.theme.CyanAccent
import com.g1.companion.v2.ui.theme.DarkCardSurface
import com.g1.companion.v2.ui.theme.EmeraldGreen
import com.g1.companion.v2.ui.theme.SubtitleTextGray
import com.g1.companion.v2.viewmodel.TranslationViewModel
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranslationScreen(
    viewModel: TranslationViewModel,
    onNavigateToSettings: () -> Unit
) {
    val config by viewModel.config.collectAsState()
    val subtitles by viewModel.subtitlesState.collectAsState()
    val isConnected by viewModel.isConnected.collectAsState()
    val glassesState by viewModel.glassesState.collectAsState()
    val isRecordingAudio by viewModel.isRecordingAudio.collectAsState()
    val partialText by viewModel.partialTranscript.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val amplitude by viewModel.amplitude.collectAsState()

    var isListening by remember { mutableStateOf(false) }
    var sourceDropdownExpanded by remember { mutableStateOf(false) }
    var targetDropdownExpanded by remember { mutableStateOf(false) }
    var showAmplifierSlider by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.toggleListening(false)
        }
    }

    LaunchedEffect(isListening) {
        viewModel.toggleListening(isListening)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "Live Translation",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                        IconButton(onClick = { viewModel.toggleG1Connect() }) {
                            Icon(
                                imageVector = if (isConnected) Icons.Default.BluetoothConnected else Icons.Default.BluetoothDisabled,
                                contentDescription = "G1 Connection",
                                tint = if (isConnected) EmeraldGreen else Color.Red
                            )
                        }
                        val battery = glassesState?.batteryPercentage
                        if (battery != null) {
                            Text(
                                "$battery% 🔋",
                                color = EmeraldGreen,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showAmplifierSlider = !showAmplifierSlider }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "Mic Amplifier",
                            tint = if (showAmplifierSlider || config.activeAudioGain > 1.0f) CyanAccent else Color.White
                        )
                    }
                    IconButton(onClick = { viewModel.toggleAudioRecording() }) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = "Voice Note WAV",
                            tint = if (isRecordingAudio) Color.Red else Color.White
                        )
                    }
                    IconButton(onClick = { viewModel.clearSubtitles() }) {
                        Icon(Icons.Default.Delete, contentDescription = "Clear")
                    }
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            // Error Banner if present
            if (!errorMessage.isNullOrBlank()) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF3E1B1B)),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = Color.Red)
                        Spacer(Modifier.width(8.dp))
                        Text(errorMessage!!, color = Color.White, fontSize = 12.sp)
                    }
                }
            }

            // Mic Source Selector Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = config.audioSource == AudioSourceType.PHONE_MIC,
                    onClick = { viewModel.updateSource(AudioSourceType.PHONE_MIC) },
                    label = { Text("Phone Mic") },
                    leadingIcon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null) }
                )
                FilterChip(
                    selected = config.audioSource == AudioSourceType.G1_GLASSES_MIC,
                    onClick = { viewModel.updateSource(AudioSourceType.G1_GLASSES_MIC) },
                    label = { Text("G1 Glasses Mic") },
                    leadingIcon = { Icon(Icons.Default.Headset, contentDescription = null) }
                )
            }

            // Mic Amplifier Gain Slider (Collapsible)
            AnimatedVisibility(visible = showAmplifierSlider) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkCardSurface),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        val isGlasses = config.audioSource == AudioSourceType.G1_GLASSES_MIC
                        val activeGain = if (isGlasses) config.glassesMicGain else config.phoneMicGain
                        val micLabel = if (isGlasses) "G1 Glasses Mic Gain Boost" else "Phone Mic Gain Boost"

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(micLabel, fontSize = 13.sp, color = CyanAccent)
                            Text("${String.format(Locale.US, "%.1f", activeGain)}x Gain", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = EmeraldGreen)
                        }
                        Slider(
                            value = activeGain,
                            onValueChange = { gain ->
                                if (isGlasses) {
                                    viewModel.updateGlassesMicGain(gain)
                                } else {
                                    viewModel.updatePhoneMicGain(gain)
                                }
                            },
                            valueRange = 1.0f..5.0f,
                            steps = 8
                        )
                    }
                }
            }

            // Interactive Language Selection Bar
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = DarkCardSurface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Source Language Dropdown Trigger
                    Box {
                        Row(
                            modifier = Modifier.clickable { sourceDropdownExpanded = true },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(config.sourceLanguage.displayName, fontWeight = FontWeight.Bold, color = CyanAccent)
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = CyanAccent)
                        }
                        DropdownMenu(
                            expanded = sourceDropdownExpanded,
                            onDismissRequest = { sourceDropdownExpanded = false }
                        ) {
                            Language.entries.forEach { lang ->
                                DropdownMenuItem(
                                    text = { Text(lang.displayName) },
                                    onClick = {
                                        viewModel.updateSourceLanguage(lang)
                                        sourceDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    Icon(Icons.Default.ArrowForward, contentDescription = null, tint = Color.Gray)

                    // Target Language Dropdown Trigger
                    Box {
                        Row(
                            modifier = Modifier.clickable { targetDropdownExpanded = true },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(config.targetLanguage.displayName, fontWeight = FontWeight.Bold, color = EmeraldGreen)
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = EmeraldGreen)
                        }
                        DropdownMenu(
                            expanded = targetDropdownExpanded,
                            onDismissRequest = { targetDropdownExpanded = false }
                        ) {
                            Language.entries.forEach { lang ->
                                DropdownMenuItem(
                                    text = { Text(lang.displayName) },
                                    onClick = {
                                        viewModel.updateTargetLanguage(lang)
                                        targetDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Audio Waveform Visualizer
            AudioWaveformVisualizer(
                amplitude = amplitude,
                isListening = isListening,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            )

            // Live Partial Streaming Card (shows speech as speaker talks)
            AnimatedVisibility(visible = partialText.isNotBlank()) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF132A38)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = CyanAccent,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = partialText,
                            color = CyanAccent,
                            fontSize = 15.sp,
                            fontStyle = FontStyle.Italic,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Final Subtitles Feed
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(subtitles, key = { it.id }) { subtitle ->
                    SubtitleCardItem(subtitle = subtitle)
                }
            }

            // Bottom Floating Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                Button(
                    onClick = { isListening = !isListening },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isListening) Color.Red else EmeraldGreen
                    ),
                    shape = CircleShape,
                    modifier = Modifier.height(50.dp)
                ) {
                    Icon(
                        imageVector = if (isListening) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color.Black
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (isListening) "Pause Listening" else "Start Listening",
                        color = Color.Black,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun SubtitleCardItem(subtitle: Subtitle) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = DarkCardSurface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = subtitle.originalText,
                fontSize = 14.sp,
                color = SubtitleTextGray,
                lineHeight = 18.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle.translatedText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                lineHeight = 24.sp
            )
        }
    }
}

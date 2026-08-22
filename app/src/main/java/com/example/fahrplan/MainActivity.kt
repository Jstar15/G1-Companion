package com.example.fahrplan

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.fahrplan.services.TranslatedPhrase
import com.example.fahrplan.manager.MicLoopbackManager
import androidx.compose.foundation.shape.CircleShape

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    G1App()
                }
            }
        }
    }
}

sealed class Screen(val route: String) {
    object Home : Screen("home")
    object LiveTranslation : Screen("live_translation")
    object MicLoopback : Screen("mic_loopback")
    object Settings : Screen("settings")
}

@Composable
fun G1App(viewModel: G1ViewModel = viewModel()) {
    val navController = rememberNavController()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.values.all { it }) {
            viewModel.connectToGlasses()
        }
    }

    LaunchedEffect(Unit) {
        val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.addAll(
                listOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE
                )
            )
        } else {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }

    NavHost(navController = navController, startDestination = Screen.Home.route) {
        composable(Screen.Home.route) {
            HomeScreen(
                onNavigateToLiveTranslation = { navController.navigate(Screen.LiveTranslation.route) },
                onNavigateToMicLoopback = { navController.navigate(Screen.MicLoopback.route) },
                onNavigateToSettings = { navController.navigate(Screen.Settings.route) }
            )
        }
        composable(Screen.LiveTranslation.route) {
            LiveTranslationScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.MicLoopback.route) {
            MicLoopbackScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.Settings.route) {
            PlaceholderScreen("Settings", onBack = { navController.popBackStack() })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onNavigateToLiveTranslation: () -> Unit,
    onNavigateToMicLoopback: () -> Unit,
    onNavigateToSettings: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("G1 Assistant") })
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(16.dp)
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
        ) {
            MenuButton("Live Translation", onNavigateToLiveTranslation)
            MenuButton("Mic Loopback", onNavigateToMicLoopback)
            MenuButton("Settings", onNavigateToSettings)
        }
    }
}

@Composable
fun MenuButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(80.dp)
    ) {
        Text(text, style = MaterialTheme.typography.headlineSmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MicLoopbackScreen(viewModel: G1ViewModel, onBack: () -> Unit) {
    val isConnected by viewModel.isConnected.collectAsStateWithLifecycle()
    val isRecording by viewModel.micLoopbackManager.isRecording.collectAsStateWithLifecycle()
    val isPlaying by viewModel.micLoopbackManager.isPlaying.collectAsStateWithLifecycle()
    val amplitude by viewModel.micLoopbackManager.amplitude.collectAsStateWithLifecycle()
    val audioSource by viewModel.audioSource.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Mic Loopback") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).padding(16.dp).fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
        ) {
            Text(if (isConnected) "G1 Connected" else "G1 Disconnected", style = MaterialTheme.typography.headlineSmall)

            if (isConnected && audioSource == MicLoopbackManager.AudioSource.GLASSES) {
                Text(
                    text = "Press and hold the left TouchBar on your glasses to record.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Mic Source Selection
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Source:", style = MaterialTheme.typography.bodyLarge)
                Row {
                    FilterChip(
                        selected = audioSource == MicLoopbackManager.AudioSource.PHONE,
                        onClick = { viewModel.setAudioSource(MicLoopbackManager.AudioSource.PHONE) },
                        label = { Text("Phone") },
                        enabled = !isRecording
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    FilterChip(
                        selected = audioSource == MicLoopbackManager.AudioSource.GLASSES,
                        onClick = { viewModel.setAudioSource(MicLoopbackManager.AudioSource.GLASSES) },
                        label = { Text("G1 Glasses") },
                        enabled = !isRecording && isConnected
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Enhanced Waveform Visualization
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .background(Color.Black.copy(alpha = 0.05f), shape = MaterialTheme.shapes.medium)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isRecording) {
                    WaveformVisualizer(amplitude)
                } else {
                    val prompt = if (audioSource == MicLoopbackManager.AudioSource.GLASSES) "(Hold TouchBar)" else "(Start below)"
                    Text("Live Monitor Inactive $prompt", color = Color.Gray)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = { if (isRecording) viewModel.stopMicRecording() else viewModel.startMicRecording() },
                enabled = (audioSource == MicLoopbackManager.AudioSource.PHONE || isConnected) && !isPlaying,
                modifier = Modifier.fillMaxWidth().height(64.dp),
                colors = if (isRecording) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors()
            ) {
                val sourceText = if (audioSource == MicLoopbackManager.AudioSource.PHONE) "Phone" else "G1"
                Text(if (isRecording) "Stop Recording" else "Start Recording from $sourceText")
            }

            Button(
                onClick = { if (isPlaying) viewModel.stopMicPlayback() else viewModel.startMicPlayback() },
                enabled = !isRecording,
                modifier = Modifier.fillMaxWidth().height(64.dp),
                colors = if (isPlaying) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary) else ButtonDefaults.buttonColors()
            ) {
                Text(if (isPlaying) "Stop Playback" else "Playback Recording")
            }
        }
    }
}

@Composable
fun WaveformVisualizer(amplitude: Float) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Extreme sensitivity for debugging
        val displayAmplitude = (amplitude * 50f).coerceIn(0.05f, 1f)

        repeat(15) { index ->
            val distance = Math.abs(index - 7)
            val heightFactor = 1.0f - (distance * 0.1f)
            // Add a tiny bit of random jitter to show the pipe is alive
            val jitter = remember(amplitude) { (Math.random() * 0.1).toFloat() }
            val barHeight = ((displayAmplitude + jitter) * 120 * heightFactor).coerceIn(8f, 120f).dp

            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .width(4.dp)
                    .height(barHeight)
                    .background(MaterialTheme.colorScheme.primary, shape = MaterialTheme.shapes.extraSmall)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveTranslationScreen(viewModel: G1ViewModel, onBack: () -> Unit) {
    val isListening by viewModel.liveTranscriptionManager.isListening.collectAsStateWithLifecycle()
    val translatedPhrases by viewModel.translatedPhrases.collectAsStateWithLifecycle()
    val partialTranscript by viewModel.partialTranscript.collectAsStateWithLifecycle("")
    val amplitude by viewModel.liveTranscriptionManager.amplitude.collectAsStateWithLifecycle()
    val whisperError by viewModel.whisperError.collectAsStateWithLifecycle()

    val sourceLanguage by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val targetLanguage by viewModel.targetLanguage.collectAsStateWithLifecycle()
    val whisperModel by viewModel.whisperModel.collectAsStateWithLifecycle()
    val translateModel by viewModel.translateModel.collectAsStateWithLifecycle()
    val streamToGlasses by viewModel.streamToGlasses.collectAsStateWithLifecycle()
    val isNoiseReductionEnabled by viewModel.isNoiseReductionEnabled.collectAsStateWithLifecycle()
    val isConnected by viewModel.isConnected.collectAsStateWithLifecycle()
    val liveTranslationSource by viewModel.liveTranslationSource.collectAsStateWithLifecycle()
    val supportedLanguages = viewModel.supportedLanguages

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Live Translation") },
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
                .padding(16.dp)
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Error Display
            whisperError?.let { error ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
                ) {
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            // Language Selection
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LanguageDropdown(
                    label = "Source",
                    selectedCode = sourceLanguage,
                    languages = supportedLanguages,
                    onLanguageSelected = { viewModel.setSourceLanguage(it) },
                    modifier = Modifier.weight(1f),
                    enabled = !isListening
                )
                LanguageDropdown(
                    label = "Target",
                    selectedCode = targetLanguage,
                    languages = supportedLanguages,
                    onLanguageSelected = { viewModel.setTargetLanguage(it) },
                    modifier = Modifier.weight(1f),
                    enabled = !isListening
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Model Selection
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LanguageDropdown(
                    label = "Whisper Model",
                    selectedCode = whisperModel,
                    languages = viewModel.whisperModelOptions.associateWith { it },
                    onLanguageSelected = { viewModel.setWhisperModel(it) },
                    modifier = Modifier.weight(1f),
                    enabled = !isListening,
                    textStyle = MaterialTheme.typography.bodyMedium
                )
                LanguageDropdown(
                    label = "Translate Model",
                    selectedCode = translateModel,
                    languages = viewModel.translateModelOptions.associateWith { it },
                    onLanguageSelected = { viewModel.setTranslateModel(it) },
                    modifier = Modifier.weight(1f),
                    enabled = !isListening,
                    textStyle = MaterialTheme.typography.bodyMedium
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Stream to Glasses Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = androidx.compose.ui.res.painterResource(android.R.drawable.ic_menu_view), // Generic glasses-like icon
                        contentDescription = null,
                        tint = if (isConnected) MaterialTheme.colorScheme.primary else Color.Gray
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Stream to G1 Glasses",
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (isConnected) Color.Unspecified else Color.Gray
                    )
                }
                Switch(
                    checked = streamToGlasses,
                    onCheckedChange = { viewModel.setStreamToGlasses(it) },
                    enabled = isConnected
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Noise Reduction Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = androidx.compose.ui.res.painterResource(android.R.drawable.stat_notify_chat), // Generic noise-like icon
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "AI Noise Reduction (RNNoise)",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
                Switch(
                    checked = isNoiseReductionEnabled,
                    onCheckedChange = { viewModel.setNoiseReductionEnabled(it) }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Mic Source Selection
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Mic Source:", style = MaterialTheme.typography.bodyLarge)
                Row {
                    FilterChip(
                        selected = liveTranslationSource == MicLoopbackManager.AudioSource.PHONE,
                        onClick = { viewModel.setLiveTranslationSource(MicLoopbackManager.AudioSource.PHONE) },
                        label = { Text("Phone") },
                        enabled = !isListening
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    FilterChip(
                        selected = liveTranslationSource == MicLoopbackManager.AudioSource.GLASSES,
                        onClick = { viewModel.setLiveTranslationSource(MicLoopbackManager.AudioSource.GLASSES) },
                        label = { Text("G1 Glasses") },
                        enabled = !isListening && isConnected
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Waveform visualizer
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(100.dp)
                    .background(Color.Black.copy(alpha = 0.05f), shape = MaterialTheme.shapes.medium),
                contentAlignment = Alignment.Center
            ) {
                if (isListening) {
                    WaveformVisualizer(amplitude)
                } else {
                    Text("Microphone Off", color = Color.Gray)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Transcription display area
            val listState = androidx.compose.foundation.lazy.rememberLazyListState()

            // Auto-scroll to bottom when new phrases arrive or partial transcript updates
            LaunchedEffect(translatedPhrases.size, partialTranscript) {
                if (translatedPhrases.isNotEmpty() || partialTranscript.isNotEmpty()) {
                    listState.animateScrollToItem(
                        if (partialTranscript.isNotEmpty()) translatedPhrases.size else translatedPhrases.size - 1
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.medium
            ) {
                androidx.compose.foundation.lazy.LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    reverseLayout = false
                ) {
                    items(translatedPhrases.size) { index ->
                        PhraseItem(translatedPhrases[index])
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.1f)
                        )
                    }
                    if (partialTranscript.isNotEmpty()) {
                        item {
                            Text(
                                text = partialTranscript,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                    }
                    if (translatedPhrases.isEmpty() && partialTranscript.isEmpty()) {
                        item {
                            Text(
                                text = "Transcribed text will appear here...",
                                style = MaterialTheme.typography.bodyLarge,
                                color = Color.Gray
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        if (isListening) viewModel.stopLiveTranscription()
                        else viewModel.startLiveTranscription()
                    },
                    modifier = Modifier.weight(1f).height(56.dp),
                    colors = if (isListening) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                             else ButtonDefaults.buttonColors()
                ) {
                    val sourceText = if (liveTranslationSource == MicLoopbackManager.AudioSource.PHONE) "Phone" else "G1"
                    Text(if (isListening) "Stop" else "Start from $sourceText")
                }

                OutlinedButton(
                    onClick = { viewModel.clearLiveTranscription() },
                    modifier = Modifier.height(56.dp)
                ) {
                    Text("Clear")
                }
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageDropdown(
    label: String,
    selectedCode: String,
    languages: Map<String, String>,
    onLanguageSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textStyle: androidx.compose.ui.text.TextStyle = LocalTextStyle.current
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = languages.entries.find { it.value == selectedCode }?.key ?: "Unknown"

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = !expanded },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable, true),
            enabled = enabled,
            textStyle = textStyle
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            languages.forEach { (name, code) ->
                DropdownMenuItem(
                    text = { Text(name, style = textStyle) },
                    onClick = {
                        onLanguageSelected(code)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
fun PhraseItem(phrase: TranslatedPhrase) {
    val confidenceColor = when (phrase.confidence.lowercase()) {
        "high" -> Color(0xFF4CAF50)
        "medium" -> Color(0xFFFFC107)
        "low" -> Color(0xFFF44336)
        else -> Color.Gray
    }

    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(confidenceColor, shape = CircleShape)
            )
            Spacer(modifier = Modifier.width(8.dp))

            if (phrase.translatedText == "Translating...") {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Translating...",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.Gray
                )
            } else {
                Text(
                    text = phrase.translatedText,
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }
        if (phrase.originalText != phrase.translatedText) {
            Text(
                text = phrase.originalText,
                style = MaterialTheme.typography.bodySmall,
                color = Color.Gray,
                modifier = Modifier.padding(start = 16.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaceholderScreen(title: String, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("$title Page - Coming Soon", style = MaterialTheme.typography.headlineSmall)
        }
    }
}

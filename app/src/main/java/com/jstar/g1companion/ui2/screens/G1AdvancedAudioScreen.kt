package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.G1Switch
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Type
import com.jstar.g1companion.viewmodel.SettingsViewModel
import java.util.Locale

/** Which nested single-select sheet is open. */
private enum class AdvancedPicker { Mic, BluetoothMic, Vad }

private val VadOptions = listOf("NORMAL", "LOW_BITRATE", "AGGRESSIVE", "VERY_AGGRESSIVE")

/**
 * Advanced audio & HUD controls, carried over from the classic Settings screen so the switch to the
 * new UI loses nothing. Every control writes the same `SettingsViewModel` state the capture,
 * transcription and HUD pipelines already read.
 */
@Composable
fun G1AdvancedAudioRoute(
    settings: SettingsViewModel,
    onBack: () -> Unit
) {
    val micSource by settings.defaultMicSource.collectAsState()
    val bluetoothMics by settings.availableBluetoothMics.collectAsState()
    val selectedMicId by settings.selectedBluetoothMicId.collectAsState()
    val audioGain by settings.audioGain.collectAsState()
    val adaptiveMicGain by settings.isAdaptiveMicGainEnabled.collectAsState()
    val highPass by settings.isHighPassEnabled.collectAsState()
    val hardwareNs by settings.isHardwareNSEnabled.collectAsState()
    val hardwareAgc by settings.isHardwareAGCEnabled.collectAsState()
    val autoAdaptive by settings.isAutoAdaptiveAudioEnabled.collectAsState()
    val deepFilterStrength by settings.deepFilterStrength.collectAsState()
    val yamnetThreshold by settings.yamnetThreshold.collectAsState()
    val vadSensitivity by settings.vadSensitivity.collectAsState()
    val cloudVad by settings.isCloudVadEnabled.collectAsState()
    val debounceMs by settings.debounceDelayMs.collectAsState()
    val hudTextWidth by settings.hudTextWidth.collectAsState()
    val streamToGlasses by settings.streamToGlasses.collectAsState()
    val forceBitmapHud by settings.forceBitmapHud.collectAsState()
    val speakerChange by settings.isSpeakerChangeDetectionEnabled.collectAsState()

    var picker by remember { mutableStateOf<AdvancedPicker?>(null) }

    when (picker) {
        AdvancedPicker.Mic -> {
            G1SingleSelectScreen(
                title = "Mic Source",
                options = G1MicSources.map { it.second },
                selected = G1MicSources.firstOrNull { it.first == micSource.name }?.second ?: "Phone",
                onSelect = { label ->
                    G1MicSources.firstOrNull { it.second == label }?.let { choice ->
                        runCatching {
                            com.jstar.g1companion.service.MicLoopbackController.AudioSource
                                .valueOf(choice.first)
                        }.getOrNull()?.let { settings.setDefaultMicSource(it) }
                    }
                    picker = null
                },
                onBack = { picker = null }
            )
            return
        }
        AdvancedPicker.BluetoothMic -> {
            G1SingleSelectScreen(
                title = "Bluetooth Mic",
                options = bluetoothMics.map { it.name },
                selected = bluetoothMics.firstOrNull { it.id == selectedMicId }?.name ?: "",
                onSelect = { name ->
                    bluetoothMics.firstOrNull { it.name == name }
                        ?.let { settings.setSelectedBluetoothMicId(it.id) }
                    picker = null
                },
                onBack = { picker = null }
            )
            return
        }
        AdvancedPicker.Vad -> {
            G1SingleSelectScreen(
                title = "Transcription Sensitivity",
                options = VadOptions,
                selected = vadSensitivity,
                onSelect = {
                    settings.setVadSensitivity(it)
                    picker = null
                },
                onBack = { picker = null }
            )
            return
        }
        null -> Unit
    }

    G1Scaffold(title = "Audio & HUD", onBack = onBack) { modifier ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
        ) {
            G1HelperText(
                "Advanced controls for capture, speech detection and the HUD. Defaults are tuned; " +
                    "change one thing at a time when testing."
            )
            Spacer(Modifier.height(G1Dimens.HelperGap))

            G1SectionHeader("Capture")
            G1Group {
                NavRow(
                    label = "Mic Source",
                    value = G1MicSources.firstOrNull { it.first == micSource.name }?.second ?: "Phone",
                    onClick = { picker = AdvancedPicker.Mic }
                )
                Divider()
                NavRow(
                    label = "Bluetooth Mic",
                    value = bluetoothMics.firstOrNull { it.id == selectedMicId }?.name
                        ?: if (bluetoothMics.isEmpty()) "None found" else "Select",
                    onClick = {
                        settings.refreshBluetoothMics()
                        picker = AdvancedPicker.BluetoothMic
                    }
                )
                Divider()
                SliderRow(
                    label = "Audio Gain Boost",
                    valueLabel = String.format(Locale.UK, "%.1fx", audioGain),
                    value = audioGain,
                    range = 1f..150f,
                    steps = 15,
                    enabled = !autoAdaptive && !adaptiveMicGain,
                    onValueChange = { settings.setAudioGain(it) }
                )
                Divider()
                SwitchRow(
                    label = "Adaptive Mic Amplification",
                    checked = adaptiveMicGain,
                    enabled = !autoAdaptive,
                    onToggle = { settings.setAdaptiveMicGainEnabled(it) }
                )
                Divider()
                SwitchRow(
                    label = "High-Pass Filter (80 Hz)",
                    checked = highPass,
                    onToggle = { settings.setHighPassEnabled(it) }
                )
                Divider()
                SwitchRow(
                    label = "Hardware Noise Suppressor",
                    checked = hardwareNs,
                    onToggle = { settings.setHardwareNSEnabled(it) }
                )
                Divider()
                SwitchRow(
                    label = "Hardware Gain Control (AGC)",
                    checked = hardwareAgc,
                    onToggle = { settings.setHardwareAGCEnabled(it) }
                )
            }

            G1SectionHeader("Enhancement")
            G1Group {
                SliderRow(
                    label = "Deep Enhancement Strength",
                    valueLabel = if (autoAdaptive) "Auto" else "${(deepFilterStrength * 100).toInt()}%",
                    value = deepFilterStrength,
                    range = 0f..1f,
                    steps = 10,
                    enabled = !autoAdaptive,
                    onValueChange = { settings.setDeepFilterStrength(it) }
                )
            }

            G1SectionHeader("Detection & VAD")
            G1Group {
                SliderRow(
                    label = "Environment Sensitivity",
                    valueLabel = "${(yamnetThreshold * 100).toInt()}%",
                    value = yamnetThreshold,
                    range = 0f..1f,
                    steps = 10,
                    onValueChange = { settings.setYamnetThreshold(it) }
                )
                Divider()
                NavRow(
                    label = "Transcription Sensitivity",
                    value = vadSensitivity,
                    onClick = { picker = AdvancedPicker.Vad }
                )
                Divider()
                SwitchRow(
                    label = "Cloud Silence Suppression",
                    checked = cloudVad,
                    onToggle = { settings.setCloudVadEnabled(it) }
                )
                Divider()
                SliderRow(
                    label = "Transcript Flush Delay",
                    valueLabel = "$debounceMs ms",
                    value = debounceMs.toFloat(),
                    range = 300f..2500f,
                    steps = 21,
                    onValueChange = { settings.setDebounceDelayMs(it.toLong()) }
                )
            }

            G1SectionHeader("HUD")
            G1Group {
                SwitchRow(
                    label = "Stream to G1 Glasses",
                    checked = streamToGlasses,
                    onToggle = { settings.setStreamToGlasses(it) }
                )
                Divider()
                SwitchRow(
                    label = "Force Bitmap HUD",
                    checked = forceBitmapHud,
                    onToggle = { settings.setForceBitmapHud(it) }
                )
                Divider()
                SliderRow(
                    label = "HUD Text Width",
                    valueLabel = "$hudTextWidth chars/line",
                    value = hudTextWidth.toFloat(),
                    range = 18f..50f,
                    steps = 31,
                    onValueChange = { settings.setHudTextWidth(it.toInt()) }
                )
                Divider()
                SwitchRow(
                    label = "Detect Speaker Changes",
                    checked = speakerChange,
                    onToggle = { settings.setSpeakerChangeDetectionEnabled(it) }
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onToggle: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(G1Dimens.RowHeight)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = G1Type.RowLabel,
            color = if (enabled) G1Colors.TextPrimary else G1Colors.TextDim,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        G1Switch(checked = checked, onCheckedChange = onToggle, enabled = enabled)
    }
}

@Composable
private fun NavRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(G1Dimens.RowHeight)
            .g1Pressable(onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = G1Type.RowLabel,
            color = G1Colors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = G1Type.RowValue,
            color = G1Colors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        G1Icon(
            name = "icon_s_arrow_right",
            modifier = Modifier.size(G1Dimens.Chevron),
            tint = G1Colors.TextSecondary
        )
    }
}

@Composable
private fun Divider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp)
            .height(1.dp)
            .background(G1Colors.Divider)
    )
}

@Composable
private fun SliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = G1Type.RowLabel,
                color = if (enabled) G1Colors.TextPrimary else G1Colors.TextDim
            )
            Text(
                text = valueLabel,
                style = G1Type.RowValue,
                color = G1Colors.TextSecondary
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = G1Colors.TextPrimary,
                activeTrackColor = G1Colors.TextPrimary,
                inactiveTrackColor = G1Colors.Divider,
                disabledThumbColor = G1Colors.TextDim,
                disabledActiveTrackColor = G1Colors.TextDim
            )
        )
    }
}

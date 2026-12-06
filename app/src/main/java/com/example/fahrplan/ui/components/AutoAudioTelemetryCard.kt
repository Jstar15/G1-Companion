package com.example.fahrplan.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fahrplan.audio.AudioTelemetrySnapshot
import com.example.fahrplan.controller.MicLoopbackController
import java.util.Locale

/**
 * OBS Studio-inspired live audio telemetry & filter chain strip.
 * Shared across Live Translation, Live Transcription, and AI Assistant —
 * rendered ONLY when Developer Mode is enabled.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoAudioTelemetryCard(
    telemetry: AudioTelemetrySnapshot?,
    isAutoEnabled: Boolean = false,
    isNativePhoneBypass: Boolean = false,
    isRecordingRaw: Boolean = false,
    lastSavedRawFile: String? = null,
    onToggleRecordRaw: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (telemetry == null) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF10151C),
            border = BorderStroke(
                width = 1.dp,
                color = if (isAutoEnabled) Color(0xFF2EFF7A).copy(alpha = 0.35f) else Color(0xFF3A4454)
            )
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        isNativePhoneBypass -> "DEV AUDIO • Native Android bypasses DSP (use Cloud or G1)"
                        isAutoEnabled -> "AUTO AUDIO • Standby (tap Start to monitor)"
                        else -> "DEV AUDIO • Manual Standby"
                    },
                    color = if (isNativePhoneBypass) Color(0xFFFFCA28) else Color(0xFF9FB0C8),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
        return
    }
    val micTag = when (telemetry.micSource) {
        MicLoopbackController.AudioSource.GLASSES -> "G1 MIC"
        MicLoopbackController.AudioSource.PHONE -> "PHONE"
        MicLoopbackController.AudioSource.BLUETOOTH -> "BT MIC"
    }
    val modeBanner = if (telemetry.isAutoEnabled) {
        "AUTO • ${telemetry.mode.label}"
    } else {
        "MANUAL • Monitor"
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF10151C),
        border = BorderStroke(
            width = 1.dp,
            color = if (telemetry.isAutoEnabled) Color(0xFF2EFF7A).copy(alpha = 0.45f) else Color(0xFF3A4454)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            // Header: Mode + Mic + Safety alerts
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = modeBanner,
                    color = if (telemetry.isAutoEnabled) Color(0xFF2EFF7A) else Color(0xFF9FB0C8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (telemetry.limiterActive) {
                        TelemetryBadge("LIMIT", Color(0xFFFFB74D))
                    }
                    if (telemetry.overFilterBackoff) {
                        TelemetryBadge("BACKOFF", Color(0xFFFF5252))
                    }
                    if (onToggleRecordRaw != null) {
                        Surface(
                            onClick = onToggleRecordRaw,
                            shape = RoundedCornerShape(6.dp),
                            color = if (isRecordingRaw) Color(0xFFFF5252).copy(alpha = 0.25f) else Color(0xFF1F2A38),
                            border = BorderStroke(
                                1.dp,
                                if (isRecordingRaw) Color(0xFFFF5252) else Color(0xFF546E7A)
                            )
                        ) {
                            Text(
                                text = if (isRecordingRaw) "■ REC" else "● RAW",
                                color = if (isRecordingRaw) Color(0xFFFF5252) else Color(0xFFCFD8DC),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    TelemetryBadge(micTag, Color(0xFF64B5F6))
                }
            }

            // OBS-style dual dBFS meters (-60 dB to 0 dB with -18 dB sweet-spot tick)
            ObsLevelMeterRow(label = "RAW", db = telemetry.rawRmsDb)
            ObsLevelMeterRow(label = "OUT", db = telemetry.outRmsDb, showTargetTick = true)

            // YAMNet scores + noise floor + top raw class
            val topSuffix = if (telemetry.yamnet.topLabel.isNotBlank()) "  •  ${telemetry.yamnet.topLabel}" else ""
            Text(
                text = String.format(
                    Locale.US,
                    "Sp %d%% • Mus %d%% • Noi %d%% • %.0fdB%s",
                    (telemetry.yamnet.speechProb * 100).toInt(),
                    (telemetry.yamnet.musicProb * 100).toInt(),
                    (telemetry.yamnet.noiseProb * 100).toInt(),
                    telemetry.noiseFloorDb,
                    topSuffix
                ),
                color = Color(0xFFB0BEC5),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )

            // Live Filter Chain Strip (OBS-style)
            val dsp = telemetry.activeDsp
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FilterPill(
                    label = if (dsp.highPassEnabled) "HPF ON" else "HPF OFF",
                    active = dsp.highPassEnabled
                )
                FilterPill(
                    label = if (dsp.deepFilterEnabled) "DF ${(dsp.deepFilterStrength * 100).toInt()}%" else "DF OFF",
                    active = dsp.deepFilterEnabled
                )
                FilterPill(
                    label = if (dsp.rnNoiseEnabled) "RNNoise ON" else "RNNoise OFF",
                    active = dsp.rnNoiseEnabled
                )
                FilterPill(
                    label = String.format(Locale.US, "Gain %.2fx", telemetry.activeGain),
                    active = true
                )
            }
            if (!lastSavedRawFile.isNullOrBlank()) {
                Text(
                    text = "Saved: $lastSavedRawFile",
                    color = Color(0xFF80CBC4),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ObsLevelMeterRow(
    label: String,
    db: Float,
    showTargetTick: Boolean = false
) {
    val norm = ((db + 60f) / 60f).coerceIn(0f, 1f)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            color = Color(0xFF90A4AE),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(28.dp)
        )
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(8.dp)
        ) {
            val w = size.width
            val h = size.height
            drawRoundRect(
                color = Color(0xFF222B36),
                size = Size(w, h),
                cornerRadius = CornerRadius(4f, 4f)
            )
            // Green zone (-60..-12 dB -> 0..0.80), Amber (-12..-3 -> 0.80..0.95), Red (-3..0 -> 0.95..1.0)
            val fillW = w * norm
            if (fillW > 0f) {
                val greenEnd = (w * 0.80f).coerceAtMost(fillW)
                drawRoundRect(
                    color = Color(0xFF2EFF7A),
                    size = Size(greenEnd, h),
                    cornerRadius = CornerRadius(4f, 4f)
                )
                if (fillW > w * 0.80f) {
                    val amberEnd = (w * 0.95f).coerceAtMost(fillW)
                    drawRect(
                        color = Color(0xFFFFCA28),
                        topLeft = Offset(w * 0.80f, 0f),
                        size = Size(amberEnd - w * 0.80f, h)
                    )
                }
                if (fillW > w * 0.95f) {
                    drawRect(
                        color = Color(0xFFFF5252),
                        topLeft = Offset(w * 0.95f, 0f),
                        size = Size(fillW - w * 0.95f, h)
                    )
                }
            }
            if (showTargetTick) {
                // -18 dBFS target tick = (-18 + 60)/60 = 0.70
                val tx = w * 0.70f
                drawLine(
                    color = Color.White,
                    start = Offset(tx, 0f),
                    end = Offset(tx, h),
                    strokeWidth = 2f
                )
            }
        }
        Text(
            text = String.format(Locale.US, "%3.0fdB", db),
            color = Color(0xFFCFD8DC),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(38.dp)
        )
    }
}

@Composable
private fun TelemetryBadge(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.18f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.6f))
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun FilterPill(label: String, active: Boolean) {
    val tint = if (active) Color(0xFF2EFF7A) else Color(0xFF607D8B)
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = if (active) 0.15f else 0.08f),
        border = BorderStroke(1.dp, tint.copy(alpha = if (active) 0.55f else 0.25f))
    ) {
        Text(
            text = label,
            color = if (active) Color(0xFF2EFF7A) else Color(0xFF78909C),
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

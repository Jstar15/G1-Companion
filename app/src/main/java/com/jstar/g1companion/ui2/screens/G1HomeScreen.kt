package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.R
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1CompactTile
import com.jstar.g1companion.ui2.components.G1GridCard
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1Motion
import com.jstar.g1companion.ui2.components.G1MotionView
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.theme.G1Appearance
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Home, rebuilt against `docs/ui-reference/01-home-top.png`.
 *
 * Structure: top bar (menu wordmark notifications settings) HUD preview card 2-column
 * grid of feature tiles. Ordering follows the reference with QuickNote omitted (decision D3/SCOPE).
 */
@Composable
fun G1HomeScreen(
    isConnected: Boolean,
    isConnecting: Boolean = false,
    batteryPercent: Int?,
    hudMap: androidx.compose.ui.graphics.ImageBitmap? = null,
    isNavigating: Boolean = false,
    glassesInCase: Boolean = false,
    onConnect: () -> Unit = {},
    onOpenMyGlasses: () -> Unit,
    onOpenTranslate: () -> Unit,
    onOpenTranscribe: () -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenNavigate: () -> Unit,
    onOpenTeleprompt: (() -> Unit)?,
    onOpenYouTube: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenShortcuts: () -> Unit,
    onOpenBrightness: () -> Unit,
    onOpenDashboard: () -> Unit,
    brightnessLevel: Int? = null,
    isAutoBrightness: Boolean = false,
    isSilentMode: Boolean,
    onToggleSilentMode: () -> Unit,
    onOpenQuickNote: () -> Unit,
    onOpenTextTranslate: () -> Unit,
    onOpenWalkieTalkie: () -> Unit,
    onOpenAudioLab: () -> Unit = {},
    developerMode: Boolean = false
) {
    // 0..1 brightness fraction drives the sun tint and the tile's subtle surface lift.
    val brightnessFraction = if (isConnected && brightnessLevel != null) {
        (brightnessPercent(brightnessLevel) / 100f).coerceIn(0f, 1f)
    } else {
        null
    }
    val brightnessTileColor = brightnessFraction?.let { fraction ->
        lerp(G1Colors.Surface, Color.White, 0.07f * fraction)
    } ?: G1Colors.Surface

    G1Theme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(G1Colors.Background)
                .windowInsetsPadding(WindowInsets.statusBars)
        ) {
            G1HomeTopBar(
                onMenu = onOpenShortcuts,
                onSettings = onOpenSettings
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = G1Dimens.ScreenPadding),
                verticalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)
            ) {
                HudPreviewCard(
                    isConnected = isConnected,
                    isConnecting = isConnecting,
                    batteryPercent = batteryPercent,
                    hudMap = hudMap,
                    isNavigating = isNavigating
                )

                if (!isConnected) {
                    G1PrimaryAction(
                        label = if (isConnecting) "Connecting\u2026" else "Connect Glasses",
                        enabled = !isConnecting,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onConnect
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                    G1GridCard(
                        label = "My G1",
                        icon = "icon_glasses",
                        artworkRes = if (glassesInCase) R.drawable.g1_in_case else R.drawable.g1_out_of_case,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenMyGlasses,
                        trailing = {
                            Text(
                                text = if (batteryPercent != null) "$batteryPercent%" else "--",
                                style = G1Type.MetricCaption,
                                color = when {
                                    batteryPercent == null -> G1Colors.TextDim
                                    batteryPercent <= 20 -> G1Colors.Alert
                                    batteryPercent <= 35 -> G1Colors.Highlight
                                    else -> G1Colors.TextSecondary
                                }
                            )
                        }
                    )
                    // Brightness and Silent Mode share My G1's slot, stacked like the reference.
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(G1Dimens.GridCardFixedHeight),
                        verticalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)
                    ) {
                        G1CompactTile(
                            label = "Brightness",
                            // The glyph itself now reports the mode: the sun-with-A mark when the
                            // glasses are on automatic brightness, the plain sun when the level is
                            // fixed. Previously both states used the auto glyph, so the tile gave no
                            // clue which mode was active.
                            icon = brightnessTileIcon(isAutoBrightness),
                            modifier = Modifier.weight(1f),
                            subtitle = brightnessTileSubtitle(
                                level = brightnessLevel.takeIf { isConnected },
                                isAuto = isAutoBrightness
                            ),
                            iconTint = if (isAutoBrightness) {
                                G1Colors.TextBright
                            } else {
                                brightnessFraction?.let {
                                    lerp(G1Colors.TextDim, G1Colors.TextBright, it)
                                } ?: G1Colors.TextDim
                            },
                            containerColor = brightnessTileColor,
                            onClick = onOpenBrightness
                        )
                        G1CompactTile(
                            label = "Silent Mode",
                            icon = "icon_silent_mode",
                            modifier = Modifier.weight(1f),
                            subtitle = if (isSilentMode) "On" else "Off",
                            iconTint = if (isSilentMode) G1Colors.Highlight else G1Colors.TextPrimary,
                            onClick = onToggleSilentMode
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                    G1GridCard(
                        label = "Quick Note",
                        icon = "icon_quick_note",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenQuickNote
                    )
                    G1GridCard(
                        label = "Translate",
                        icon = "icon_trans",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenTranslate
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                    G1GridCard(
                        label = "Navigate",
                        icon = "icon_navigate",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenNavigate
                    )
                    G1GridCard(
                        label = "Teleprompt",
                        icon = "icon_teleprompt",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenTeleprompt
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                    G1GridCard(
                        label = "Companion AI",
                        icon = "icon_ai",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenAssistant
                    )
                    G1GridCard(
                        label = "Dashboard",
                        icon = "icon_dashboard",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenDashboard
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                    G1GridCard(
                        label = "Transcribe",
                        icon = "icon_phone_voice_input",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenTranscribe
                    )
                    G1GridCard(
                        label = "Walkie Talkie",
                        icon = "icon_call",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenWalkieTalkie
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                    G1GridCard(
                        label = "YouTube",
                        icon = "icon_play",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenYouTube
                    )
                    G1GridCard(
                        label = "Gestures & Shortcuts",
                        icon = "icon_tap",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenShortcuts
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                    G1GridCard(
                        label = "Settings",
                        icon = "icon_settings",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenSettings
                    )
                    Spacer(Modifier.weight(1f))
                }
                if (developerMode) {
                    Row(horizontalArrangement = Arrangement.spacedBy(G1Dimens.Gutter)) {
                        G1GridCard(
                            label = "Text Translate",
                            icon = "icon_language",
                            modifier = Modifier.weight(1f),
                            onClick = onOpenTextTranslate
                        )
                        G1GridCard(
                            label = "Audio Lab",
                            icon = "icon_mic",
                            modifier = Modifier.weight(1f),
                            onClick = onOpenAudioLab
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun G1HomeTopBar(onMenu: () -> Unit, onSettings: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(G1Dimens.HeaderHeight)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center
        ) {
            G1Icon("icon_list", Modifier.size(24.dp), G1Colors.TextSecondary)
            Box(Modifier.size(48.dp).g1Pressable(onClick = onMenu))
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = "G1 Companion",
            style = G1Type.PageTitle,
            color = G1Colors.TextPrimary
        )
        Spacer(Modifier.weight(1f))
        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            G1Icon("icon_filter", Modifier.size(24.dp), G1Colors.TextSecondary)
            Box(Modifier.size(48.dp).g1Pressable(onClick = onSettings))
        }
    }
}

/**
 * The lens preview. Background is the dot-matrix texture recovered from the APK; the content is
 * live (clock/date) with the reference's "No Data Selected" calendar state when we have no data.
 */
@Composable
private fun HudPreviewCard(
    isConnected: Boolean,
    isConnecting: Boolean,
    batteryPercent: Int?,
    hudMap: androidx.compose.ui.graphics.ImageBitmap?,
    isNavigating: Boolean
) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            delay(30_000)
        }
    }
    val dateText = now.format(DateTimeFormatter.ofPattern("EEE, d/M", Locale.UK))
    val timeText = now.format(DateTimeFormatter.ofPattern("HH:mm"))

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1.24f)
            .background(G1Colors.SurfaceAlt, RoundedCornerShape(G1Dimens.CardRadius))
    ) {
        Image(
            painter = painterResource(
                // Resolved through G1Appearance: comparing `mode == "light"` directly was false for
                // the default "system" mode, so a light phone still got the dark HUD artwork.
                if (G1Appearance.isLight()) R.drawable.bg_home_live_light
                else R.drawable.bg_home_live_dark
            ),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 24.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = dateText, style = G1Type.RowValue, color = G1Colors.TextSecondary)
                Spacer(Modifier.height(4.dp))
                Text(text = timeText, style = G1Type.Clock, color = G1Colors.TextPrimary)
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isConnecting) {
                        G1MotionView(
                            motion = G1Motion.Loading,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        G1Icon("icon_glasses", Modifier.size(16.dp), G1Colors.TextSecondary)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when {
                            isConnecting -> "Connecting\u2026"
                            isConnected && batteryPercent != null -> "Connected \u00B7 $batteryPercent%"
                            isConnected -> "Connected"
                            else -> "Disconnected"
                        },
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary
                    )
                }
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxSize()
                    .background(G1Colors.Divider)
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                if (isNavigating && hudMap != null) {
                    // The same grey map the lens receives, so the preview matches the HUD.
                    Image(
                        bitmap = hudMap,
                        contentDescription = "HUD map preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
                    )
                } else {
                    // The dashboard only carries a map while a route is live; otherwise stay idle.
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        G1Icon(
                            name = if (isConnected) "current_position" else "icon_max_map",
                            modifier = Modifier.size(34.dp),
                            tint = if (isConnected) G1Colors.Accent else G1Colors.TextDim
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = when {
                                !isConnected -> "No map"
                                isNavigating -> "Loading map\u2026"
                                else -> "Start a route"
                            },
                            style = G1Type.RowValue,
                            color = G1Colors.TextDim
                        )
                    }
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.Bottom
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                G1Icon("icon_teleprompt", Modifier.size(16.dp), G1Colors.TextDim)
                G1Icon("icon_glasses", Modifier.size(16.dp), G1Colors.TextDim)
            }
        }
    }
}

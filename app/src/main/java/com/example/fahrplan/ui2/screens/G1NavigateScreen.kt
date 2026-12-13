package com.example.fahrplan.ui2.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fahrplan.core.G1DistanceUnit
import com.example.fahrplan.navigate.DestinationInfo
import com.example.fahrplan.navigate.NavigationCue
import com.example.fahrplan.ui2.components.G1Group
import com.example.fahrplan.ui2.components.G1GroupDivider
import com.example.fahrplan.ui2.components.G1HelperText
import com.example.fahrplan.ui2.components.G1Icon
import com.example.fahrplan.ui2.components.G1Motion
import com.example.fahrplan.ui2.components.G1MotionView
import com.example.fahrplan.ui2.components.G1PrimaryAction
import com.example.fahrplan.ui2.components.g1Pressable
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.components.G1Switch
import com.example.fahrplan.ui2.components.G1SectionHeader
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type

/**
 * Navigate, rebuilt around the live BMP map the app already renders for the G1 lens.
 *
 * The map card shows the exact heading-up mini-map bitmap that is sent to the glasses, the cue card
 * mirrors the turn instruction, and the mirror toggle + access rows are the real ones from
 * `NavigateViewModel` (Google Maps notification/accessibility access).
 */
@Composable
fun G1NavigateScreen(
    isMirrorEnabled: Boolean,
    hasNotificationAccess: Boolean,
    hasAccessibilityAccess: Boolean,
    mapStatus: String,
    miniMap: Bitmap?,
    cue: NavigationCue?,
    isDrivingZoom: Boolean,
    headingDegrees: Float,
    statusText: String,
    isOwnNavigating: Boolean,
    ownNavStatus: String?,
    detectedDestination: String?,
    resolvedDestinationAddress: String?,
    suggestions: List<DestinationInfo>,
    isSearchingSuggestions: Boolean,
    onQueryChange: (String) -> Unit,
    onSelectSuggestion: (DestinationInfo) -> Unit,
    onClearSuggestions: () -> Unit,
    onStartOwnNavigation: (String) -> Unit,
    onStopOwnNavigation: () -> Unit,
    onToggleMirror: (Boolean) -> Unit,
    onToggleZoom: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenMaps: () -> Unit,
    onBack: () -> Unit
) {
    var destinationQuery by rememberSaveable { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(detectedDestination) {
        if (!isOwnNavigating && !detectedDestination.isNullOrBlank()) {
            destinationQuery = detectedDestination
        }
    }
    LaunchedEffect(resolvedDestinationAddress) {
        if (!resolvedDestinationAddress.isNullOrBlank()) destinationQuery = resolvedDestinationAddress
    }
    G1Theme {
        G1Scaffold(title = "Navigate", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Text(
                        text = "Destination",
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(G1Colors.SurfaceAlt, RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        G1Icon(
                            name = "icon_search",
                            modifier = Modifier.size(18.dp),
                            tint = G1Colors.TextSecondary
                        )
                        Spacer(Modifier.size(10.dp))
                        BasicTextField(
                            value = destinationQuery,
                            onValueChange = {
                                destinationQuery = it
                                onQueryChange(it)
                            },
                            singleLine = true,
                            textStyle = G1Type.RowLabel.copy(color = G1Colors.TextPrimary),
                            cursorBrush = SolidColor(G1Colors.TextBright),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    keyboard?.hide()
                                    isSearchFocused = false
                                    onClearSuggestions()
                                    onStartOwnNavigation(destinationQuery)
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { isSearchFocused = it.isFocused },
                            decorationBox = { inner ->
                                if (destinationQuery.isEmpty()) {
                                    Text(
                                        text = "Search address or place",
                                        style = G1Type.RowLabel,
                                        color = G1Colors.TextDim
                                    )
                                }
                                inner()
                            }
                        )
                        if (destinationQuery.isNotEmpty()) {
                            G1Icon(
                                name = "icon_close",
                                modifier = Modifier
                                    .size(18.dp)
                                    .g1Pressable {
                                        destinationQuery = ""
                                        onQueryChange("")
                                        onClearSuggestions()
                                    },
                                tint = G1Colors.TextDim
                            )
                        }
                    }
                }

                if (isSearchFocused && (suggestions.isNotEmpty() || isSearchingSuggestions)) {
                    Spacer(Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                    ) {
                        if (isSearchingSuggestions && suggestions.isEmpty()) {
                            Row(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                G1MotionView(
                                    motion = G1Motion.Loading,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.size(10.dp))
                                Text(
                                    text = "Searching\u2026",
                                    style = G1Type.RowValue,
                                    color = G1Colors.TextSecondary
                                )
                            }
                        } else {
                            LazyColumn {
                                items(suggestions, key = { "${it.point.lat},${it.point.lon},${it.address}" }) { suggestion ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .g1Pressable {
                                                destinationQuery = suggestion.address
                                                keyboard?.hide()
                                                isSearchFocused = false
                                                onClearSuggestions()
                                                onSelectSuggestion(suggestion)
                                            }
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        G1Icon(
                                            name = "icon_pin",
                                            modifier = Modifier.size(18.dp),
                                            tint = G1Colors.Accent
                                        )
                                        Spacer(Modifier.size(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = suggestion.name,
                                                style = G1Type.RowLabel,
                                                color = G1Colors.TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = suggestion.address,
                                                style = G1Type.RowValue,
                                                color = G1Colors.TextSecondary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        G1Icon(
                                            name = "icon_navigate",
                                            modifier = Modifier.size(16.dp),
                                            tint = G1Colors.TextDim
                                        )
                                    }
                                    Spacer(
                                        Modifier
                                            .fillMaxWidth()
                                            .height(1.dp)
                                            .background(G1Colors.Divider)
                                    )
                                }
                            }
                        }
                    }
                }
                if (ownNavStatus != null) {
                    G1HelperText(ownNavStatus)
                } else if (!detectedDestination.isNullOrBlank() && !isOwnNavigating) {
                    G1HelperText("Destination from Google Maps: $detectedDestination")
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .background(G1Colors.SurfaceAlt, RoundedCornerShape(G1Dimens.CardRadius)),
                    contentAlignment = Alignment.Center
                ) {
                    if (miniMap != null) {
                        Image(
                            bitmap = miniMap.asImageBitmap(),
                            contentDescription = "Live G1 mini-map",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Medium
                        )
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            G1Icon(
                                name = "icon_navigate",
                                modifier = Modifier.size(28.dp),
                                tint = G1Colors.TextDim
                            )
                            Text(
                                text = mapStatus,
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 24.dp)
                            )
                        }
                    }
                }

                if (cue != null) {
                    Spacer(Modifier.height(12.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(horizontal = 20.dp, vertical = 16.dp)
                    ) {
                        Text(
                            text = G1NavFormat.distance(cue.distanceValue, cue.distanceUnit),
                            style = G1Type.Metric,
                            color = G1Colors.TextPrimary
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = cue.streetName,
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        val meta = G1NavFormat.cueMeta(cue.etaText, cue.remainingDistanceText)
                        if (meta.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(text = meta, style = G1Type.RowValue, color = G1Colors.TextSecondary)
                        }
                    }
                } else {
                    G1HelperText(statusText)
                }

                G1SectionHeader("Maps Mirror")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Maps Mirror",
                                style = G1Type.RowLabel,
                                color = G1Colors.TextPrimary
                            )
                            Text(
                                text = "Mirror Google Maps cues to the glasses",
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                        }
                        G1Switch(
                            checked = isMirrorEnabled,
                            onCheckedChange = onToggleMirror
                        )
                    }
                    G1GroupDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable(onClick = onToggleZoom)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Zoom",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        Text(
                            text = G1NavFormat.zoomLabel(isDrivingZoom, headingDegrees),
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                    if (!hasNotificationAccess) {
                        G1GroupDivider()
                        AccessRow(
                            label = "Notification Access",
                            action = "Grant",
                            onClick = onOpenNotificationAccess
                        )
                    }
                    if (!hasAccessibilityAccess) {
                        G1GroupDivider()
                        AccessRow(
                            label = "Accessibility Access",
                            action = "Allow",
                            onClick = onOpenAccessibility
                        )
                    }
                }
                G1HelperText(
                    "Start navigation here, or use Google Maps cue mirroring. Our navigation uses " +
                        "the exact OSRM road route and turn cues."
                )

                Spacer(Modifier.height(16.dp))
                G1PrimaryAction(
                    label = if (isOwnNavigating) "Stop navigation" else "Start navigation",
                    onClick = {
                        keyboard?.hide()
                        if (isOwnNavigating) onStopOwnNavigation()
                        else onStartOwnNavigation(destinationQuery)
                    }
                )
                Spacer(Modifier.height(10.dp))
                G1PrimaryAction(label = "Open Google Maps", onClick = onOpenMaps)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun AccessRow(label: String, action: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(G1Dimens.RowHeight)
            .g1Pressable(onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = G1Type.RowLabel, color = G1Colors.TextPrimary)
        Text(text = action, style = G1Type.RowValue, color = G1Colors.Accent)
    }
}

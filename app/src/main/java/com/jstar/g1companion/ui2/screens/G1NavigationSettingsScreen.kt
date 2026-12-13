package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.G1Switch
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/** Google Maps mirroring and navigation behaviour, kept out of the main Navigate screen. */
@Composable
fun G1NavigationSettingsScreen(
    isMirrorEnabled: Boolean,
    hasNotificationAccess: Boolean,
    hasAccessibilityAccess: Boolean,
    isDrivingZoom: Boolean,
    headingDegrees: Float,
    statusText: String,
    onToggleMirror: (Boolean) -> Unit,
    onToggleZoom: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenMaps: () -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "Navigation settings", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))

                G1SectionHeader("Google Maps Mirror")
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
                    "Reads Google Maps turn cues and the destination so the glasses can follow " +
                        "them without typing."
                )

                G1SectionHeader("Navigation")
                G1Group {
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
                            text = "Travel mode",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        Text(
                            text = G1NavFormat.zoomLabel(isDrivingZoom, headingDegrees),
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                }
                G1HelperText(statusText)

                Spacer(Modifier.height(16.dp))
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

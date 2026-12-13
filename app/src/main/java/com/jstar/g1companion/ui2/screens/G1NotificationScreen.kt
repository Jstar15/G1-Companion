package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1Switch
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/** Display-time presets offered by the notification page (seconds). */
val G1NotificationTimeouts: List<Int> = listOf(5, 10, 15, 30, 60)

fun notificationTimeoutLabel(seconds: Int): String = String.format(Locale.UK, "%ds", seconds)

/**
 * Notification settings, wired to the real 0x0D/0x0E notification protocol: auto-display, display
 * time, a live test send and clear. Requires the glasses to be connected; the rows dim otherwise.
 */
@Composable
fun G1NotificationSettingsScreen(
    isConnected: Boolean,
    autoDisplay: Boolean,
    timeoutSeconds: Int,
    isLoading: Boolean,
    statusMessage: String?,
    mirrorEnabled: Boolean,
    hasListenerAccess: Boolean,
    onSetAutoDisplay: (Boolean) -> Unit,
    onSetTimeout: (Int) -> Unit,
    onSetMirror: (Boolean) -> Unit,
    onOpenListenerSettings: () -> Unit,
    onOpenAppFilter: () -> Unit,
    enabledCategories: Set<String> = com.jstar.g1companion.notification.NotificationCategoryBucket
        .allWireValues,
    onToggleCategory: (com.jstar.g1companion.notification.NotificationCategoryBucket, Boolean) -> Unit = { _, _ -> },
    onSendTest: () -> Unit,
    onClearTest: () -> Unit,
    onBack: () -> Unit
) {
    var pickingTime by remember { mutableStateOf(false) }

    if (pickingTime) {
        G1SingleSelectScreen(
            title = "Display Time",
            options = G1NotificationTimeouts.map { notificationTimeoutLabel(it) },
            selected = notificationTimeoutLabel(timeoutSeconds),
            onSelect = { label ->
                G1NotificationTimeouts.firstOrNull { notificationTimeoutLabel(it) == label }
                    ?.let { onSetTimeout(it) }
                pickingTime = false
            },
            onBack = { pickingTime = false }
        )
        return
    }

    G1Theme {
        G1Scaffold(title = "Notification", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        G1Icon(
                            name = "os_notification_bell.png",
                            modifier = Modifier.padding(end = 16.dp).size(G1Dimens.RowIcon),
                            tint = G1Colors.TextPrimary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Notification",
                                style = G1Type.RowLabel,
                                color = G1Colors.TextPrimary
                            )
                            Text(
                                text = "Show notifications on the glasses",
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                        }
                        G1Switch(
                            checked = autoDisplay,
                            onCheckedChange = onSetAutoDisplay,
                            enabled = isConnected
                        )
                    }
                }

                G1SectionHeader("Mirroring")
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
                                text = "Mirror phone notifications",
                                style = G1Type.RowLabel,
                                color = G1Colors.TextPrimary
                            )
                            Text(
                                text = "Send other apps' notifications to the glasses",
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                        }
                        G1Switch(
                            checked = mirrorEnabled,
                            onCheckedChange = onSetMirror
                        )
                    }
                    G1GroupDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable(onClick = onOpenAppFilter)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Allowed apps",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        Text(text = "Manage", style = G1Type.RowValue, color = G1Colors.Accent)
                    }
                    if (!hasListenerAccess) {
                        G1GroupDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(G1Dimens.RowHeight)
                                .g1Pressable(onClick = onOpenListenerSettings)
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Notification access",
                                style = G1Type.RowLabel,
                                color = G1Colors.TextPrimary
                            )
                            Text(
                                text = "Grant",
                                style = G1Type.RowValue,
                                color = G1Colors.Accent
                            )
                        }
                    }
                }

                G1SectionHeader("Notification Filter")
                G1Group {
                    com.jstar.g1companion.notification.NotificationCategoryBucket.entries
                        .forEachIndexed { index, bucket ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(G1Dimens.RowHeight)
                                    .padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                G1Icon(
                                    name = bucket.icon,
                                    modifier = Modifier
                                        .padding(end = 16.dp)
                                        .size(G1Dimens.RowIcon),
                                    tint = G1Colors.TextPrimary
                                )
                                Text(
                                    text = bucket.label,
                                    style = G1Type.RowLabel,
                                    color = G1Colors.TextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                G1Switch(
                                    checked = bucket.wire in enabledCategories,
                                    onCheckedChange = { onToggleCategory(bucket, it) },
                                    enabled = mirrorEnabled
                                )
                            }
                        }
                }

                G1SectionHeader("Trigger Mode")
                G1HelperText(
                    "New notifications appear directly instead of as an icon reminder. Display Time sets " +
                        "how long they stay on the lens."
                )
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable(enabled = isConnected) { pickingTime = true }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Display Time",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        Text(
                            text = notificationTimeoutLabel(timeoutSeconds),
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                }

                G1SectionHeader("Test")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable(enabled = isConnected && !isLoading, onClick = onSendTest)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Send test notification",
                            style = G1Type.RowLabel,
                            color = if (isConnected) G1Colors.TextPrimary else G1Colors.TextDim
                        )
                        Text(
                            text = if (isLoading) "Sending" else "Send",
                            style = G1Type.RowValue,
                            color = G1Colors.Accent
                        )
                    }
                    G1GroupDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable(enabled = isConnected && !isLoading, onClick = onClearTest)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Clear notification",
                            style = G1Type.RowLabel,
                            color = if (isConnected) G1Colors.TextPrimary else G1Colors.TextDim
                        )
                        Text(
                            text = "Clear",
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                }

                if (!statusMessage.isNullOrBlank()) {
                    G1HelperText(statusMessage)
                } else {
                    G1HelperText(
                        if (isConnected) {
                            "Notifications are forwarded by the app itself; no vendor service is involved."
                        } else {
                            "Connect the glasses to change notification behaviour."
                        }
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

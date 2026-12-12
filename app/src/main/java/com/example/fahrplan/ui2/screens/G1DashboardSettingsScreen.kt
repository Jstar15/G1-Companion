package com.example.fahrplan.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.fahrplan.dashboard.DashboardConfig
import com.example.fahrplan.dashboard.DashboardDisplayMode
import com.example.fahrplan.dashboard.DashboardWidget
import com.example.fahrplan.ui2.components.G1Group
import com.example.fahrplan.ui2.components.G1HelperText
import com.example.fahrplan.ui2.components.G1Icon
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.components.G1SectionHeader
import com.example.fahrplan.ui2.components.g1Pressable
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type

/**
 * Dashboard settings, rebuilt against the reference Dashboard tile: display mode (Full / Dual /
 * Minimal), the widget shown beside the status column (QuickNote / News / Map - Stocks is not
 * cloned), and the notification panel flags that go to the lens.
 */
@Composable
fun G1DashboardSettingsScreen(
    config: DashboardConfig,
    onChange: (DashboardConfig) -> Unit,
    onOpenCalendarSettings: (() -> Unit)? = null,
    onOpenNewsSettings: (() -> Unit)? = null,
    onOpenMapSettings: (() -> Unit)? = null,
    onPreview: (() -> Unit)? = null,
    onProbeMode: ((Int) -> Unit)? = null,
    probeByte: Int? = null,
    previewStatus: String? = null,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "Dashboard", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))

                G1SectionHeader("Display Mode")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DashboardDisplayMode.entries.forEach { mode ->
                            val selected = config.mode == mode
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(56.dp)
                                    .background(
                                        if (selected) G1Colors.SelectedSegment else G1Colors.Surface,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .g1Pressable { onChange(config.copy(mode = mode)) },
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = mode.label,
                                    style = G1Type.RowValue,
                                    color = if (selected) G1Colors.TextPrimary else G1Colors.TextSecondary
                                )
                            }
                        }
                    }
                }

                G1SectionHeader("Widget Selection")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DashboardWidget.entries.forEach { widget ->
                            val selected = config.widget == widget
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(88.dp)
                                    .background(
                                        if (selected) G1Colors.SelectedSegment else G1Colors.Surface,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .g1Pressable { onChange(config.copy(widget = widget)) }
                                    .padding(vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                G1Icon(
                                    name = when (widget) {
                                        DashboardWidget.QUICK_NOTE -> "icon_quick_note"
                                        DashboardWidget.NEWS -> "icon_list"
                                        DashboardWidget.MAP -> "icon_navigate"
                                    },
                                    modifier = Modifier.size(G1Dimens.RowIcon),
                                    tint = G1Colors.TextPrimary
                                )
                                Text(
                                    text = widget.label,
                                    style = G1Type.RowValue,
                                    color = if (selected) G1Colors.TextPrimary else G1Colors.TextSecondary
                                )
                            }
                        }
                    }
                }

                if (onPreview != null) {
                    G1SectionHeader("Preview")
                    G1Group {
                        DashboardLinkRow("Send to glasses", "Send", onPreview)
                        if (onProbeMode != null) {
                            DashboardLinkRow(
                                "Try layout byte",
                                probeByte?.let { "0x%02X".format(it) } ?: "-"
                            ) { onProbeMode(probeByte ?: 0) }
                        }
                    }
                    if (!previewStatus.isNullOrBlank()) {
                        G1HelperText(previewStatus)
                    }
                }

                G1SectionHeader("Panels")
                G1Group {
                    DashboardSwitchRow(
                        label = "Calendar",
                        checked = config.calendar,
                        onToggle = { onChange(config.copy(calendar = it)) }
                    )
                    DashboardSwitchRow(
                        label = "Calls",
                        checked = config.calls,
                        onToggle = { onChange(config.copy(calls = it)) }
                    )
                    DashboardSwitchRow(
                        label = "Messages",
                        checked = config.messages,
                        onToggle = { onChange(config.copy(messages = it)) }
                    )
                    DashboardSwitchRow(
                        label = "Mail",
                        checked = config.mail,
                        onToggle = { onChange(config.copy(mail = it)) }
                    )
                }

                if (onOpenNewsSettings != null || onOpenMapSettings != null) {
                    G1SectionHeader("Widget Settings")
                    G1Group {
                        if (onOpenCalendarSettings != null) {
                            DashboardLinkRow("Calendar", "Open", onOpenCalendarSettings)
                        }
                        if (onOpenNewsSettings != null) {
                            DashboardLinkRow("News", "Open", onOpenNewsSettings)
                        }
                        if (onOpenMapSettings != null) {
                            DashboardLinkRow("Map", "Open", onOpenMapSettings)
                        }
                    }
                }

                G1HelperText(
                    "Full shows both panels; Dual and Minimal shrink the layout. The selected widget " +
                        "fills the panel that would otherwise wait on data."
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun DashboardSwitchRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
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
            color = G1Colors.TextPrimary,
            modifier = Modifier.weight(1f)
        )
        com.example.fahrplan.ui2.components.G1Switch(
            checked = checked,
            onCheckedChange = onToggle
        )
    }
}

@Composable
private fun DashboardLinkRow(label: String, value: String, onClick: () -> Unit) {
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
        Text(text = value, style = G1Type.RowValue, color = G1Colors.Accent)
    }
}

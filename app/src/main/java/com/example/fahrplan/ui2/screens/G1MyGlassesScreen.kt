package com.example.fahrplan.ui2.screens

import androidx.compose.foundation.Image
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.fahrplan.R
import com.example.fahrplan.ui2.components.G1Group
import com.example.fahrplan.ui2.components.G1GroupDivider
import com.example.fahrplan.ui2.components.G1Icon
import com.example.fahrplan.ui2.components.G1ListRow
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.components.G1SectionHeader
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type

/**
 * My G1 \u2014 the device page (reference `docs/ui-reference/04-my-g1.png`).
 *
 * The hero swaps on real device state exactly like the original: the wearing render while paired,
 * the folded/unpaired render otherwise, both lifted from the reference APK's `img/glass/g1` set.
 */
@Composable
fun G1MyGlassesScreen(
    isConnected: Boolean,
    batteryPercent: Int?,
    onBack: () -> Unit,
    onOpenDeviceInfo: (() -> Unit)?,
    onOpenHeadUp: () -> Unit,
    onOpenTouchBar: () -> Unit,
    isSilentMode: Boolean,
    onToggleSilentMode: (Boolean) -> Unit,
    caseBatteryPercent: Int? = null,
    chargingLabel: String = "Unknown",
    wearLabel: String = "Unknown"
) {
    G1Theme {
        G1Scaffold(
            title = "My G1",
            onBack = onBack,
            actionIcon = "icon_account",
            actionDescription = "Account"
        ) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(
                            if (isConnected) R.drawable.g1_wearing_dark else R.drawable.g1_unpaired_dark
                        ),
                        contentDescription = "G1 glasses",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (batteryPercent != null) "$batteryPercent%" else "--",
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary
                    )
                    Spacer(Modifier.size(8.dp))
                    G1Icon(
                        name = if (isConnected) "icon_battery_4" else "icon_battery_0",
                        modifier = Modifier.size(20.dp),
                        tint = G1Colors.TextSecondary
                    )
                }

                G1SectionHeader("Basic Info")
                G1Group {
                    G1ListRow(
                        label = "Device Info",
                        icon = "icon_detail_24",
                        showChevron = true,
                        onClick = onOpenDeviceInfo
                    )
                }

                G1SectionHeader("Status")
                G1Group {
                    G1ListRow(
                        label = "Case Battery",
                        value = caseBatteryPercent?.let { "$it%" } ?: "--",
                        showChevron = false
                    )
                    G1GroupDivider(indent = false)
                    G1ListRow(label = "Charging", value = chargingLabel, showChevron = false)
                    G1GroupDivider(indent = false)
                    G1ListRow(label = "Wear State", value = wearLabel, showChevron = false)
                }

                G1SectionHeader("Control Center")
                G1Group {
                    G1ListRow(
                        label = "HeadUp Control",
                        value = "Dashboard",
                        showChevron = true,
                        onClick = onOpenHeadUp
                    )
                    G1GroupDivider(indent = false)
                    G1ListRow(
                        label = "TouchBar Control",
                        showChevron = true,
                        onClick = onOpenTouchBar
                    )
                    G1GroupDivider(indent = false)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Silent Mode",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        androidx.compose.material3.Switch(
                            checked = isSilentMode,
                            onCheckedChange = onToggleSilentMode,
                            enabled = isConnected
                        )
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

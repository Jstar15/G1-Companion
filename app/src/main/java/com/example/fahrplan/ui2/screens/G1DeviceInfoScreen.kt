package com.example.fahrplan.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.fahrplan.ui2.components.g1Pressable
import com.example.fahrplan.ui2.components.G1Group
import com.example.fahrplan.ui2.components.G1GroupDivider
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type

/** Em dash for values we genuinely do not have; escaped so the source stays encoding-proof. */
private const val DASH = "\u2014"

/**
 * Device Info, rebuilt against `docs/ui-reference/probe/device_info.png`.
 *
 * Key/value rows for the identities we actually hold (Bluetooth name, MAC/serial, app version) and
 * a destructive Unpair row. Firmware version is not exposed by the G1 BLE protocol we implement, so
 * it renders as an em dash rather than an invented value.
 */
@Composable
fun G1DeviceInfoScreen(
    isConnected: Boolean,
    deviceName: String?,
    deviceId: String?,
    appVersion: String,
    onUnpair: () -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "Device Info", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))
                G1Group {
                    InfoRow("Device Name", deviceName ?: "Not connected", first = true)
                    InfoRow("Model Number", "Even G1")
                    InfoRow("Software Version", "V $appVersion")
                    InfoRow("Firmware Version", DASH)
                    InfoRow("Serial Number", deviceId ?: DASH)
                    InfoRow("Bluetooth MAC", formatMac(deviceId))
                }

                Spacer(Modifier.height(24.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .g1Pressable(enabled = isConnected, onClick = onUnpair)
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Text(
                        text = "Unpair Even G1",
                        style = G1Type.RowLabel,
                        color = if (isConnected) G1Colors.Alert else G1Colors.TextDim
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, first: Boolean = false) {
    if (!first) G1GroupDivider()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(G1Dimens.RowHeight)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = label,
            style = G1Type.RowLabel,
            color = G1Colors.TextPrimary,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = G1Type.RowValue,
            color = G1Colors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** G1 ids are the two stem MACs concatenated without separators. */
internal fun formatMac(id: String?): String {
    if (id.isNullOrBlank()) return DASH
    return id.chunked(2).joinToString(":")
}

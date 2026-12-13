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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/** One captured BLE event, decoupled from the logging model. */
data class G1LogRow(val time: String, val name: String)

/**
 * Event log in the G1 theme: the last 50 BLE events from the glasses, newest first, with a clear
 * action. Replaces the classic Event Monitor screen for this view.
 */
@Composable
fun G1EventLogScreen(
    rows: List<G1LogRow>,
    isConnected: Boolean,
    onClear: () -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(
            title = "Event Log",
            onBack = onBack,
            actions = {
                Text(
                    text = "Clear",
                    style = G1Type.RowValue,
                    color = if (rows.isEmpty()) G1Colors.TextDim else G1Colors.TextPrimary,
                    modifier = Modifier
                        .g1Pressable(enabled = rows.isNotEmpty(), onClick = onClear)
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                )
            }
        ) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                G1SectionHeader("Last ${rows.size} events")
                if (rows.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(20.dp)
                    ) {
                        Text(
                            text = if (isConnected) {
                                "Waiting for events\u2026 touch the glasses or open the case."
                            } else {
                                "Connect the glasses to capture events."
                            },
                            style = G1Type.RowLabel,
                            color = G1Colors.TextSecondary
                        )
                    }
                } else {
                    G1Group {
                        rows.forEachIndexed { index, row ->
                            if (index > 0) G1GroupDivider(indent = false)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(G1Dimens.RowHeight)
                                    .padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = row.time,
                                    style = G1Type.RowValue,
                                    color = G1Colors.TextSecondary
                                )
                                Text(
                                    text = row.name,
                                    style = G1Type.RowLabel,
                                    color = G1Colors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                G1HelperText(
                    "Raw device events (taps, wear, case, charging). Useful for checking gesture wiring " +
                        "or reporting a bug."
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

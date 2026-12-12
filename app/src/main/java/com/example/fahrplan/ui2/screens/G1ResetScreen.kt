package com.example.fahrplan.ui2.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.fahrplan.ui2.components.G1Group
import com.example.fahrplan.ui2.components.G1GroupDivider
import com.example.fahrplan.ui2.components.G1HelperText
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.components.G1SectionHeader
import com.example.fahrplan.ui2.components.g1Pressable
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type

/**
 * Reset Options, matching the original page's intent with only safe, proven actions.
 *
 * Deliberately has no device/firmware reset: per the Phase 2 rules the app never touches firmware, and
 * the glasses expose no factory-reset command we have verified.
 */
@Composable
fun G1ResetScreen(
    onResetShortcuts: () -> Unit,
    onClearUsage: () -> Unit,
    onClearNotes: () -> Unit,
    onClearConversations: () -> Unit,
    onClearTeleprompts: () -> Unit,
    onReplayOnboarding: () -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "Reset Options", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))

                G1SectionHeader("Settings")
                G1Group {
                    ResetRow(
                        label = "Reset shortcuts to defaults",
                        action = "Reset",
                        destructive = false,
                        onClick = onResetShortcuts
                    )
                    G1GroupDivider(indent = false)
                    ResetRow(
                        label = "Replay onboarding",
                        action = "Replay",
                        destructive = false,
                        onClick = onReplayOnboarding
                    )
                }

                G1SectionHeader("Local data")
                G1Group {
                    ResetRow(
                        label = "Clear translation usage",
                        action = "Clear",
                        destructive = true,
                        onClick = onClearUsage
                    )
                    G1GroupDivider(indent = false)
                    ResetRow(
                        label = "Clear saved notes",
                        action = "Clear",
                        destructive = true,
                        onClick = onClearNotes
                    )
                    G1GroupDivider(indent = false)
                    ResetRow(
                        label = "Clear AI conversations",
                        action = "Clear",
                        destructive = true,
                        onClick = onClearConversations
                    )
                    G1GroupDivider(indent = false)
                    ResetRow(
                        label = "Clear teleprompt scripts",
                        action = "Clear",
                        destructive = true,
                        onClick = onClearTeleprompts
                    )
                }

                G1HelperText(
                    "Only local app data is affected. Nothing here touches the glasses' firmware, " +
                        "and unpairing stays on the Device Info page."
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun ResetRow(label: String, action: String, destructive: Boolean, onClick: () -> Unit) {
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
        Text(
            text = action,
            style = G1Type.RowValue,
            color = if (destructive) G1Colors.Alert else G1Colors.TextSecondary
        )
    }
}

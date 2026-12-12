package com.example.fahrplan.ui2.screens

import androidx.compose.foundation.background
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type

/** One app row for the notification allow/block list. */
data class G1AppRow(val packageName: String, val label: String, val allowed: Boolean)

/**
 * Per-app notification filter, matching the original app's ability to pick which apps reach the
 * glasses. Only apps that have actually posted a notification are listed, so no broad package
 * visibility permission is needed.
 */
@Composable
fun G1NotifAppsScreen(
    apps: List<G1AppRow>,
    onToggle: (String, Boolean) -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "Allowed apps", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                G1SectionHeader("Apps seen so far  ${apps.size}")
                if (apps.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(20.dp)
                    ) {
                        Text(
                            text = "No apps have posted a notification yet. They appear here once they do.",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextSecondary
                        )
                    }
                } else {
                    G1Group {
                        apps.forEachIndexed { index, app ->
                            if (index > 0) G1GroupDivider(indent = false)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(G1Dimens.RowHeight)
                                    .padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = app.label,
                                    style = G1Type.RowLabel,
                                    color = G1Colors.TextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = app.allowed,
                                    onCheckedChange = { allowed -> onToggle(app.packageName, allowed) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = G1Colors.TextBright,
                                        checkedTrackColor = G1Colors.Accent,
                                        uncheckedThumbColor = G1Colors.TextSecondary,
                                        uncheckedTrackColor = G1Colors.Divider
                                    )
                                )
                            }
                        }
                    }
                }
                G1HelperText(
                    "Turn an app off to stop its notifications reaching the glasses. Everything is on " +
                        "by default."
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

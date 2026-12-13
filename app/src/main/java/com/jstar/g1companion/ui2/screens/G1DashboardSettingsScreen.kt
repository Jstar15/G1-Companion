package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import com.jstar.g1companion.dashboard.DashboardConfig
import com.jstar.g1companion.dashboard.DashboardDisplayMode
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Dashboard settings: the lens layout only. Full / Dual / Minimal map 1:1 onto the frames the
 * shipped app sends. Widget panels are not configurable here - the firmware paints them from a
 * proprietary raster we could not recover.
 */
@Composable
fun G1DashboardSettingsScreen(
    config: DashboardConfig,
    onChange: (DashboardConfig) -> Unit,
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

                G1HelperText(
                    if (config.mode == DashboardDisplayMode.MINIMAL) {
                        "Minimal shows the status panel only."
                    } else {
                        "Full shows the status panel and the dashboard widget; Dual uses the " +
                            "two-panel layout."
                    }
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

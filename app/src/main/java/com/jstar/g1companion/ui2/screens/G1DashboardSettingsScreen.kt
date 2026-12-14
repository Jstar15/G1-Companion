package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.dashboard.DashboardConfig
import com.jstar.g1companion.dashboard.DashboardDisplayMode
import com.jstar.g1companion.dashboard.DashboardNewsService
import com.jstar.g1companion.dashboard.NewsFeedSource
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1ListRow
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.G1Switch
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Dashboard settings: firmware lens layout (Full / Dual / Minimal) plus optional Head-Up News
 * Card (`0x4E`) that rotates free public news headlines whenever you look up.
 */
@Composable
fun G1DashboardSettingsScreen(
    config: DashboardConfig,
    previewHeadline: DashboardNewsService.RotatedHeadline? = null,
    isLoadingNews: Boolean = false,
    newsStatus: String? = null,
    onChange: (DashboardConfig) -> Unit,
    onNextHeadline: () -> Unit = {},
    onTestOnGlasses: () -> Unit = {},
    onBack: () -> Unit
) {
    var pickingSource by remember { mutableStateOf(false) }

    if (pickingSource) {
        G1SingleSelectScreen(
            title = "News Source",
            options = NewsFeedSource.entries.map { it.label },
            selected = config.newsSource.label,
            onSelect = { label ->
                val chosen = NewsFeedSource.entries.firstOrNull { it.label == label }
                    ?: NewsFeedSource.MIX
                onChange(config.copy(newsSource = chosen))
                pickingSource = false
            },
            onBack = { pickingSource = false }
        )
        return
    }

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

                G1SectionHeader("Head-Up News Feed")
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = G1Dimens.RowHeight)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Show news on look-up",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        G1Switch(
                            checked = config.newsEnabled,
                            onCheckedChange = { enabled ->
                                onChange(config.copy(newsEnabled = enabled))
                            }
                        )
                    }
                    G1GroupDivider()
                    G1ListRow(
                        label = "News source",
                        value = config.newsSource.label,
                        showChevron = true,
                        onClick = { pickingSource = true }
                    )
                }

                G1HelperText(
                    "Sends a fresh headline into the glasses' native right-hand Dashboard " +
                        "notification panel each time you look up (replaces the previous one so " +
                        "they never pile up)."
                )

                G1SectionHeader("Preview")
                G1Group {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isLoadingNews) {
                            Text(
                                text = "Fetching headlines…",
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                        } else if (previewHeadline != null) {
                            Text(
                                text = "${previewHeadline.item.source}  [${previewHeadline.index + 1}/${previewHeadline.total}]",
                                style = G1Type.MetricCaption,
                                color = G1Colors.TextDim
                            )
                            Text(
                                text = previewHeadline.item.title,
                                style = G1Type.RowLabel,
                                color = G1Colors.TextPrimary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (previewHeadline.item.summary.isNotBlank() &&
                                !previewHeadline.item.summary.equals(previewHeadline.item.title, ignoreCase = true)
                            ) {
                                Text(
                                    text = previewHeadline.item.summary,
                                    style = G1Type.RowValue,
                                    color = G1Colors.TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            Text(
                                text = "Tap Next to load a headline from ${config.newsSource.label}.",
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                        }

                        if (!newsStatus.isNullOrBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = newsStatus,
                                style = G1Type.MetricCaption,
                                color = G1Colors.TextSecondary
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    G1PrimaryAction(
                        label = "Next",
                        enabled = !isLoadingNews,
                        modifier = Modifier.weight(1f),
                        onClick = onNextHeadline
                    )
                    G1PrimaryAction(
                        label = "Test on Glasses",
                        enabled = !isLoadingNews,
                        modifier = Modifier.weight(1f),
                        onClick = onTestOnGlasses
                    )
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

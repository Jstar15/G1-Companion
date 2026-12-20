package com.jstar.g1companion.ui2.screens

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
import com.jstar.g1companion.dashboard.DashboardStocksService
import com.jstar.g1companion.dashboard.DashboardWidget
import com.jstar.g1companion.dashboard.NewsFeedSource
import com.jstar.g1companion.dashboard.NewsRotationInterval
import com.jstar.g1companion.dashboard.StockWatchlist
import com.jstar.g1companion.dashboard.WeatherSnapshot
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1ListRow
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

private enum class DashboardPicker { NewsSource, NewsRotation, StockWatchlist, TempUnit, TimeFormat }

/**
 * Dashboard settings matching the Even Realities Dashboard layout:
 * - Display Mode (Full / Minimal)
 * - Clock & Weather Sync (`0x06 0x16`)
 * - Widget Selection (Weather / News / Stocks) with native Even icons
 * - All three widgets write cleanly into the native right-hand `0x1E` panel (zero overlays)
 */
@Composable
fun G1DashboardSettingsScreen(
    config: DashboardConfig,
    previewHeadline: DashboardNewsService.RotatedHeadline? = null,
    previewWeather: WeatherSnapshot? = null,
    previewStock: DashboardStocksService.RotatedQuote? = null,
    isLoadingNews: Boolean = false,
    widgetStatus: String? = null,
    clockSyncStatus: String? = null,
    isSyncingClock: Boolean = false,
    onChange: (DashboardConfig) -> Unit,
    onSyncClockWeather: () -> Unit = {},
    onNextHeadline: () -> Unit = {},
    onTestNewsOnGlasses: () -> Unit = {},
    onRefreshWeather: () -> Unit = {},
    onTestWeatherOnGlasses: () -> Unit = {},
    onNextStock: () -> Unit = {},
    onTestStockOnGlasses: () -> Unit = {},
    onBack: () -> Unit
) {
    var activePicker by remember { mutableStateOf<DashboardPicker?>(null) }

    when (activePicker) {
        DashboardPicker.NewsSource -> {
            G1SingleSelectScreen(
                title = "News Source",
                options = NewsFeedSource.entries.map { it.label },
                selected = config.newsSource.label,
                onSelect = { label ->
                    val chosen = NewsFeedSource.entries.firstOrNull { it.label == label }
                        ?: NewsFeedSource.MIX
                    onChange(config.copy(newsSource = chosen))
                    activePicker = null
                },
                onBack = { activePicker = null }
            )
            return
        }
        DashboardPicker.NewsRotation -> {
            G1SingleSelectScreen(
                title = "Auto-Change Interval",
                options = NewsRotationInterval.entries.map { it.label },
                selected = config.newsRotation.label,
                onSelect = { label ->
                    val chosen = NewsRotationInterval.entries.firstOrNull { it.label == label }
                        ?: NewsRotationInterval.LOOK_UP_ONLY
                    onChange(config.copy(newsRotation = chosen))
                    activePicker = null
                },
                onBack = { activePicker = null }
            )
            return
        }
        DashboardPicker.StockWatchlist -> {
            G1SingleSelectScreen(
                title = "Watchlist",
                options = StockWatchlist.entries.map { it.label },
                selected = config.stockWatchlist.label,
                onSelect = { label ->
                    val chosen = StockWatchlist.entries.firstOrNull { it.label == label }
                        ?: StockWatchlist.MIX
                    onChange(config.copy(stockWatchlist = chosen))
                    activePicker = null
                },
                onBack = { activePicker = null }
            )
            return
        }
        DashboardPicker.TempUnit -> {
            G1SingleSelectScreen(
                title = "Temperature Unit",
                options = com.jstar.g1companion.dashboard.DashboardTempUnit.entries.map { it.label },
                selected = config.tempUnit.label,
                onSelect = { label ->
                    val chosen = com.jstar.g1companion.dashboard.DashboardTempUnit.entries
                        .firstOrNull { it.label == label }
                        ?: com.jstar.g1companion.dashboard.DashboardTempUnit.CELSIUS
                    onChange(config.copy(tempUnit = chosen))
                    activePicker = null
                },
                onBack = { activePicker = null }
            )
            return
        }
        DashboardPicker.TimeFormat -> {
            G1SingleSelectScreen(
                title = "Time Format",
                options = com.jstar.g1companion.dashboard.DashboardTimeFormat.entries.map { it.label },
                selected = config.timeFormat.label,
                onSelect = { label ->
                    val chosen = com.jstar.g1companion.dashboard.DashboardTimeFormat.entries
                        .firstOrNull { it.label == label }
                        ?: com.jstar.g1companion.dashboard.DashboardTimeFormat.AUTO
                    onChange(config.copy(timeFormat = chosen))
                    activePicker = null
                },
                onBack = { activePicker = null }
            )
            return
        }
        null -> Unit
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

                G1SectionHeader("Clock & Weather Sync")
                G1Group {
                    G1ListRow(
                        label = "Time format",
                        value = config.timeFormat.label,
                        showChevron = true,
                        onClick = { activePicker = DashboardPicker.TimeFormat }
                    )
                    G1GroupDivider()
                    G1ListRow(
                        label = "Temperature unit",
                        value = config.tempUnit.label,
                        showChevron = true,
                        onClick = { activePicker = DashboardPicker.TempUnit }
                    )
                }
                Spacer(Modifier.height(10.dp))
                G1PrimaryAction(
                    label = if (isSyncingClock) "Syncing…" else "Sync Clock & Weather to Glasses",
                    enabled = !isSyncingClock,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onSyncClockWeather
                )
                if (!clockSyncStatus.isNullOrBlank()) {
                    G1HelperText(clockSyncStatus)
                }

                if (config.mode != DashboardDisplayMode.MINIMAL) {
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
                                            DashboardWidget.WEATHER -> "os_sunny"
                                            DashboardWidget.NEWS -> "icon_news"
                                            DashboardWidget.STOCKS -> "icon_stock"
                                        },
                                        modifier = Modifier.size(G1Dimens.RowIcon),
                                        tint = if (selected) G1Colors.TextPrimary else G1Colors.TextSecondary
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

                    when (config.widget) {
                        DashboardWidget.NEWS -> {
                            G1SectionHeader("News Feed")
                            G1Group {
                                G1ListRow(
                                    label = "News source",
                                    icon = "icon_news",
                                    value = config.newsSource.label,
                                    showChevron = true,
                                    onClick = { activePicker = DashboardPicker.NewsSource }
                                )
                                G1GroupDivider()
                                G1ListRow(
                                    label = "Auto-change",
                                    value = config.newsRotation.label,
                                    showChevron = true,
                                    onClick = { activePicker = DashboardPicker.NewsRotation }
                                )
                            }

                            G1HelperText(
                                "Writes live headlines into the glasses' right-hand panel on look-up" +
                                    if (config.newsRotation.seconds > 0) {
                                        " and automatically cycles ${config.newsRotation.label.lowercase()}."
                                    } else {
                                        "."
                                    }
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

                                    if (!widgetStatus.isNullOrBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = widgetStatus,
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
                                    label = "Send to Glasses",
                                    enabled = !isLoadingNews,
                                    modifier = Modifier.weight(1f),
                                    onClick = onTestNewsOnGlasses
                                )
                            }
                        }

                        DashboardWidget.STOCKS -> {
                            G1SectionHeader("Stocks")
                            G1Group {
                                G1ListRow(
                                    label = "Watchlist",
                                    icon = "icon_stock",
                                    value = config.stockWatchlist.label,
                                    showChevron = true,
                                    onClick = { activePicker = DashboardPicker.StockWatchlist }
                                )
                                G1GroupDivider()
                                G1ListRow(
                                    label = "Auto-change",
                                    value = config.newsRotation.label,
                                    showChevron = true,
                                    onClick = { activePicker = DashboardPicker.NewsRotation }
                                )
                            }

                            G1HelperText(
                                "Writes live market quotes into the glasses' right-hand panel on " +
                                    "look-up" +
                                    if (config.newsRotation.seconds > 0) {
                                        " and automatically cycles ${config.newsRotation.label.lowercase()}."
                                    } else {
                                        "."
                                    }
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
                                            text = "Fetching quotes…",
                                            style = G1Type.RowValue,
                                            color = G1Colors.TextSecondary
                                        )
                                    } else if (previewStock != null) {
                                        Text(
                                            text = previewStock.quote.quickNoteTitle(
                                                previewStock.index,
                                                previewStock.total
                                            ),
                                            style = G1Type.RowLabel,
                                            color = G1Colors.TextPrimary
                                        )
                                        Text(
                                            text = previewStock.quote.quickNoteBody(),
                                            style = G1Type.RowValue,
                                            color = G1Colors.TextSecondary
                                        )
                                    } else {
                                        Text(
                                            text = "Tap Next to load quotes for ${config.stockWatchlist.label}.",
                                            style = G1Type.RowValue,
                                            color = G1Colors.TextSecondary
                                        )
                                    }

                                    if (!widgetStatus.isNullOrBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = widgetStatus,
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
                                    onClick = onNextStock
                                )
                                G1PrimaryAction(
                                    label = "Send to Glasses",
                                    enabled = !isLoadingNews,
                                    modifier = Modifier.weight(1f),
                                    onClick = onTestStockOnGlasses
                                )
                            }
                        }

                        DashboardWidget.WEATHER -> {
                            G1SectionHeader("Live Weather")
                            G1Group {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isLoadingNews) {
                                        Text(
                                            text = "Fetching local weather…",
                                            style = G1Type.RowValue,
                                            color = G1Colors.TextSecondary
                                        )
                                    } else if (previewWeather != null) {
                                        Text(
                                            text = previewWeather.quickNoteTitle(),
                                            style = G1Type.RowLabel,
                                            color = G1Colors.TextPrimary
                                        )
                                        Text(
                                            text = previewWeather.quickNoteBody(),
                                            style = G1Type.RowValue,
                                            color = G1Colors.TextSecondary
                                        )
                                    } else {
                                        Text(
                                            text = "Tap Refresh to load local weather (no API key needed).",
                                            style = G1Type.RowValue,
                                            color = G1Colors.TextSecondary
                                        )
                                    }

                                    if (!widgetStatus.isNullOrBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = widgetStatus,
                                            style = G1Type.MetricCaption,
                                            color = G1Colors.TextSecondary
                                        )
                                    }
                                }
                            }

                            G1HelperText(
                                "Writes live local weather into the glasses' right-hand panel on " +
                                    "connect and refreshes automatically when you look up."
                            )

                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                G1PrimaryAction(
                                    label = "Refresh",
                                    enabled = !isLoadingNews,
                                    modifier = Modifier.weight(1f),
                                    onClick = onRefreshWeather
                                )
                                G1PrimaryAction(
                                    label = "Send to Glasses",
                                    enabled = !isLoadingNews,
                                    modifier = Modifier.weight(1f),
                                    onClick = onTestWeatherOnGlasses
                                )
                            }
                        }
                    }
                } else {
                    G1HelperText("Minimal shows the status panel only.")
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

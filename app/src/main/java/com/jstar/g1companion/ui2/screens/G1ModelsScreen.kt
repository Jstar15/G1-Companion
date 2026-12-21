package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * One model row, decoupled from the downloader view-model type.
 *
 * [name] stays the downloader's key (the archive file name) because that is what `onDownload`
 * round-trips; [label] is what the user reads, so an offline bundle can show its model name
 * ("Offline Spanish (Parakeet TDT 0.6B ONNX)") instead of `sherpa-onnx-...tar.bz2`.
 */
data class G1ModelRow(
    val name: String,
    val detail: String,
    val isDownloaded: Boolean,
    val progress: Float,
    val isDownloading: Boolean,
    val label: String = name
)

/** `78%` style label or `Ready` / `Download`. */
fun modelStatusLabel(row: G1ModelRow): String = when {
    row.isDownloaded -> "Ready"
    row.isDownloading && row.progress >= 1f -> "Installing\u2026"
    row.isDownloading -> "${(row.progress * 100).toInt()}%"
    else -> "Download"
}

/**
 * Models screen in the G1 theme: one row per speech/translation model with its size, state and a tap
 * to download. Replaces the classic Downloader screen behind Settings -> Speech Models.
 */
@Composable
fun G1ModelsScreen(
    rows: List<G1ModelRow>,
    onDownload: (String) -> Unit,
    onDownloadAll: () -> Unit,
    onBack: () -> Unit,
    translationPacks: List<G1LanguagePackRow> = emptyList(),
    downloadedPackCount: Int = translationPacks.count { it.isDownloaded },
    onDownloadTranslationPack: (String) -> Unit = {},
    onOpenAllPacks: (() -> Unit)? = null
) {
    val ready = rows.count { it.isDownloaded }

    G1Theme {
        G1Scaffold(
            title = "Models",
            onBack = onBack,
            actions = {
                Text(
                    text = "All",
                    style = G1Type.RowValue,
                    color = G1Colors.TextPrimary,
                    modifier = Modifier
                        .g1Pressable(onClick = onDownloadAll)
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                )
            }
        ) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                G1SectionHeader("Installed  $ready / ${rows.size}")
                G1Group {
                    rows.forEachIndexed { index, row ->
                        if (index > 0) G1GroupDivider(indent = false)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .g1Pressable(enabled = !row.isDownloaded && !row.isDownloading) {
                                    onDownload(row.name)
                                }
                                .padding(horizontal = 20.dp, vertical = 14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = row.label,
                                        style = G1Type.RowLabel,
                                        color = G1Colors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = row.detail,
                                        style = G1Type.RowValue,
                                        color = G1Colors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = modelStatusLabel(row),
                                    style = G1Type.RowValue,
                                    color = when {
                                        row.isDownloaded -> G1Colors.Success
                                        row.isDownloading -> G1Colors.TextPrimary
                                        else -> G1Colors.Accent
                                    }
                                )
                            }
                            if (row.isDownloading) {
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { row.progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp),
                                    color = G1Colors.TextPrimary,
                                    trackColor = G1Colors.Divider
                                )
                            }
                        }
                    }
                }
                G1SectionHeader("Google Offline translation  $downloadedPackCount installed")
                G1Group {
                    translationPacks.forEachIndexed { index, row ->
                        if (index > 0) G1GroupDivider(indent = false)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = G1Dimens.RowHeight)
                                .g1Pressable(
                                    enabled = !row.isDownloaded && !row.isDownloading
                                ) { onDownloadTranslationPack(row.appCode) }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = row.name,
                                    style = G1Type.RowLabel,
                                    color = G1Colors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = row.appCode.uppercase(),
                                    style = G1Type.MetricCaption,
                                    color = G1Colors.TextSecondary
                                )
                            }
                            Text(
                                text = languagePackLabel(row),
                                style = G1Type.RowValue,
                                color = when {
                                    row.isDownloaded -> G1Colors.Success
                                    row.isDownloading -> G1Colors.TextSecondary
                                    else -> G1Colors.Accent
                                }
                            )
                        }
                    }
                    if (onOpenAllPacks != null) {
                        if (translationPacks.isNotEmpty()) G1GroupDivider(indent = false)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = G1Dimens.RowHeight)
                                .g1Pressable { onOpenAllPacks.invoke() }
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "All language packs",
                                style = G1Type.RowLabel,
                                color = G1Colors.TextPrimary
                            )
                            G1Icon(
                                name = "icon_s_arrow_right",
                                modifier = Modifier.size(G1Dimens.Chevron),
                                tint = G1Colors.TextSecondary
                            )
                        }
                    }
                }
                G1HelperText(
                    "Google Offline translates on the phone. Install the pack for each language in " +
                        "your pair; no API key is needed afterwards."
                )
                G1HelperText(
                    "Models download in the background and are stored on the phone; nothing is fetched " +
                        "from a vendor service."
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** Masked preview of a stored API key: `sk-...6dc9`. */
fun maskApiKey(key: String): String {
    val trimmed = key.trim()
    if (trimmed.isEmpty()) return "Not set"
    val prefix = trimmed.take(3)
    val suffix = trimmed.takeLast(4)
    return "$prefix...$suffix"
}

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/** One ML Kit translation pack. [appCode] is our language code (`nl`), not the ML Kit code. */
data class G1LanguagePackRow(
    val name: String,
    val appCode: String,
    val isDownloaded: Boolean,
    val isDownloading: Boolean
)

fun languagePackLabel(row: G1LanguagePackRow): String = when {
    row.isDownloaded -> "Ready"
    row.isDownloading -> "Downloading\u2026"
    else -> "Download"
}

/**
 * Google Offline (ML Kit) language packs: the on-device translation counterpart to the ONNX ASR
 * models. A pair needs both packs before Engage can start without a cloud key.
 */
@Composable
fun G1TranslationPacksScreen(
    rows: List<G1LanguagePackRow>,
    errorMessage: String? = null,
    onDownload: (String) -> Unit,
    onBack: () -> Unit
) {
    val ready = rows.count { it.isDownloaded }

    G1Theme {
        G1Scaffold(title = "Offline Translation", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                G1HelperText(
                    "Google Offline translates entirely on the phone. Download the pack for each " +
                        "language you use; no API key or network is needed afterwards."
                )
                if (errorMessage != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = errorMessage,
                        style = G1Type.RowValue,
                        color = G1Colors.Alert,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }

                G1SectionHeader("Language packs  $ready / ${rows.size}")
                G1Group {
                    rows.forEachIndexed { index, row ->
                        if (index > 0) G1GroupDivider(indent = false)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = G1Dimens.RowHeight)
                                .g1Pressable(
                                    enabled = !row.isDownloaded && !row.isDownloading
                                ) { onDownload(row.appCode) }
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
                }
                G1HelperText("Packs come from Google Play services and stay on this phone.")
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

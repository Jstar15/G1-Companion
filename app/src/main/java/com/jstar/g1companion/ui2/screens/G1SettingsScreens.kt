package com.jstar.g1companion.ui2.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1Switch
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/** One row of a per-feature settings page (reference `/settings/common_single_select` pattern). */
data class G1SettingRow(
    val label: String,
    val value: String? = null,
    val icon: String? = null,
    val switchValue: Boolean? = null,
    val switchEnabled: Boolean = true,
    val onClick: (() -> Unit)? = null,
    val onToggle: ((Boolean) -> Unit)? = null
)

/**
 * Per-feature settings page: a titled screen whose groups list `label value ` rows.
 * Mirrors the reference's feature-settings pages (e.g. Translate HeadUp Display / Voice Input).
 */
@Composable
fun G1FeatureSettingsScreen(
    title: String,
    sections: List<Pair<String, List<G1SettingRow>>>,
    onBack: () -> Unit,
    /**
     * Optional closing note rendered under the last group (About / independence disclaimer, or a
     * "this opens a system screen" hint).
     */
    footnote: String? = null
) {
    G1Theme {
        G1Scaffold(title = title, onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                sections.forEach { (header, rows) ->
                    G1SectionHeader(header)
                    G1Group {
                        rows.forEachIndexed { index, row ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(G1Dimens.RowHeight)
                                    .then(
                                        if (row.onClick != null) Modifier.g1Pressable(onClick = row.onClick)
                                        else Modifier
                                    )
                                    .padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (row.icon != null) {
                                    G1Icon(
                                        name = row.icon,
                                        modifier = Modifier.size(G1Dimens.RowIcon),
                                        tint = G1Colors.TextPrimary
                                    )
                                }
                                Text(
                                    text = row.label,
                                    style = G1Type.RowLabel,
                                    color = G1Colors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (row.value != null) {
                                    Text(
                                        text = row.value,
                                        style = G1Type.RowValue,
                                        color = G1Colors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                                if (row.switchValue != null && row.onToggle != null) {
                                    G1Switch(
                                        checked = row.switchValue,
                                        onCheckedChange = row.onToggle,
                                        enabled = row.switchEnabled
                                    )
                                } else if (row.onClick != null) {
                                    G1Icon(
                                        name = "icon_s_arrow_right",
                                        modifier = Modifier.size(G1Dimens.Chevron),
                                        tint = G1Colors.TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
                if (footnote != null) {
                    Spacer(Modifier.height(G1Dimens.GroupGap))
                    G1HelperText(footnote)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/**
 * Single-select list in the reference's style: full-width rows, the active option carrying a tick
 * on the right. Used for picking the translation model / speech model.
 */
@Composable
fun G1SingleSelectScreen(
    title: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    onBack: () -> Unit,
    subtitleFor: ((String) -> String?)? = null
) {
    G1Theme {
        G1Scaffold(title = title, onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))
                G1Group {
                    options.forEachIndexed { index, option ->
                        if (index > 0) G1GroupDivider(indent = false)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(G1Dimens.RowHeight)
                                .g1Pressable { onSelect(option) }
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val subtitle = subtitleFor?.invoke(option)
                            if (subtitle.isNullOrBlank()) {
                                Text(
                                    text = option,
                                    style = G1Type.RowLabel,
                                    color = G1Colors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = option,
                                        style = G1Type.RowLabel,
                                        color = G1Colors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = subtitle,
                                        style = G1Type.RowValue,
                                        color = G1Colors.TextSecondary
                                    )
                                }
                            }
                            if (option == selected) {
                                G1Icon(
                                    name = "icon_checkmark",
                                    modifier = Modifier.size(20.dp),
                                    tint = G1Colors.TextPrimary
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}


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
import com.example.fahrplan.ui2.components.G1Group
import com.example.fahrplan.ui2.components.G1GroupDivider
import com.example.fahrplan.ui2.components.G1Icon
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.components.G1SectionHeader
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type

/** One row of a per-feature settings page (reference `/settings/common_single_select` pattern). */
data class G1SettingRow(
    val label: String,
    val value: String? = null,
    val icon: String? = null,
    val switchValue: Boolean? = null,
    val onClick: (() -> Unit)? = null,
    val onToggle: ((Boolean) -> Unit)? = null
)

/**
 * Per-feature settings page: a titled screen whose groups list `label \u00C3\u00A2\u00E2\u20AC\u00A0\u00E2\u20AC\u2122 value \u00C3\u00A2\u00E2\u201A\u00AC\u00C2\u00BA` rows.
 * Mirrors the reference's feature-settings pages (e.g. Translate \u00C3\u00A2\u00E2\u20AC\u00A0\u00E2\u20AC\u2122 HeadUp Display / Voice Input).
 */
@Composable
fun G1FeatureSettingsScreen(
    title: String,
    sections: List<Pair<String, List<G1SettingRow>>>,
    onBack: () -> Unit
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
                            if (index > 0) G1GroupDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(G1Dimens.RowHeight)
                                    .then(
                                        if (row.onClick != null) Modifier.clickable(onClick = row.onClick)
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
                                    androidx.compose.material3.Switch(
                                        checked = row.switchValue,
                                        onCheckedChange = row.onToggle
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
    onBack: () -> Unit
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
                                .clickable { onSelect(option) }
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = option,
                                style = G1Type.RowLabel,
                                color = G1Colors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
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


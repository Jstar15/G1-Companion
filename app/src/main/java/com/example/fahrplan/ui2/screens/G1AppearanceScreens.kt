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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.fahrplan.ui2.components.g1Pressable
import com.example.fahrplan.ui2.components.G1Group
import com.example.fahrplan.ui2.components.G1GroupDivider
import com.example.fahrplan.ui2.components.G1HelperText
import com.example.fahrplan.ui2.components.G1Icon
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.components.G1SectionHeader
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type

/** The three theme options the reference offers, mapped onto our stored `theme_mode` values. */
val G1ThemeOptions: List<Pair<String, String>> = listOf(
    "system" to "Automatic",
    "light" to "Bright Mode",
    "dark" to "Dark Mode"
)

/**
 * Theme settings, rebuilt against `docs/ui-reference/probe/settings_theme.png`:
 * three full-width rows with a leading tick on the active option.
 */
@Composable
fun G1ThemeSettingsScreen(
    selectedMode: String,
    onSelect: (String) -> Unit,
    onBack: () -> Unit
) {
    G1Theme {
        G1Scaffold(title = "Theme", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))
                G1Group {
                    G1ThemeOptions.forEachIndexed { index, (mode, label) ->
                        if (index > 0) G1GroupDivider(indent = false)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(G1Dimens.RowHeight)
                                .g1Pressable { onSelect(mode) }
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = label,
                                style = G1Type.RowLabel,
                                color = G1Colors.TextPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            if (mode == selectedMode) {
                                G1Icon(
                                    name = "icon_checkmark",
                                    modifier = Modifier.size(20.dp),
                                    tint = G1Colors.TextPrimary
                                )
                            }
                        }
                    }
                }
                G1HelperText("Automatic follows the phone's appearance setting.")
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

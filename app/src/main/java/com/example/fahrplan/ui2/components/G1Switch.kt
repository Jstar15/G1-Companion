package com.example.fahrplan.ui2.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.fahrplan.ui2.theme.G1Colors

/**
 * The reference toggle: a compact pill that fills pale yellow (`Highlight`) when on and a muted grey
 * track when off, with a bright knob. Material's default blue is the single most obvious colour
 * mismatch on our settings pages.
 */
@Composable
fun G1Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier.size(width = 46.dp, height = 26.dp),
        colors = SwitchDefaults.colors(
            checkedThumbColor = G1Colors.TextBright,
            checkedTrackColor = G1Colors.Highlight,
            checkedBorderColor = G1Colors.Highlight,
            uncheckedThumbColor = G1Colors.TextSecondary,
            uncheckedTrackColor = G1Colors.Divider,
            uncheckedBorderColor = G1Colors.Divider,
            disabledCheckedThumbColor = G1Colors.TextDim,
            disabledCheckedTrackColor = G1Colors.Divider,
            disabledUncheckedThumbColor = G1Colors.TextDim,
            disabledUncheckedTrackColor = G1Colors.SurfaceAlt
        )
    )
}

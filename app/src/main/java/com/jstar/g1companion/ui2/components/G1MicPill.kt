package com.jstar.g1companion.ui2.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Type

/** Compact "which mic is live" pill; tap it to open the microphone picker. */
@Composable
fun G1MicPill(
    label: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
            .then(if (onClick != null) Modifier.g1Pressable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        G1Icon(name = "icon_mic", modifier = Modifier.size(18.dp), tint = G1Colors.TextSecondary)
        Text(
            text = label,
            style = G1Type.RowValue,
            color = G1Colors.TextSecondary
        )
    }
}

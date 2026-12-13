package com.jstar.g1companion.ui2.components

import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Type

/** 13 sp muted group header with the reference's 24 dp breathing room above it. */
@Composable
fun G1SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = G1Type.SectionHeader,
        color = G1Colors.TextSecondary,
        modifier = modifier.padding(top = G1Dimens.SectionGap, bottom = 10.dp, start = 4.dp)
    )
}

/**
 * Card container that groups rows the darker `#232323` surface on the `#2A2A2A` page.
 */
@Composable
fun G1Group(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
    ) {
        content()
    }
}

/**
 * One list row: optional 24 dp monoline icon, label, optional trailing value and chevron.
 * Height 56 dp, hairline divider handled by the caller via [G1GroupDivider].
 */
@Composable
fun G1ListRow(
    label: String,
    modifier: Modifier = Modifier,
    icon: String? = null,
    value: String? = null,
    showChevron: Boolean = false,
    destructive: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val labelColor = if (destructive) G1Colors.Alert else G1Colors.TextPrimary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = G1Dimens.RowHeight)
            .then(if (onClick != null) Modifier.g1Pressable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (icon != null) {
            G1Icon(
                name = icon,
                modifier = Modifier.size(G1Dimens.RowIcon),
                tint = if (destructive) G1Colors.Alert else G1Colors.TextPrimary
            )
        }
        Text(
            text = label,
            style = G1Type.RowLabel,
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (value != null) {
            Text(text = value, style = G1Type.RowValue, color = G1Colors.TextSecondary)
        }
        if (showChevron) {
            G1Icon(
                name = "icon_s_arrow_right",
                modifier = Modifier.size(G1Dimens.Chevron),
                tint = G1Colors.TextSecondary
            )
        }
    }
}

/** Hairline between rows inside a group (indented to the text, as in the reference). */
@Composable
fun G1GroupDivider(indent: Boolean = true) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .padding(start = if (indent) 20.dp else 0.dp)
            .background(G1Colors.Divider)
    )
}

/**
 * One tile of the two-column home grid: label bottom-left, 24 dp icon top-left, flat card.
 */
@Composable
fun G1GridCard(
    label: String,
    icon: String,
    modifier: Modifier = Modifier,
    artworkRes: Int? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    Box(
        modifier = modifier
            .height(G1Dimens.GridCardFixedHeight)
            .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
            .clip(RoundedCornerShape(G1Dimens.CardRadius))
            .then(if (onClick != null) Modifier.g1Pressable(onClick = onClick) else Modifier)
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
            if (artworkRes != null) {
                // Product-card layout (reference "My G1"): label and status on top, artwork below.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = label, style = G1Type.CardLabel, color = G1Colors.TextPrimary)
                    Spacer(Modifier.weight(1f))
                    trailing?.invoke()
                }
                Image(
                    painter = painterResource(artworkRes),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.BottomCenter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            } else {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    G1Icon(
                        name = icon,
                        modifier = Modifier.size(G1Dimens.IconDefault),
                        tint = G1Colors.TextPrimary
                    )
                    Spacer(Modifier.weight(1f))
                    trailing?.invoke()
                }
                Spacer(Modifier.weight(1f))
                Text(text = label, style = G1Type.CardLabel, color = G1Colors.TextPrimary)
            }
        }
    }
}

/**
 * Half-height tile used when two shortcuts share one grid cell (reference: Brightness above
 * Silent Mode). A second line carries live state (brightness %, On/Off) and an optional glyph
 * (the padlock when brightness is locked to auto).
 */
@Composable
fun G1CompactTile(
    label: String,
    icon: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleIcon: String? = null,
    iconTint: Color = G1Colors.TextPrimary,
    containerColor: Color = G1Colors.Surface,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(containerColor, RoundedCornerShape(G1Dimens.CardRadius))
            .clip(RoundedCornerShape(G1Dimens.CardRadius))
            .g1Pressable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            G1Icon(
                name = icon,
                modifier = Modifier.size(22.dp),
                tint = iconTint
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = label,
                    style = G1Type.WheelRow,
                    color = G1Colors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null || subtitleIcon != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (subtitleIcon != null) {
                            G1Icon(
                                name = subtitleIcon,
                                modifier = Modifier.size(12.dp),
                                tint = G1Colors.TextSecondary
                            )
                        }
                        if (subtitle != null) {
                            Text(
                                text = subtitle,
                                style = G1Type.MetricCaption,
                                color = G1Colors.TextSecondary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Full-width primary action (`Engage`), flat card surface with 48 dp height. */
@Composable
fun G1PrimaryAction(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(
                if (enabled) G1Colors.Surface else G1Colors.Surface.copy(alpha = 0.6f),
                RoundedCornerShape(G1Dimens.ButtonRadius)
            )
            .g1Pressable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = G1Type.RowLabel,
            color = if (enabled) G1Colors.TextPrimary else G1Colors.TextDim
        )
    }
}

/** Compact destructive/secondary action that sits to the right of a primary button. */
@Composable
fun G1ClearAction(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .size(52.dp)
            .background(
                if (enabled) G1Colors.Surface else G1Colors.Surface.copy(alpha = 0.6f),
                RoundedCornerShape(G1Dimens.ButtonRadius)
            )
            .g1Pressable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        G1Icon(
            name = "icon_delete",
            modifier = Modifier.size(20.dp),
            tint = if (enabled) G1Colors.TextSecondary else G1Colors.TextDim
        )
    }
}

/** Small helper copy under groups (`To use the phone's microphone\u2026`). */
@Composable
fun G1HelperText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = G1Type.Helper,
        color = G1Colors.TextSecondary,
        modifier = modifier.padding(horizontal = 4.dp, vertical = 4.dp)
    )
}


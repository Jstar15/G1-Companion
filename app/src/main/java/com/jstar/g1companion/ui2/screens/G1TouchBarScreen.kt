package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.R
import com.jstar.g1companion.core.G1ShortcutAction
import com.jstar.g1companion.core.G1ShortcutTrigger
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1Group
import com.jstar.g1companion.ui2.components.G1GroupDivider
import com.jstar.g1companion.ui2.components.G1HelperText
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.G1SectionHeader
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * TouchBar Control, rebuilt against `docs/ui-reference/probe/touchbar_control.png`.
 *
 * Guide (their own onboarding photograph) \u2192 Customization (our three configurable triggers, each
 * opening a single-select of its allowed actions) \u2192 Default (read-only mapping table).
 */
@Composable
fun G1TouchBarScreen(
    actionFor: (G1ShortcutTrigger) -> G1ShortcutAction,
    onSetAction: (G1ShortcutTrigger, G1ShortcutAction) -> Unit,
    onResetDefaults: () -> Unit,
    onBack: () -> Unit
) {
    var editing by remember { mutableStateOf<G1ShortcutTrigger?>(null) }

    val trigger = editing
    if (trigger != null) {
        G1SingleSelectScreen(
            title = trigger.title,
            options = trigger.allowedActions.map { it.label },
            selected = actionFor(trigger).label,
            onSelect = { label ->
                trigger.allowedActions.firstOrNull { it.label == label }?.let { onSetAction(trigger, it) }
                editing = null
            },
            onBack = { editing = null }
        )
        return
    }

    G1Theme {
        G1Scaffold(title = "TouchBar Control", onBack = onBack) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                G1SectionHeader("Guide")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.73f)
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius)),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Image(
                        painter = painterResource(R.drawable.touchbar_guide),
                        contentDescription = "TouchBar gesture guide",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Text(
                        text = "Double Tap",
                        style = G1Type.RowLabel,
                        color = G1Colors.TextBright,
                        modifier = Modifier.padding(bottom = 20.dp)
                    )
                }

                G1SectionHeader("Customization")
                G1Group {
                    G1ShortcutTrigger.entries.forEachIndexed { index, t ->
                        if (index > 0) G1GroupDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(G1Dimens.RowHeight)
                                .g1Pressable { editing = t }
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = t.title,
                                style = G1Type.RowLabel,
                                color = G1Colors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = actionFor(t).label,
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary,
                                maxLines = 1
                            )
                            G1Icon(
                                name = "icon_s_arrow_right",
                                modifier = Modifier.size(G1Dimens.Chevron),
                                tint = G1Colors.TextSecondary
                            )
                        }
                    }
                }
                G1HelperText("A custom gesture only fires when no other feature is active.")

                Spacer(Modifier.height(8.dp))
                G1Group {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(G1Dimens.RowHeight)
                            .g1Pressable(onClick = onResetDefaults)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Reset to defaults",
                            style = G1Type.RowLabel,
                            color = G1Colors.TextPrimary
                        )
                        Text(
                            text = "Reset",
                            style = G1Type.RowValue,
                            color = G1Colors.TextSecondary
                        )
                    }
                }

                G1SectionHeader("Default")
                G1Group {
                    G1ShortcutTrigger.entries.forEachIndexed { index, t ->
                        if (index > 0) G1GroupDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 72.dp)
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = t.title, style = G1Type.RowLabel, color = G1Colors.TextPrimary)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = t.description,
                                    style = G1Type.RowValue,
                                    color = G1Colors.TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = t.defaultAction.label,
                                style = G1Type.RowValue,
                                color = G1Colors.TextSecondary
                            )
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

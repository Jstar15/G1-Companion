package com.jstar.g1companion.ui2.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Page shell of the reference app: status-bar inset, a 56 dp bar with an optional back chevron on
 * the left, a centred 22 sp title, and an optional action glyph on the right.
 */
@Composable
fun G1Scaffold(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actionIcon: String? = null,
    actionDescription: String? = null,
    onAction: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    content: @Composable (Modifier) -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(G1Colors.Background)
            .windowInsetsPadding(WindowInsets.statusBars)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(G1Dimens.HeaderHeight)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (onBack != null) {
                    G1Icon(
                        name = "icon_back",
                        modifier = Modifier.size(G1Dimens.HeaderIcon),
                        tint = G1Colors.TextSecondary
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .g1Pressable(onClick = onBack)
                    )
                }
            }

            Text(
                text = title,
                style = G1Type.PageTitle,
                color = G1Colors.TextPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (actions != null) {
                    actions()
                } else {
                    Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        if (actionIcon != null && onAction != null) {
                            G1Icon(
                                name = actionIcon,
                                modifier = Modifier.size(G1Dimens.HeaderIcon),
                                tint = G1Colors.TextSecondary
                            )
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .g1Pressable(onClick = onAction)
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = G1Dimens.ScreenPadding)
                // Android 15+ draws edge-to-edge: without these the last row sits under the gesture
                // bar, and a focused text field is hidden behind the keyboard.
                .windowInsetsPadding(WindowInsets.navigationBars)
                .windowInsetsPadding(WindowInsets.ime),
            verticalArrangement = Arrangement.spacedBy(G1Dimens.GroupGap)
        ) {
            content(Modifier.fillMaxWidth())
        }
    }
}

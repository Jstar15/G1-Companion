package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.G1Icon
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.data.TelepromptLayout
import com.jstar.g1companion.ui2.data.TelepromptMode
import com.jstar.g1companion.ui2.data.TelepromptSettings
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Teleprompt Settings sheet, rebuilt to match `05_settings.png`, `05b_settings_ai.png`, and
 * `05c_settings_manual.png` from the official Even Realities G1 app:
 * - Scrolling Text: AI / Manual / Auto segmented control + description
 * - Speed (Auto mode): turtle-to-rabbit slider + Reading Speed (wpm) + Estimated Time (H:MM:SS)
 * - Countdown: 0s / 5s / 10s
 * - Loop: Off / On
 * - Confirm CTA pinned at the bottom
 */
@Composable
fun G1TelepromptSettingsScreen(
    settings: TelepromptSettings,
    wordCount: Int,
    asBottomSheet: Boolean = false,
    onChange: (TelepromptSettings) -> Unit,
    onDone: () -> Unit
) {
    G1Theme {
        if (asBottomSheet) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.65f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDone
                    ),
                contentAlignment = Alignment.BottomCenter
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            G1Colors.Surface,
                            RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    Box(modifier = Modifier.fillMaxWidth().height(44.dp)) {
                        Text(
                            text = "Settings",
                            style = G1Type.PageTitle,
                            color = G1Colors.TextPrimary,
                            modifier = Modifier.align(Alignment.Center)
                        )
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .align(Alignment.CenterEnd)
                                .g1Pressable(onClick = onDone),
                            contentAlignment = Alignment.Center
                        ) {
                            G1Icon("icon_close", Modifier.size(20.dp), G1Colors.TextPrimary)
                        }
                    }

                    TelepromptSettingsBody(
                        settings = settings,
                        wordCount = wordCount,
                        onChange = onChange,
                        onDone = onDone,
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    )
                }
            }
        } else {
            G1Scaffold(title = "Teleprompt Settings", onBack = onDone) { modifier ->
                TelepromptSettingsBody(
                    settings = settings,
                    wordCount = wordCount,
                    onChange = onChange,
                    onDone = onDone,
                    modifier = modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                )
            }
        }
    }
}

@Composable
private fun TelepromptSettingsBody(
    settings: TelepromptSettings,
    wordCount: Int,
    onChange: (TelepromptSettings) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val estimated = TelepromptLayout.estimatedSeconds(wordCount, settings.wordsPerMinute)

    Column(modifier = modifier) {
        Spacer(Modifier.height(8.dp))
        Text(text = "Scrolling Text", style = G1Type.RowValue, color = G1Colors.TextSecondary)
        Spacer(Modifier.height(10.dp))

        // 3-way segmented control matching the official app's dark selected card on lighter track
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(G1Colors.SelectedSegment, RoundedCornerShape(10.dp))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            TelepromptMode.entries.forEach { mode ->
                val selected = settings.mode == mode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .background(
                            if (selected) G1Colors.Background else Color.Transparent,
                            RoundedCornerShape(8.dp)
                        )
                        .g1Pressable { onChange(settings.copy(mode = mode)) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = mode.label(),
                        style = G1Type.RowValue,
                        color = if (selected) G1Colors.TextPrimary else G1Colors.TextSecondary
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = settings.mode.description(),
            style = G1Type.RowValue,
            color = G1Colors.TextPrimary
        )

        if (settings.mode == TelepromptMode.Auto) {
            Spacer(Modifier.height(22.dp))
            Text(text = "Speed", style = G1Type.RowValue, color = G1Colors.TextSecondary)
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(G1Colors.SelectedSegment, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                G1Icon("icon_speed_slow", Modifier.size(22.dp), G1Colors.TextPrimary)
                G1ThinSlider(
                    value = settings.wordsPerMinute.toFloat(),
                    onValueChange = { onChange(settings.copy(wordsPerMinute = it.toInt())) },
                    valueRange = 90f..240f,
                    thumbFillColor = G1Colors.SelectedSegment,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                )
                G1Icon("icon_speed_quick", Modifier.size(22.dp), G1Colors.TextPrimary)
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = "Reading Speed:   ${settings.wordsPerMinute} wpm",
                style = G1Type.RowValue,
                color = G1Colors.TextPrimary
            )
            if (wordCount > 0) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Estimated Time:  ${TelepromptLayout.estimateClockHms(estimated)}",
                    style = G1Type.RowValue,
                    color = G1Colors.TextPrimary
                )
            }
        }

        Spacer(Modifier.height(22.dp))
        Text(text = "Countdown", style = G1Type.RowValue, color = G1Colors.TextSecondary)
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(G1Colors.SelectedSegment, RoundedCornerShape(10.dp))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            listOf(0, 5, 10).forEach { seconds ->
                val selected = settings.countdownSeconds == seconds
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .background(
                            if (selected) G1Colors.Background else Color.Transparent,
                            RoundedCornerShape(8.dp)
                        )
                        .g1Pressable { onChange(settings.copy(countdownSeconds = seconds)) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${seconds}s",
                        style = G1Type.RowValue,
                        color = if (selected) G1Colors.TextPrimary else G1Colors.TextSecondary
                    )
                }
            }
        }

        Spacer(Modifier.height(22.dp))
        Text(text = "Loop", style = G1Type.RowValue, color = G1Colors.TextSecondary)
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(G1Colors.SelectedSegment, RoundedCornerShape(10.dp))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            listOf(false to "Off", true to "On").forEach { (value, label) ->
                val selected = settings.loop == value
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .background(
                            if (selected) G1Colors.Background else Color.Transparent,
                            RoundedCornerShape(8.dp)
                        )
                        .g1Pressable { onChange(settings.copy(loop = value)) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = G1Type.RowValue,
                        color = if (selected) G1Colors.TextPrimary else G1Colors.TextSecondary
                    )
                }
            }
        }

        Spacer(Modifier.height(G1Dimens.SectionGap))
        G1PrimaryAction(label = "Confirm", onClick = onDone)
        Spacer(Modifier.height(12.dp))
    }
}

private fun TelepromptMode.label(): String = when (this) {
    TelepromptMode.AI -> "AI"
    TelepromptMode.Manual -> "Manual"
    TelepromptMode.Auto -> "Auto"
}

private fun TelepromptMode.description(): String = when (this) {
    TelepromptMode.AI -> "Intelligently follows your reading rhythm."
    TelepromptMode.Manual -> "Scroll through content manually."
    TelepromptMode.Auto -> "Scroll at a consistent speed."
}

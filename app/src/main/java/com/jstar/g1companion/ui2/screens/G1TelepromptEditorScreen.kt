package com.jstar.g1companion.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.jstar.g1companion.ui2.components.g1Pressable
import com.jstar.g1companion.ui2.components.G1Motion
import com.jstar.g1companion.ui2.components.G1MotionView
import com.jstar.g1companion.ui2.components.G1PrimaryAction
import com.jstar.g1companion.ui2.components.G1Scaffold
import com.jstar.g1companion.ui2.data.TelepromptScript
import com.jstar.g1companion.ui2.data.TelepromptText
import com.jstar.g1companion.ui2.theme.G1Colors
import com.jstar.g1companion.ui2.theme.G1Dimens
import com.jstar.g1companion.ui2.theme.G1Theme
import com.jstar.g1companion.ui2.theme.G1Type

/**
 * Teleprompt editor: the writing surface fills the page, with word/line counts and one clear primary
 * action pinned to the bottom (Start / countdown / Stop).
 */
@Composable
fun G1TelepromptEditorScreen(
    script: TelepromptScript?,
    isRunning: Boolean,
    isConnected: Boolean,
    onSave: (String) -> Unit,
    onBodyChange: (String) -> Unit = {},
    onStart: (String) -> Unit,
    onOpenSettings: () -> Unit,
    countdown: Int = 0,
    onStop: () -> Unit,
    onBack: () -> Unit
) {
    var body by remember(script) { mutableStateOf(script?.body.orEmpty()) }
    val title = TelepromptText.titleFrom(body).ifBlank { "New script" }
    val words = TelepromptText.wordCount(body)
    val lines = body.lines().count { it.isNotBlank() }
    val starting = countdown > 0
    val canStart = isConnected && body.isNotBlank()

    G1Theme {
        G1Scaffold(
            title = title,
            onBack = {
                onSave(body)
                onBack()
            },
            actions = {
                Text(
                    text = "Aa",
                    style = G1Type.RowLabel,
                    color = G1Colors.TextSecondary,
                    modifier = Modifier
                        .g1Pressable(onClick = onOpenSettings)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                )
            }
        ) { modifier ->
            Column(modifier = modifier.fillMaxSize()) {
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(G1Colors.Surface, RoundedCornerShape(G1Dimens.CardRadius))
                        .padding(20.dp)
                ) {
                    BasicTextField(
                        value = body,
                        onValueChange = {
                            body = it
                            onBodyChange(it)
                        },
                        textStyle = G1Type.RowLabel.copy(color = G1Colors.TextPrimary),
                        cursorBrush = SolidColor(G1Colors.TextBright),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences
                        ),
                        modifier = Modifier.fillMaxSize(),
                        decorationBox = { inner ->
                            if (body.isEmpty()) {
                                Text(
                                    text = "Write the script\u2026",
                                    style = G1Type.RowLabel,
                                    color = G1Colors.TextDim
                                )
                            }
                            inner()
                        }
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$words words \u00B7 $lines ${if (lines == 1) "line" else "lines"}",
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    if (isRunning) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(G1Colors.Success, CircleShape)
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = "Reading on glasses",
                            style = G1Type.RowValue,
                            color = G1Colors.Success
                        )
                    }
                }

                if (!isConnected && !isRunning) {
                    Text(
                        text = "Connect your glasses to start the teleprompt.",
                        style = G1Type.RowValue,
                        color = G1Colors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                }

                if (starting) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        G1MotionView(
                            motion = G1Motion.Loading,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.size(10.dp))
                        Text(
                            text = "Starting in $countdown\u2026",
                            style = G1Type.RowLabel,
                            color = G1Colors.Accent
                        )
                    }
                }

                G1PrimaryAction(
                    label = when {
                        starting -> "Starting\u2026"
                        isRunning -> "Stop teleprompt"
                        else -> "Start teleprompt"
                    },
                    enabled = if (starting) false else isRunning || canStart,
                    onClick = { if (isRunning) onStop() else onStart(body) }
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

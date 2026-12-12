package com.example.fahrplan.ui2.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.fahrplan.ui2.components.g1Pressable
import com.example.fahrplan.ui2.components.G1Scaffold
import com.example.fahrplan.ui2.data.TelepromptScript
import com.example.fahrplan.ui2.data.TelepromptText
import com.example.fahrplan.ui2.theme.G1Colors
import com.example.fahrplan.ui2.theme.G1Dimens
import com.example.fahrplan.ui2.theme.G1Theme
import com.example.fahrplan.ui2.theme.G1Type

/**
 * Teleprompt editor: a single themed writing surface plus Start/Stop in the header, which pushes the
 * script to the glasses through the existing teleprompter protocol.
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
    val title = TelepromptText.titleFrom(body)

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
                        .padding(horizontal = 10.dp, vertical = 12.dp)
                )
                Text(
                    text = if (isRunning) "Stop" else "Start",
                    style = G1Type.RowValue,
                    color = when {
                        isRunning -> G1Colors.Alert
                        isConnected -> G1Colors.TextPrimary
                        else -> G1Colors.TextDim
                    },
                    modifier = Modifier
                        .g1Pressable(enabled = isRunning || isConnected) {
                            if (isRunning) onStop() else onStart(body)
                        }
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                )
            }
        ) { modifier ->
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                Spacer(Modifier.height(G1Dimens.GroupGap))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(520.dp)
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
                Spacer(Modifier.height(16.dp))
                if (countdown > 0) {
                    Text(
                        text = "Starting in ${countdown}\u2026",
                        style = G1Type.RowLabel,
                        color = G1Colors.Accent,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    text = "${TelepromptText.wordCount(body)} words",
                    style = G1Type.RowValue,
                    color = G1Colors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}


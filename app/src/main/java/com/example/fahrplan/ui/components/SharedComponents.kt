package com.example.fahrplan.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.fahrplan.services.TranslatedPhrase

@Composable
fun WaveformVisualizer(amplitude: Float) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val displayAmplitude = (amplitude * 50f).coerceIn(0.05f, 1f)

        repeat(15) { index ->
            val distance = Math.abs(index - 7)
            val heightFactor = 1.0f - (distance * 0.1f)
            val jitter = remember(amplitude) { (Math.random() * 0.1).toFloat() }
            val barHeight = ((displayAmplitude + jitter) * 120 * heightFactor).coerceIn(8f, 120f).dp

            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .width(4.dp)
                    .height(barHeight)
                    .background(MaterialTheme.colorScheme.primary, shape = MaterialTheme.shapes.extraSmall)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageDropdown(
    label: String,
    selectedCode: String,
    languages: Map<String, String>,
    onLanguageSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    textStyle: androidx.compose.ui.text.TextStyle = LocalTextStyle.current
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = languages.entries.find { it.value == selectedCode }?.key ?: "Unknown"

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = !expanded },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable, true),
            enabled = enabled,
            textStyle = textStyle
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            languages.forEach { (name, code) ->
                DropdownMenuItem(
                    text = { Text(name, style = textStyle) },
                    onClick = {
                        onLanguageSelected(code)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
fun PhraseItem(phrase: TranslatedPhrase) {
    val confidenceColor = when (phrase.confidence.lowercase()) {
        "high" -> Color(0xFF4CAF50)
        "medium" -> Color(0xFFFFC107)
        "low" -> Color(0xFFF44336)
        else -> Color.Gray
    }

    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(confidenceColor, shape = CircleShape)
            )
            Spacer(modifier = Modifier.width(8.dp))

            if (phrase.translatedText == "Translating...") {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Translating...",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.Gray
                )
            } else {
                Text(
                    text = phrase.translatedText,
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }
        if (phrase.originalText != phrase.translatedText) {
            Text(
                text = phrase.originalText,
                style = MaterialTheme.typography.bodySmall,
                color = Color.Gray,
                modifier = Modifier.padding(start = 16.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaceholderScreen(title: String, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("$title Page - Coming Soon", style = MaterialTheme.typography.headlineSmall)
        }
    }
}
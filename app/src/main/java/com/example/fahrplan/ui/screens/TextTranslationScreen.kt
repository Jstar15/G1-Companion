package com.example.fahrplan.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fahrplan.translator.CustomLocale
import com.example.fahrplan.viewmodel.TextTranslationViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextTranslationScreen(
    viewModel: TextTranslationViewModel,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Text Translation") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (!viewModel.isInitialized) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (viewModel.errorMessage == null) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Initializing local models...")
                        } else {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = viewModel.errorMessage!!,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(onClick = { /* ViewModel could have a retry or we just let user go back and forth */ onBack() }) {
                                Text("Go Back to Models Page")
                            }
                        }
                    }
                }
            } else {
                OutlinedTextField(
                    value = viewModel.inputText,
                    onValueChange = { viewModel.inputText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Input Text") },
                    placeholder = { Text("Type something to translate...") },
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                    minLines = 3
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LanguageSelector(
                        label = "From",
                        selected = viewModel.sourceLanguage,
                        onSelected = { viewModel.sourceLanguage = it }
                    )
                    IconButton(onClick = { viewModel.swapLanguages() }) {
                        Icon(
                            Icons.Default.SwapHoriz,
                            contentDescription = "Swap Languages",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    LanguageSelector(
                        label = "To",
                        selected = viewModel.targetLanguage,
                        onSelected = { viewModel.targetLanguage = it }
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = { viewModel.translate() },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp),
                    enabled = !viewModel.isTranslating && viewModel.inputText.isNotEmpty()
                ) {
                    if (viewModel.isTranslating) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Text("Translate", fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                Text(
                    text = "Result:",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Start)
                )

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    border = androidx.compose.foundation.BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = viewModel.outputText.ifEmpty { "Translation will appear here" },
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (viewModel.outputText.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                        )
                        if (viewModel.outputText.isNotEmpty()) {
                            val isSpeaking by viewModel.isSpeaking.collectAsStateWithLifecycle()
                            IconButton(onClick = { viewModel.speakOutputText() }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = if (isSpeaking) "Stop speaking" else "Speak translation",
                                    tint = if (isSpeaking) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                viewModel.errorMessage?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun LanguageSelector(
    label: String,
    selected: CustomLocale,
    onSelected: (CustomLocale) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val languages = remember {
        listOf(
            "arb_Arab", "ben_Beng", "mya_Mymr", "zho_Hans", "ces_Latn", "dan_Latn",
            "nld_Latn", "eng_Latn", "fin_Latn", "fra_Latn", "deu_Latn", "ell_Grek",
            "guj_Gujr", "heb_Hebr", "hin_Deva", "hun_Latn", "ind_Latn", "ita_Latn",
            "jpn_Jpan", "kan_Knda", "khm_Khmr", "kor_Hang", "lao_Laoo", "zsm_Latn",
            "mal_Mlym", "mar_Deva", "npi_Deva", "nob_Latn", "pan_Guru", "pol_Latn",
            "por_Latn", "ron_Latn", "rus_Cyrl", "spa_Latn", "swe_Latn", "tam_Taml",
            "tel_Telu", "tha_Thai", "tgl_Latn", "tur_Latn", "ukr_Cyrl", "urd_Arab", "vie_Latn"
        ).map { CustomLocale(it) }.sortedBy { it.getDisplayNameWithoutTTS() }
    }

    Column {
        Text(text = label, style = MaterialTheme.typography.labelSmall)
        Box {
            TextButton(onClick = { expanded = true }) {
                Text(selected.getDisplayNameWithoutTTS())
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                languages.forEach { lang ->
                    DropdownMenuItem(
                        text = { Text(lang.getDisplayNameWithoutTTS()) },
                        onClick = {
                            onSelected(lang)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

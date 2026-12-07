package com.example.fahrplan.ui.screens

import android.app.DownloadManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fahrplan.translator.MlKitLanguageMapper
import com.example.fahrplan.translator.TranslationPromptBuilder
import com.example.fahrplan.viewmodel.DownloadStatus
import com.example.fahrplan.viewmodel.DownloaderViewModel
import com.example.fahrplan.viewmodel.SettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloaderScreen(
    viewModel: DownloaderViewModel,
    settingsViewModel: SettingsViewModel,
    onBack: () -> Unit
) {
    val statuses by viewModel.downloadStatuses.collectAsState()

    val sourceLanguage by settingsViewModel.sourceLanguage.collectAsStateWithLifecycle()
    val targetLanguage by settingsViewModel.targetLanguage.collectAsStateWithLifecycle()
    val downloadedMlKitLanguages by settingsViewModel.downloadedMlKitLanguages.collectAsStateWithLifecycle()
    val downloadingMlKitLanguages by settingsViewModel.downloadingMlKitLanguages.collectAsStateWithLifecycle()
    val mlKitPackError by settingsViewModel.mlKitPackError.collectAsStateWithLifecycle()
    var showAllMlKitPacks by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        settingsViewModel.refreshMlKitLanguagePacks()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Models") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Section 1: Google Offline (ML Kit) Language Packs
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Google Offline Language Packs (ML Kit)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Download offline packs (~30 MB each) for Live Translation without internet. Both Source and Target packs are required.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            mlKitPackError?.let { packErr ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = packErr,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { settingsViewModel.clearMlKitPackError() }) {
                                Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                    }
                }
            }

            val activeLangs = listOf(
                "Source" to sourceLanguage,
                "Target" to targetLanguage
            ).distinctBy { it.second.lowercase() }

            items(activeLangs, key = { "active_${it.second}" }) { (role, code) ->
                val mlCode = MlKitLanguageMapper.toMlKitCode(code)
                val langName = TranslationPromptBuilder.resolveLanguageName(code)
                MlKitLanguagePackRow(
                    label = "$langName ($role)",
                    isSupported = mlCode != null,
                    isDownloaded = mlCode != null && mlCode in downloadedMlKitLanguages,
                    isDownloading = mlCode != null && mlCode in downloadingMlKitLanguages,
                    onDownload = { settingsViewModel.downloadMlKitLanguagePack(code) },
                    onDelete = { settingsViewModel.deleteMlKitLanguagePack(code) }
                )
            }

            item {
                OutlinedButton(
                    onClick = { showAllMlKitPacks = !showAllMlKitPacks },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Manage All Language Packs (${downloadedMlKitLanguages.size} downloaded)")
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = if (showAllMlKitPacks) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null
                    )
                }
            }

            if (showAllMlKitPacks) {
                items(
                    settingsViewModel.mlKitSupportedLanguages.entries.toList(),
                    key = { "all_${it.value}" }
                ) { (name, code) ->
                    val mlCode = MlKitLanguageMapper.toMlKitCode(code)
                    MlKitLanguagePackRow(
                        label = name,
                        isSupported = mlCode != null,
                        isDownloaded = mlCode != null && mlCode in downloadedMlKitLanguages,
                        isDownloading = mlCode != null && mlCode in downloadingMlKitLanguages,
                        onDownload = { settingsViewModel.downloadMlKitLanguagePack(code) },
                        onDelete = { settingsViewModel.deleteMlKitLanguagePack(code) }
                    )
                }
            }

            val zipformerStatuses = statuses.mapNotNull { st ->
                val spec = com.example.fahrplan.download.ZipformerModelSpec.findByArchiveName(st.name)
                if (spec != null) spec to st else null
            }
            val nllbStatuses = statuses.filter {
                com.example.fahrplan.download.ZipformerModelSpec.findByArchiveName(it.name) == null
            }
            val allNllbDownloaded = nllbStatuses.isNotEmpty() && nllbStatuses.all { it.isDownloaded }
            val missingNllbCount = nllbStatuses.count { !it.isDownloaded }

            // Section 2: Offline Speech Recognition Models (ONNX)
            if (zipformerStatuses.isNotEmpty()) {
                item {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Offline Speech Recognition (ONNX)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Dedicated on-device speech models. Locks source language automatically when selected.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                items(zipformerStatuses, key = { "offline_asr_${it.first.languageCode}" }) { (spec, zipStatus) ->
                    val isDownloading = !zipStatus.isDownloaded &&
                        (zipStatus.status == DownloadManager.STATUS_RUNNING ||
                            zipStatus.status == DownloadManager.STATUS_PENDING)
                    MlKitLanguagePackRow(
                        label = spec.modelName +
                            (zipStatus.sizeLabel?.let { " · $it" } ?: " · ${spec.estimatedSizeLabel}"),
                        isSupported = true,
                        isDownloaded = zipStatus.isDownloaded,
                        isDownloading = isDownloading,
                        onDownload = { viewModel.downloadSingleModel(zipStatus) },
                        onDelete = { viewModel.deleteModel(zipStatus) }
                    )
                }
            }

            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = "Local ONNX Models (NLLB)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }

            item {
                if (!allNllbDownloaded) {
                    Button(
                        onClick = { viewModel.startDownloads() },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(26.dp)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Download Missing Models ($missingNllbCount)", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text("All NLLB models downloaded and ready!", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            items(nllbStatuses) { status ->
                ModelStatusItem(
                    status = status,
                    onDelete = { viewModel.deleteModel(status) }
                )
            }
        }
    }
}

@Composable
private fun MlKitLanguagePackRow(
    label: String,
    isSupported: Boolean,
    isDownloaded: Boolean,
    isDownloading: Boolean,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    text = when {
                        !isSupported -> "Not supported by Google Offline"
                        isDownloading -> "Downloading..."
                        isDownloaded -> "Downloaded (ready offline)"
                        else -> "Not downloaded"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        !isSupported -> MaterialTheme.colorScheme.error
                        isDownloaded -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            when {
                !isSupported -> Unit
                isDownloading -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp
                    )
                }
                isDownloaded -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Downloaded",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        IconButton(onClick = onDelete) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete language pack",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
                else -> {
                    FilledTonalButton(
                        onClick = onDownload,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Download")
                    }
                }
            }
        }
    }
}

@Composable
fun ModelStatusItem(
    status: DownloadStatus,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
        )
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = status.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    if (status.isDownloaded) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Available",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                            if (status.sizeLabel != null) {
                                Text(
                                    text = " • ${status.sizeLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (status.isDownloaded) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, contentDescription = "Downloaded", tint = MaterialTheme.colorScheme.primary)
                        IconButton(onClick = onDelete) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = "Delete ${status.name}",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                } else if (status.status == DownloadManager.STATUS_RUNNING || status.status == DownloadManager.STATUS_SUCCESSFUL) {
                    CircularProgressIndicator(
                        progress = { status.progress },
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp
                    )
                } else if (status.status == DownloadManager.STATUS_FAILED) {
                    Icon(Icons.Default.Error, contentDescription = "Failed", tint = MaterialTheme.colorScheme.error)
                }
            }

            if (status.status == DownloadManager.STATUS_RUNNING || (status.status == DownloadManager.STATUS_SUCCESSFUL && !status.isDownloaded)) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { status.progress },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = if (status.status == DownloadManager.STATUS_SUCCESSFUL) "100% (Finalizing...)" else "${(status.progress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.End)
                )
            }
        }
    }
}
package com.jstar.g1companion.viewmodel

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jstar.g1companion.download.ModelDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

data class DownloadStatus(
    val name: String,
    val url: String,
    val progress: Float = 0f,
    val status: Int = -1, // -1: Not started, others from DownloadManager
    val isDownloaded: Boolean = false,
    val sizeLabel: String? = null
)

class DownloaderViewModel(application: Application) : AndroidViewModel(application) {

    private val downloader = ModelDownloader(application)
    private val prefs = application.getSharedPreferences("ModelDownloads", Context.MODE_PRIVATE)

    private val _downloadStatuses = MutableStateFlow<List<DownloadStatus>>(emptyList())
    val downloadStatuses: StateFlow<List<DownloadStatus>> = _downloadStatuses

    init {
        refreshStatuses()
        startPolling()
    }

    fun refreshStatuses() {
        val currentStatuses = _downloadStatuses.value
        val statuses = mutableListOf<DownloadStatus>()
        for (i in ModelDownloader.DOWNLOAD_NAMES.indices) {
            val name = ModelDownloader.DOWNLOAD_NAMES[i]
            val url = ModelDownloader.DOWNLOAD_URLS[i]
            
            val isDownloaded = downloader.isModelDownloaded(i)
            val zipSpec = com.jstar.g1companion.download.ZipformerModelSpec.findByArchiveName(name)
            val sizeLabel = if (isDownloaded) {
                if (zipSpec != null) {
                    formatFileSize(com.jstar.g1companion.download.ZipformerModelSpec.totalSizeBytes(getApplication(), zipSpec))
                } else if (com.jstar.g1companion.download.SpokenLangIdModel.isArchive(name)) {
                    formatFileSize(com.jstar.g1companion.download.SpokenLangIdModel.totalSizeBytes(getApplication()))
                } else {
                    // Try internal first for size, then external
                    val internalFile = File(getApplication<Application>().filesDir, name)
                    if (internalFile.exists()) {
                        formatFileSize(internalFile.length())
                    } else {
                        val externalFile = File(getApplication<Application>().getExternalFilesDir(null), name)
                        if (externalFile.exists()) formatFileSize(externalFile.length()) else null
                    }
                }
            } else null
            
            val existing = currentStatuses.find { it.url == url }
            // A finished archive that is not installed yet is being unpacked: show it as busy so the
            // row does not look idle (and tappable) for the minute the extraction takes.
            val unpacking = !isDownloaded && !ModelDownloader.isLlmModel(name) &&
                java.io.File(getApplication<Application>().getExternalFilesDir(null), name)
                    .let { it.isFile && it.length() > 0L } &&
                !downloader.hasActiveDownload(url)
            val progress = if (isDownloaded) 1f else if (unpacking) 1f else (existing?.progress ?: 0f)
            val status = when {
                isDownloaded -> DownloadManager.STATUS_SUCCESSFUL
                unpacking -> DownloadManager.STATUS_RUNNING
                else -> existing?.status ?: -1
            }

            statuses.add(DownloadStatus(name, url, progress, status, isDownloaded = isDownloaded, sizeLabel = sizeLabel))
        }
        _downloadStatuses.value = statuses
    }

    private fun formatFileSize(size: Long): String {
        if (size <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (Math.log10(size.toDouble()) / Math.log10(1024.0)).toInt()
        return String.format(Locale.US, "%.1f %s", size / Math.pow(1024.0, digitGroups.toDouble()), units[digitGroups])
    }

    private fun startPolling() {
        // File-system checks and DownloadManager queries are disk work; they used to run on the
        // Main dispatcher twice a second for as long as the screen existed.
        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                val idle = updateActiveDownloads()
                // A finished/idle downloader does not need a 500 ms poll; just keep the list fresh.
                delay(if (idle) 5_000 else 500)
            }
        }
    }

    /** Returns true when no download is active (the caller can back off). */
    private fun updateActiveDownloads(): Boolean {
        val currentDownloadId = prefs.getLong("currentDownloadId", -1)
        if (currentDownloadId == -1L) {
            // Always refresh once in a while to ensure filesystem sync,
            // especially when transitioning to no active downloads.
            refreshStatuses()
            return true
        }

        // `.use` closes the cursor on every path (including the early return and exceptions).
        val cursor = downloader.query(currentDownloadId)
        cursor.use { c ->
            if (c != null && c.moveToFirst()) {
                val statusIndex = c.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val bytesDownloadedIndex = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val totalBytesIndex = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val urlIndex = c.getColumnIndex(DownloadManager.COLUMN_URI)

                if (statusIndex != -1 && bytesDownloadedIndex != -1 && totalBytesIndex != -1 && urlIndex != -1) {
                    val status = c.getInt(statusIndex)
                    val bytesDownloaded = c.getLong(bytesDownloadedIndex)
                    val totalBytes = c.getLong(totalBytesIndex)
                    val url = c.getString(urlIndex)

                    var progress = if (totalBytes > 0) bytesDownloaded.toFloat() / totalBytes else 0f
                    if (status == DownloadManager.STATUS_SUCCESSFUL) {
                        progress = 1f
                    }

                    _downloadStatuses.value = _downloadStatuses.value.map {
                        if (it.url == url) {
                            it.copy(progress = progress, status = status)
                        } else {
                            it
                        }
                    }

                    if (status == DownloadManager.STATUS_SUCCESSFUL || status == DownloadManager.STATUS_FAILED) {
                        refreshStatuses()
                        return true
                    }
                    return false
                }
            }
        }
        // If currentDownloadId is set but query fails, it might have finished and cleared from DownloadManager.
        refreshStatuses()
        return true
    }

    fun startDownloads() {
        downloader.startInitialDownload()
        refreshStatuses()
    }

    fun startAllOnnxDownloads() {
        downloader.startAllOnnxDownloads()
        refreshStatuses()
    }

    fun downloadSingleModel(status: DownloadStatus) {
        val index = ModelDownloader.DOWNLOAD_NAMES.indexOf(status.name)
        if (index == -1 || downloader.isModelDownloaded(index)) return
        val downloadId = downloader.downloadModel(index)
        prefs.edit().putLong("currentDownloadId", downloadId).apply()
        refreshStatuses()
    }

    fun deleteModel(status: DownloadStatus) {
        val index = ModelDownloader.DOWNLOAD_NAMES.indexOf(status.name)
        if (index == -1) return
        downloader.deleteModel(index)
        refreshStatuses()
    }
}
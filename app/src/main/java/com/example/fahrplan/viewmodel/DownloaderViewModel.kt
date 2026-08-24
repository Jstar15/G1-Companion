package com.example.fahrplan.viewmodel

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.fahrplan.download.ModelDownloader
import kotlinx.coroutines.delay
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
    private val downloadManager = application.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val prefs = application.getSharedPreferences("ModelDownloads", Context.MODE_PRIVATE)

    private val _downloadStatuses = MutableStateFlow<List<DownloadStatus>>(emptyList())
    val downloadStatuses: StateFlow<List<DownloadStatus>> = _downloadStatuses

    init {
        refreshStatuses()
        startPolling()
    }

    fun refreshStatuses() {
        val statuses = mutableListOf<DownloadStatus>()
        for (i in ModelDownloader.DOWNLOAD_NAMES.indices) {
            val name = ModelDownloader.DOWNLOAD_NAMES[i]
            val url = ModelDownloader.DOWNLOAD_URLS[i]
            val file = File(getApplication<Application>().filesDir, name)
            
            val isDownloaded = file.exists()
            val sizeLabel = if (isDownloaded) {
                formatFileSize(file.length())
            } else null
            
            // Check if there's an active download for this model (simplistic check based on URL)
            statuses.add(DownloadStatus(name, url, if (isDownloaded) 1f else 0f, isDownloaded = isDownloaded, sizeLabel = sizeLabel))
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
        viewModelScope.launch {
            while (true) {
                updateActiveDownloads()
                delay(1000) // Poll every second
            }
        }
    }

    private fun updateActiveDownloads() {
        val currentDownloadId = prefs.getLong("currentDownloadId", -1)
        if (currentDownloadId == -1L) return

        val cursor = downloader.query(currentDownloadId)
        if (cursor != null && cursor.moveToFirst()) {
            val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val bytesDownloadedIndex = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalBytesIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val urlIndex = cursor.getColumnIndex(DownloadManager.COLUMN_URI)

            if (statusIndex != -1 && bytesDownloadedIndex != -1 && totalBytesIndex != -1 && urlIndex != -1) {
                val status = cursor.getInt(statusIndex)
                val bytesDownloaded = cursor.getLong(bytesDownloadedIndex)
                val totalBytes = cursor.getLong(totalBytesIndex)
                val url = cursor.getString(urlIndex)

                val progress = if (totalBytes > 0) bytesDownloaded.toFloat() / totalBytes else 0f
                
                _downloadStatuses.value = _downloadStatuses.value.map {
                    if (it.url == url) {
                        it.copy(progress = progress, status = status)
                    } else {
                        it
                    }
                }

                if (status == DownloadManager.STATUS_SUCCESSFUL || status == DownloadManager.STATUS_FAILED) {
                    // Refresh overall status when a download finishes
                    refreshStatuses()
                }
            }
            cursor.close()
        }
    }

    fun startDownloads() {
        downloader.startInitialDownload()
    }
}
package com.jstar.g1companion.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel

/**
 * Finalises a finished model download away from the broadcast receiver.
 *
 * The extraction used to run inside `ModelDownloadReceiver.goAsync()`. For the Zipformer `.tar.bz2`
 * bundle that decompression takes ~2 minutes on a Pixel 7, and a pending broadcast result is only
 * allowed ~10 s, so every download showed "G1 Companion isn't responding" (`ANR in
 * com.example... / Reason: Broadcast of Intent { act=android.intent.action.DOWNLOAD_COMPLETE }`).
 *
 * A foreground [CoroutineWorker] has no such deadline, shows progress in the notification shade, and
 * survives the app leaving the foreground. The extraction itself is unchanged: `T6.3` already writes
 * into a staging directory, verifies every entry and swaps atomically.
 */
class ModelExtractionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val urlIndex = inputData.getInt(KEY_URL_INDEX, -1)
        if (urlIndex < 0 || urlIndex >= ModelDownloader.DOWNLOAD_NAMES.size) {
            Log.e(TAG, "Invalid urlIndex $urlIndex")
            return Result.failure()
        }
        val fileName = ModelDownloader.DOWNLOAD_NAMES[urlIndex]
        val downloadId = inputData.getLong(KEY_DOWNLOAD_ID, -1L)

        // Foreground service: the extraction can take minutes, and the OS may otherwise stop the
        // worker. On API 34+ the notification must declare its FGS type.
        runCatching { setForeground(foregroundInfo(fileName)) }
            .onFailure { Log.w(TAG, "Could not promote to foreground: ${it.message}") }

        val downloader = ModelDownloader(applicationContext)
        // DownloadManager appends "-1", "-2", ... when the destination exists, so the archive is not
        // necessarily at "<external>/<fileName>". Ask the manager for the real path first; guessing
        // it made every retry fail and leave another ~500 MB orphan behind.
        val source = (if (downloadId >= 0) downloader.getDownloadedFile(downloadId) else null)
            ?: File(applicationContext.getExternalFilesDir(null), fileName)
        return try {
            handleCompletedDownload(fileName, source)
            Log.i(TAG, "Finalised $fileName")
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to finalise $fileName: ${e.message}", e)
            Result.failure()
        } finally {
            // Never leave a multi-hundred-MB archive behind, and sweep the "-N" copies older builds
            // accumulated (2.3 GB on the test device, which is also why extraction kept failing).
            runCatching { if (source.exists() && source.delete()) Log.i(TAG, "Removed ${source.name}") }
            // Only sweep while nothing is downloading: a stale DOWNLOAD_COMPLETE broadcast can arrive
            // for a download that was already replaced, and deleting the live file would break it.
            val stillDownloading = runCatching {
                downloader.hasActiveDownload(ModelDownloader.DOWNLOAD_URLS[urlIndex])
            }.getOrDefault(true)
            if (!stillDownloading) {
                val strayCount = runCatching { downloader.deleteStrayArchives(fileName) }.getOrDefault(0)
                if (strayCount > 0) Log.i(TAG, "Removed $strayCount stray archive(s) for $fileName")
            }
        }
    }

    /** Same behaviour the receiver had, minus the broadcast deadline. */
    private fun handleCompletedDownload(fileName: String, from: File) {
        val context = applicationContext
        val downloader = ModelDownloader(context)
        if (!from.exists()) {
            throw IOException("Downloaded archive missing: ${from.absolutePath}")
        }
        setProgressAsync(workDataOf(KEY_PROGRESS_TEXT to "Preparing $fileName"))

        val zipSpec = ZipformerModelSpec.findByArchiveName(fileName)
        if (zipSpec != null) {
            setProgressAsync(workDataOf(KEY_PROGRESS_TEXT to "Extracting ${zipSpec.modelName}"))
            val destDir = File(context.getFilesDir(), zipSpec.modelDirName)
            val ok = ZipformerModelSpec.extractInt8FromArchive(from, destDir)
            if (!ok) {
                throw IOException(
                    "Failed to extract Zipformer INT8 files for ${zipSpec.modelName} " +
                        "(free space: ${from.parentFile?.usableSpace?.div(1_048_576)} MB)"
                )
            }
            Log.d(TAG, "Extracted ${zipSpec.modelName} INT8 bundle to ${destDir.absolutePath}")
        } else if (SpokenLangIdModel.isArchive(fileName)) {
            setProgressAsync(workDataOf(KEY_PROGRESS_TEXT to "Extracting ${SpokenLangIdModel.MODEL_NAME}"))
            val destDir = File(context.getFilesDir(), SpokenLangIdModel.MODEL_DIR_NAME)
            if (!SpokenLangIdModel.extractFromArchive(from, destDir)) {
                throw IOException("Failed to extract ${SpokenLangIdModel.MODEL_NAME}")
            }
        } else {
            setProgressAsync(workDataOf(KEY_PROGRESS_TEXT to "Installing $fileName"))
            val to = File(context.getFilesDir(), fileName)
            moveFile(from, to)
            Log.d(TAG, "Successfully moved $fileName to internal storage.")
        }

        val prefs = context.getSharedPreferences("ModelDownloads", Context.MODE_PRIVATE)
        val downloadAllOnnx = prefs.getBoolean(ModelDownloader.PREF_DOWNLOAD_ALL_ONNX, false)
        if (downloadAllOnnx) {
            val nextMissingIndex = downloader.findNextMissingModelIndex()
            if (nextMissingIndex != -1) {
                if (!downloader.hasActiveDownload(ModelDownloader.DOWNLOAD_URLS[nextMissingIndex])) {
                    val newDownloadId = downloader.downloadModel(nextMissingIndex)
                    prefs.edit().putLong("currentDownloadId", newDownloadId).apply()
                }
            } else {
                prefs.edit()
                    .remove("currentDownloadId")
                    .remove(ModelDownloader.PREF_DOWNLOAD_ALL_ONNX)
                    .apply()
                Log.d(TAG, "ALL MISSING ONNX MODELS DOWNLOADED SUCCESSFULLY!")
            }
            return
        }
        if (zipSpec != null || SpokenLangIdModel.isArchive(fileName) || ModelDownloader.isLlmModel(fileName)) {
            // Individual Zipformer or local GGUF LLM download completed - don't auto-queue NLLB.
            prefs.edit().remove("currentDownloadId").apply()
            return
        }
        val nextMissingIndex = downloader.findNextMissingModelIndex()
        if (nextMissingIndex != -1 &&
            ZipformerModelSpec.findByArchiveName(ModelDownloader.DOWNLOAD_NAMES[nextMissingIndex]) == null &&
            !SpokenLangIdModel.isArchive(ModelDownloader.DOWNLOAD_NAMES[nextMissingIndex])
        ) {
            val newDownloadId = downloader.downloadModel(nextMissingIndex)
            prefs.edit().putLong("currentDownloadId", newDownloadId).apply()
        } else {
            prefs.edit().remove("currentDownloadId").apply()
            Log.d(TAG, "ALL MISSING MODELS DOWNLOADED SUCCESSFULLY!")
        }
    }

    private fun moveFile(sourceFile: File, destFile: File) {
        if (!destFile.parentFile.exists()) {
            destFile.parentFile.mkdirs()
        }
        // transferFrom() can return 0 before the file is complete on some filesystems; a single call
        // silently produced a truncated model that was then reported as installed.
        val size = sourceFile.length()
        var transferred = 0L
        FileInputStream(sourceFile).channel.use { source ->
            FileOutputStream(destFile).channel.use { destination ->
                while (transferred < size) {
                    val moved = destination.transferFrom(source, transferred, size - transferred)
                    if (moved <= 0) break
                    transferred += moved
                }
            }
        }
        if (destFile.length() != size) {
            throw IOException("Copy incomplete: ${destFile.length()}/$size bytes")
        }
        if (sourceFile.exists() && !sourceFile.delete()) {
            Log.w(TAG, "Could not delete source archive ${sourceFile.absolutePath}")
        }
    }

    private fun foregroundInfo(fileName: String): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager?.getNotificationChannel(CHANNEL_ID) == null
        ) {
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Model downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { description = "Installing downloaded speech models" }
            )
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Installing speech model")
            .setContentText(fileName)
            .setOngoing(true)
            .setProgress(0, 0, true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "ModelDownload"
        private const val CHANNEL_ID = "model_download"
        private const val NOTIFICATION_ID = 0x4D44
        const val KEY_URL_INDEX = "urlIndex"
        const val KEY_DOWNLOAD_ID = "downloadId"
        const val KEY_PROGRESS_TEXT = "progressText"

        /** Enqueues the finalisation. Unique by work name so a duplicate broadcast is ignored. */
        fun enqueue(context: Context, urlIndex: Int, downloadId: Long) {
            val request = OneTimeWorkRequestBuilder<ModelExtractionWorker>()
                .setInputData(
                    workDataOf(
                        KEY_URL_INDEX to urlIndex,
                        KEY_DOWNLOAD_ID to downloadId
                    )
                )
                .addTag(TAG)
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}

package com.jstar.g1companion.download;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.util.concurrent.Executors;

public class ModelDownloadReceiver extends BroadcastReceiver {
    private static final String TAG = "ModelDownload";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent.getAction() != null && intent.getAction().equals(DownloadManager.ACTION_DOWNLOAD_COMPLETE)) {
            long downloadId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);

            if (downloadId != -1) {
                ModelDownloader downloader = new ModelDownloader(context);
                int status = downloader.getRunningDownloadStatus(downloadId);

                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    int urlIndex = downloader.findDownloadUrlIndex(downloadId);
                    if (urlIndex != -1) {
                        Log.d(TAG, "Download complete for: " + ModelDownloader.DOWNLOAD_NAMES[urlIndex]);
                        PendingResult pendingResult = goAsync();
                        Context appContext = context.getApplicationContext();
                        Executors.newSingleThreadExecutor().execute(() -> {
                            try {
                                handleCompletedDownload(appContext, new ModelDownloader(appContext), urlIndex);
                            } finally {
                                pendingResult.finish();
                            }
                        });
                    }
                } else {
                    Log.e(TAG, "Download failed for ID: " + downloadId);
                }
            }
        }
    }

    private void handleCompletedDownload(Context context, ModelDownloader downloader, int urlIndex) {
        String fileName = ModelDownloader.DOWNLOAD_NAMES[urlIndex];
        File from = new File(context.getExternalFilesDir(null), fileName);

        try {
            ZipformerModelSpec zipSpec = ZipformerModelSpec.findByArchiveName(fileName);
            if (zipSpec != null) {
                File destDir = new File(context.getFilesDir(), zipSpec.getModelDirName());
                boolean ok = ZipformerModelSpec.extractInt8FromArchive(from, destDir);
                if (!ok) {
                    throw new IOException("Failed to extract Zipformer INT8 files for " + zipSpec.getModelName());
                }
                Log.d(TAG, "Extracted " + zipSpec.getModelName() + " INT8 bundle to " + destDir.getAbsolutePath());
            } else {
                File to = new File(context.getFilesDir(), fileName);
                moveFile(from, to);
                Log.d(TAG, "Successfully moved " + fileName + " to internal storage.");
            }

            SharedPreferences prefs = context.getSharedPreferences("ModelDownloads", Context.MODE_PRIVATE);
            if (zipSpec != null) {
                // Individual Zipformer download completed — don't auto-queue unrelated NLLB models.
                prefs.edit().remove("currentDownloadId").apply();
            } else {
                int nextMissingIndex = downloader.findNextMissingModelIndex();
                if (nextMissingIndex != -1 && ZipformerModelSpec.findByArchiveName(ModelDownloader.DOWNLOAD_NAMES[nextMissingIndex]) == null) {
                    long newDownloadId = downloader.downloadModel(nextMissingIndex);
                    prefs.edit().putLong("currentDownloadId", newDownloadId).apply();
                } else {
                    prefs.edit().remove("currentDownloadId").apply();
                    Log.d(TAG, "ALL MISSING MODELS DOWNLOADED SUCCESSFULLY!");
                }
            }

        } catch (IOException e) {
            Log.e(TAG, "Failed to finalize download: " + e.getMessage(), e);
        }
    }

    private void moveFile(File sourceFile, File destFile) throws IOException {
        if (!destFile.getParentFile().exists()) {
            destFile.getParentFile().mkdirs();
        }
        // transferFrom() can return 0 before the file is complete on some filesystems; the old
        // single call silently produced a truncated model that was then reported as installed.
        long size = sourceFile.length();
        long transferred = 0L;
        try (FileChannel source = new FileInputStream(sourceFile).getChannel();
             FileChannel destination = new FileOutputStream(destFile).getChannel()) {
            while (transferred < size) {
                long moved = destination.transferFrom(source, transferred, size - transferred);
                if (moved <= 0) {
                    break;
                }
                transferred += moved;
            }
        }
        if (destFile.length() != size) {
            throw new IOException("Copy incomplete: " + destFile.length() + "/" + size + " bytes");
        }
        if (sourceFile.exists() && !sourceFile.delete()) {
            Log.w(TAG, "Could not delete source archive " + sourceFile.getAbsolutePath());
        }
    }
}
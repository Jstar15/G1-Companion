package com.example.fahrplan.download;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import com.example.fahrplan.download.ModelDownloader;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;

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
                        handleCompletedDownload(context, downloader, urlIndex);
                    }
                } else {
                    Log.e(TAG, "Download failed for ID: " + downloadId);
                }
            }
        }
    }

    private void handleCompletedDownload(Context context, ModelDownloader downloader, int urlIndex) {
        File from = new File(context.getExternalFilesDir(null), ModelDownloader.DOWNLOAD_NAMES[urlIndex]);
        File to = new File(context.getFilesDir(), ModelDownloader.DOWNLOAD_NAMES[urlIndex]);

        // Move the file from external to internal storage securely
        try {
            moveFile(from, to);
            Log.d(TAG, "Successfully moved " + ModelDownloader.DOWNLOAD_NAMES[urlIndex] + " to internal storage.");

            // Start the next download if there are more
            if (urlIndex < (ModelDownloader.DOWNLOAD_URLS.length - 1)) {
                int nextIndex = urlIndex + 1;
                long newDownloadId = downloader.downloadModel(ModelDownloader.DOWNLOAD_URLS[nextIndex], ModelDownloader.DOWNLOAD_NAMES[nextIndex]);

                SharedPreferences prefs = context.getSharedPreferences("ModelDownloads", Context.MODE_PRIVATE);
                prefs.edit().putLong("currentDownloadId", newDownloadId).apply();
            } else {
                Log.d(TAG, "ALL MODELS DOWNLOADED SUCCESSFULLY!");
                // TODO: Broadcast an intent here to let your Main Activity / G1 Glasses know it's ready!
            }

        } catch (IOException e) {
            Log.e(TAG, "Failed to move file: " + e.getMessage());
        }
    }

    private void moveFile(File sourceFile, File destFile) throws IOException {
        if (!destFile.getParentFile().exists()) {
            destFile.getParentFile().mkdirs();
        }
        try (FileChannel source = new FileInputStream(sourceFile).getChannel();
             FileChannel destination = new FileOutputStream(destFile).getChannel()) {
            destination.transferFrom(source, 0, source.size());
        }
        if (sourceFile.exists()) {
            sourceFile.delete();
        }
    }
}
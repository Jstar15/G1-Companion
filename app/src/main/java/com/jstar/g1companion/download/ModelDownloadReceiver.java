package com.jstar.g1companion.download;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Turns a finished {@link DownloadManager} download into a background work request.
 *
 * The archive extraction and the file move used to run here inside {@code goAsync()}. Decompressing
 * the ~150 MB Zipformer bundle takes about two minutes on a Pixel 7, while a pending broadcast result
 * is only allowed ~10 s, so every model download raised "G1 Companion isn't responding" (ANR on
 * {@code DOWNLOAD_COMPLETE}). This receiver now only validates the download and enqueues
 * {@link ModelExtractionWorker}, which returns in milliseconds.
 */
public class ModelDownloadReceiver extends BroadcastReceiver {
    private static final String TAG = "ModelDownload";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent.getAction() == null ||
            !intent.getAction().equals(DownloadManager.ACTION_DOWNLOAD_COMPLETE)) {
            return;
        }
        long downloadId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
        if (downloadId == -1) {
            return;
        }

        Context appContext = context.getApplicationContext();
        ModelDownloader downloader = new ModelDownloader(appContext);
        if (downloader.getRunningDownloadStatus(downloadId) != DownloadManager.STATUS_SUCCESSFUL) {
            Log.e(TAG, "Download failed for ID: " + downloadId);
            return;
        }
        int urlIndex = downloader.findDownloadUrlIndex(downloadId);
        if (urlIndex == -1) {
            Log.w(TAG, "No model known for download ID " + downloadId);
            return;
        }

        Log.d(TAG, "Enqueueing extraction for: " + ModelDownloader.DOWNLOAD_NAMES[urlIndex]);
        ModelExtractionWorker.Companion.enqueue(appContext, urlIndex, downloadId);
    }
}

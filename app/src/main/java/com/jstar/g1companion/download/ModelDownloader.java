package com.jstar.g1companion.download;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import androidx.annotation.Nullable;

import java.io.File;

public class ModelDownloader {

    // Models extracted from RTranslator's DownloadFragment[cite: 4]
    public static final String[] DOWNLOAD_URLS = {
            "https://github.com/niedev/RTranslator/releases/download/2.0.0/NLLB_cache_initializer.onnx",
            "https://github.com/niedev/RTranslator/releases/download/2.0.0/NLLB_decoder.onnx",
            "https://github.com/niedev/RTranslator/releases/download/2.0.0/NLLB_embed_and_lm_head.onnx",
            "https://github.com/niedev/RTranslator/releases/download/2.0.0/NLLB_encoder.onnx",
            ZipformerModelSpec.THAI.getDownloadUrl(),
            ZipformerModelSpec.ENGLISH.getDownloadUrl(),
            ZipformerModelSpec.SPANISH.getDownloadUrl(),
            SpokenLangIdModel.DOWNLOAD_URL,
            com.jstar.g1companion.assistant.Lfm3ChatProtocol.MODEL_DOWNLOAD_URL,
    };

    public static final String[] DOWNLOAD_NAMES = {
            // NLLB
            "NLLB_cache_initializer.onnx",
            "NLLB_decoder.onnx",
            "NLLB_embed_and_lm_head.onnx",
            "NLLB_encoder.onnx",
            // Offline Speech Recognition (Zipformer INT8 ONNX)
            ZipformerModelSpec.THAI.getArchiveName(),
            ZipformerModelSpec.ENGLISH.getArchiveName(),
            ZipformerModelSpec.SPANISH.getArchiveName(),
            // Spoken language detector for Walkie Talkie Auto mode (Whisper tiny, INT8)
            SpokenLangIdModel.ARCHIVE_NAME,
            // Offline Local AI Assistant (Liquid AI LFM3-1.7B Q4_K_M GGUF)
            com.jstar.g1companion.assistant.Lfm3ChatProtocol.MODEL_FILE_NAME,
    };

    private final DownloadManager downloadManager;
    private final Context context;

    public ModelDownloader(Context context) {
        this.context = context;
        downloadManager = context.getSystemService(DownloadManager.class);
    }

    public long downloadModel(String url, String filename) {
        // DownloadManager appends "-1", "-2", ... when the destination already exists, and the
        // extractor then looked for a file name that no longer matched: every retry left another
        // ~500 MB archive behind (2.3 GB of orphans were found on the test device). Drop the old
        // copy first so a retry always lands on the same path.
        try {
            File existing = new File(context.getExternalFilesDir(null), filename);
            if (existing.exists() && !existing.delete()) {
                android.util.Log.w("ModelDownload", "Could not delete stale " + existing.getAbsolutePath());
            }
        } catch (Exception e) {
            android.util.Log.w("ModelDownload", "Could not clear stale download: " + e.getMessage());
        }
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(context, null, filename)
                .setTitle("Downloading Model: " + filename);
        return downloadManager.enqueue(request);
    }

    public long downloadModel(int index) {
        return downloadModel(DOWNLOAD_URLS[index], DOWNLOAD_NAMES[index]);
    }

    /**
     * True when a download for [url] is already queued or running.
     *
     * Without this every tap on "Download" started another copy of the same archive; because a
     * finished-but-not-yet-extracted model still reports "not downloaded", the row stayed tappable.
     */
    public boolean hasActiveDownload(String url) {
        if (url == null) return false;
        DownloadManager.Query query = new DownloadManager.Query().setFilterByStatus(
                DownloadManager.STATUS_PENDING | DownloadManager.STATUS_RUNNING);
        try (Cursor cursor = downloadManager.query(query)) {
            if (cursor == null) return false;
            int urlIndex = cursor.getColumnIndex(DownloadManager.COLUMN_URI);
            if (urlIndex < 0) return false;
            while (cursor.moveToNext()) {
                if (url.equals(cursor.getString(urlIndex))) return true;
            }
        } catch (Exception e) {
            android.util.Log.w("ModelDownload", "Could not query active downloads: " + e.getMessage());
        }
        return false;
    }

    /**
     * The on-disk path DownloadManager used for [downloadId].
     *
     * Resolving the real path (instead of assuming `<externalFilesDir>/<name>`) is what makes
     * extraction work when the manager had to pick "<name>-1.bz2".
     */
    @Nullable
    public File getDownloadedFile(long downloadId) {
        try (Cursor cursor = query(downloadId)) {
            if (cursor == null || !cursor.moveToFirst()) return null;
            int index = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI);
            if (index < 0) return null;
            String uri = cursor.getString(index);
            if (uri == null || uri.isEmpty()) return null;
            String path = uri.startsWith("file://") ? uri.substring("file://".length()) : uri;
            File file = new File(Uri.decode(path));
            return file.exists() ? file : null;
        } catch (Exception e) {
            android.util.Log.w("ModelDownload", "Could not resolve downloaded file: " + e.getMessage());
            return null;
        }
    }

    /** Deletes stray "<archive>-N" copies left by older builds. Returns how many were removed. */
    public int deleteStrayArchives(String archiveName) {
        File dir = context.getExternalFilesDir(null);
        if (dir == null) return 0;
        // "name.tar.bz2" -> "name" so both "name.tar.bz2" and "name.tar-3.bz2" match.
        String stem = archiveName;
        int dot = stem.indexOf('.');
        if (dot > 0) stem = stem.substring(0, dot);
        File[] files = dir.listFiles();
        if (files == null) return 0;
        int removed = 0;
        for (File file : files) {
            if (!file.isFile()) continue;
            if (!file.getName().startsWith(stem)) continue;
            if (file.delete()) {
                removed++;
                android.util.Log.i("ModelDownload", "Removed stray archive " + file.getName());
            }
        }
        return removed;
    }

    public Cursor query(long downloadId) {
        return downloadManager.query(new DownloadManager.Query().setFilterById(downloadId));
    }

    @Nullable
    public String getUrlFromDownload(long downloadId) {
        Cursor result = query(downloadId);
        int index = result.getColumnIndex(DownloadManager.COLUMN_URI);
        if (index >= 0 && result.moveToFirst() && result.getCount() > 0) {
            String url = result.getString(index);
            result.close();
            return url;
        }
        if(!result.isClosed()) result.close();
        return null;
    }

    public int getRunningDownloadStatus(long downloadId) {
        if (downloadId >= 0) {
            Cursor result = query(downloadId);
            int index = result.getColumnIndex(DownloadManager.COLUMN_STATUS);
            if (index >= 0 && result.moveToFirst() && result.getCount() > 0) {
                int status = result.getInt(index);
                result.close();
                return status;
            }
            if(!result.isClosed()) result.close();
        }
        return -1;
    }

    public int findDownloadUrlIndex(long downloadId) {
        String url = getUrlFromDownload(downloadId);
        if (url != null) {
            for (int i = 0; i < DOWNLOAD_URLS.length; i++) {
                if (DOWNLOAD_URLS[i].equals(url)) {
                    return i;
                }
            }
        }
        return -1;
    }

    public boolean isModelDownloaded(int index) {
        ZipformerModelSpec zipSpec = ZipformerModelSpec.findByArchiveName(DOWNLOAD_NAMES[index]);
        if (zipSpec != null) {
            return ZipformerModelSpec.isDownloaded(context, zipSpec);
        }
        if (SpokenLangIdModel.isArchive(DOWNLOAD_NAMES[index])) {
            return SpokenLangIdModel.isDownloaded(context);
        }
        File internalFile = new File(context.getFilesDir(), DOWNLOAD_NAMES[index]);
        if (internalFile.exists() && internalFile.length() > 0) {
            return true;
        }
        File externalFile = new File(context.getExternalFilesDir(null), DOWNLOAD_NAMES[index]);
        return externalFile.exists() && externalFile.length() > 0;
    }

    public static boolean isLlmModel(String name) {
        return name != null && name.toLowerCase(java.util.Locale.US).endsWith(".gguf");
    }

    public int findNextMissingModelIndex() {
        for (int i = 0; i < DOWNLOAD_NAMES.length; i++) {
            if (!isModelDownloaded(i)) return i;
        }
        return -1;
    }

    public boolean deleteModel(int index) {
        ZipformerModelSpec zipSpec = ZipformerModelSpec.findByArchiveName(DOWNLOAD_NAMES[index]);
        if (zipSpec != null) {
            return ZipformerModelSpec.deleteAll(context, zipSpec);
        }
        if (SpokenLangIdModel.isArchive(DOWNLOAD_NAMES[index])) {
            return SpokenLangIdModel.deleteAll(context);
        }
        File file = new File(context.getFilesDir(), DOWNLOAD_NAMES[index]);
        File tempFile = new File(context.getExternalFilesDir(null), DOWNLOAD_NAMES[index]);
        boolean deletedInternal = !file.exists() || file.delete();
        boolean deletedTemp = !tempFile.exists() || tempFile.delete();
        return deletedInternal && deletedTemp;
    }

    public static final String PREF_DOWNLOAD_ALL_ONNX = "downloadAllOnnx";

    // Starts downloading only missing models (NLLB bundle by default).
    public void startInitialDownload() {
        SharedPreferences prefs = context.getSharedPreferences("ModelDownloads", Context.MODE_PRIVATE);
        int nextMissingIndex = findNextMissingModelIndex();
        if (nextMissingIndex == -1) {
            prefs.edit().remove("currentDownloadId").remove(PREF_DOWNLOAD_ALL_ONNX).apply();
            return;
        }
        if (hasActiveDownload(DOWNLOAD_URLS[nextMissingIndex])) return;
        long downloadId = downloadModel(nextMissingIndex);
        prefs.edit().putLong("currentDownloadId", downloadId).apply();
    }

    /**
     * Queues every missing offline ONNX model (NLLB translation + Zipformer/Parakeet ASR,
     * never Google ML Kit) sequentially via ModelExtractionWorker.
     */
    public void startAllOnnxDownloads() {
        SharedPreferences prefs = context.getSharedPreferences("ModelDownloads", Context.MODE_PRIVATE);
        int nextMissingIndex = findNextMissingModelIndex();
        if (nextMissingIndex == -1) {
            prefs.edit().remove("currentDownloadId").remove(PREF_DOWNLOAD_ALL_ONNX).apply();
            return;
        }
        prefs.edit().putBoolean(PREF_DOWNLOAD_ALL_ONNX, true).apply();
        if (hasActiveDownload(DOWNLOAD_URLS[nextMissingIndex])) return;
        long downloadId = downloadModel(nextMissingIndex);
        prefs.edit().putLong("currentDownloadId", downloadId).apply();
    }
}
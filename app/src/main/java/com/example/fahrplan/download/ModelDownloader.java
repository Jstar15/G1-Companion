package com.example.fahrplan.download;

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
            "https://github.com/niedev/RTranslator/releases/download/2.0.0/Whisper_cache_initializer.onnx",
            "https://github.com/niedev/RTranslator/releases/download/2.0.0/Whisper_cache_initializer_batch.onnx",
            "https://github.com/niedev/RTranslator/releases/download/2.0.0/Whisper_decoder.onnx",
            "https://github.com/niedev/RTranslator/releases/download/2.0.0/Whisper_detokenizer.onnx",
            "https://github.com/niedev/RTranslator/releases/download/2.0.0/Whisper_encoder.onnx",
            "https://github.com/niedev/RTranslator/releases/download/2.0.0/Whisper_initializer.onnx",

            "https://huggingface.co/forneverworld69/whisper-tiny-onnx-android-int8/resolve/main/encoder_model_int8.onnx",
            "https://huggingface.co/forneverworld69/whisper-tiny-onnx-android-int8/resolve/main/decoder_model_int8.onnx",
            "https://huggingface.co/forneverworld69/whisper-tiny-onnx-android-int8/resolve/main/decoder_with_past_model_int8.onnx",

            "https://huggingface.co/forneverworld69/whisper-tiny-onnx-android-int8/resolve/main/Whisper_initializer_128mel.onnx",
            "https://huggingface.co/forneverworld69/whisper-tiny-onnx-android-int8/resolve/main/thai_encoder_model_int8.onnx",
            "https://huggingface.co/forneverworld69/whisper-tiny-onnx-android-int8/resolve/main/thai_decoder_model_int8.onnx",
            "https://huggingface.co/forneverworld69/whisper-tiny-onnx-android-int8/resolve/main/thai_decoder_with_past_model_int8.onnx"
    };

    public static final String[] DOWNLOAD_NAMES = {
            "NLLB_cache_initializer.onnx",
            "NLLB_decoder.onnx",
            "NLLB_embed_and_lm_head.onnx",
            "NLLB_encoder.onnx",
            "Whisper_cache_initializer.onnx",
            "Whisper_cache_initializer_batch.onnx",
            "Whisper_decoder.onnx",
            "Whisper_detokenizer.onnx",
            "Whisper_encoder.onnx",
            "Whisper_initializer.onnx",
            "encoder_model_int8.onnx",
            "decoder_model_int8.onnx",
            "decoder_with_past_model_int8.onnx",
            "Whisper_initializer_128mel.onnx",
            "thai_encoder_model_int8.onnx",
            "thai_decoder_model_int8.onnx",
            "thai_decoder_with_past_model_int8.onnx"
    };

    private final DownloadManager downloadManager;
    private final Context context;

    public ModelDownloader(Context context) {
        this.context = context;
        downloadManager = context.getSystemService(DownloadManager.class);
    }

    public long downloadModel(String url, String filename) {
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(context, null, filename)
                .setTitle("Downloading Model: " + filename);
        return downloadManager.enqueue(request);
    }

    public long downloadModel(int index) {
        return downloadModel(DOWNLOAD_URLS[index], DOWNLOAD_NAMES[index]);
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
        File file = new File(context.getFilesDir(), DOWNLOAD_NAMES[index]);
        return file.exists() && file.length() > 0;
    }

    public int findNextMissingModelIndex() {
        for (int i = 0; i < DOWNLOAD_NAMES.length; i++) {
            if (!isModelDownloaded(i)) return i;
        }
        return -1;
    }

    public boolean deleteModel(int index) {
        File file = new File(context.getFilesDir(), DOWNLOAD_NAMES[index]);
        File tempFile = new File(context.getExternalFilesDir(null), DOWNLOAD_NAMES[index]);
        boolean deletedInternal = !file.exists() || file.delete();
        boolean deletedTemp = !tempFile.exists() || tempFile.delete();
        return deletedInternal && deletedTemp;
    }

    // Starts downloading only missing models.
    public void startInitialDownload() {
        SharedPreferences prefs = context.getSharedPreferences("ModelDownloads", Context.MODE_PRIVATE);
        int nextMissingIndex = findNextMissingModelIndex();
        if (nextMissingIndex == -1) {
            prefs.edit().remove("currentDownloadId").apply();
            return;
        }
        long downloadId = downloadModel(nextMissingIndex);
        prefs.edit().putLong("currentDownloadId", downloadId).apply();
    }
}
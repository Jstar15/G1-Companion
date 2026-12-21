package com.jstar.g1companion.download

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Spoken-language identification model used by Walkie Talkie "Auto" mode.
 *
 * Whisper-tiny (multilingual) driven through sherpa-onnx `SpokenLanguageIdentification`. The two INT8
 * files total ~103 MB, far too large to ship in the APK, so it is a downloadable model on the Models
 * page like the ASR bundles (small models stay in assets).
 */
object SpokenLangIdModel {
    const val MODEL_NAME = "Spoken Language Detector (Whisper tiny ONNX)"
    const val ARCHIVE_NAME = "sherpa-onnx-whisper-tiny.tar.bz2"
    const val DOWNLOAD_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2"
    const val SIZE_LABEL = "~103 MB"
    const val MODEL_DIR_NAME = "sherpa-onnx-whisper-tiny"
    private const val ENCODER = "tiny-encoder.int8.onnx"
    private const val DECODER = "tiny-decoder.int8.onnx"

    data class Bundle(val encoder: File, val decoder: File)

    @JvmStatic
    fun isArchive(name: String?): Boolean = name == ARCHIVE_NAME

    private fun candidateDirs(context: Context): List<File> = listOfNotNull(
        File(context.filesDir, MODEL_DIR_NAME),
        context.getExternalFilesDir(null)?.let { File(it, MODEL_DIR_NAME) }
    )

    @JvmStatic
    fun resolve(context: Context): Bundle? {
        for (dir in candidateDirs(context)) {
            val encoder = File(dir, ENCODER).takeIf { it.isFile && it.length() > 0L } ?: continue
            val decoder = File(dir, DECODER).takeIf { it.isFile && it.length() > 0L } ?: continue
            return Bundle(encoder, decoder)
        }
        return null
    }

    @JvmStatic
    fun isDownloaded(context: Context): Boolean = resolve(context) != null

    @JvmStatic
    fun totalSizeBytes(context: Context): Long =
        resolve(context)?.let { it.encoder.length() + it.decoder.length() } ?: 0L

    @JvmStatic
    fun deleteAll(context: Context): Boolean {
        var ok = true
        val targets = candidateDirs(context) + listOfNotNull(
            File(context.filesDir, ARCHIVE_NAME),
            context.getExternalFilesDir(null)?.let { File(it, ARCHIVE_NAME) }
        )
        for (target in targets) {
            if (target.exists() && !target.deleteRecursively()) ok = false
        }
        return ok
    }

    /**
     * Extracts only the two INT8 files (skips the FP32 copies and test wavs) into a staging directory
     * and swaps it in once both are present, so a killed extraction never looks installed.
     */
    @JvmStatic
    fun extractFromArchive(archiveFile: File, destDir: File): Boolean {
        if (!archiveFile.exists()) return false
        val staging = File(destDir.parentFile, destDir.name + ".tmp")
        if (staging.exists()) staging.deleteRecursively()
        if (!staging.mkdirs()) return false
        val wanted = setOf(ENCODER, DECODER)
        val buffer = ByteArray(64 * 1024)
        try {
            TarArchiveInputStream(
                BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archiveFile), 64 * 1024))
            ).use { tis ->
                while (true) {
                    // The archive also holds ~150 MB of FP32 copies after the INT8 files; stop as
                    // soon as both are out instead of bzip2-decoding the rest on the phone.
                    if (wanted.all { File(staging, it).isFile }) break
                    val entry = tis.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val baseName = File(entry.name).name
                    if (baseName !in wanted) continue
                    val partFile = File(staging, "$baseName.part")
                    FileOutputStream(partFile).use { fos ->
                        var written = 0L
                        while (true) {
                            val read = tis.read(buffer)
                            if (read <= 0) break
                            fos.write(buffer, 0, read)
                            written += read
                        }
                        fos.fd.sync()
                        if (entry.size > 0 && written != entry.size) {
                            throw java.io.IOException("Short read for $baseName: $written/${entry.size}")
                        }
                    }
                    if (!partFile.renameTo(File(staging, baseName))) {
                        partFile.copyTo(File(staging, baseName), overwrite = true)
                        partFile.delete()
                    }
                }
            }
        } catch (e: Exception) {
            staging.deleteRecursively()
            throw e
        }
        if (wanted.any { File(staging, it).let { f -> !f.isFile || f.length() == 0L } }) {
            staging.deleteRecursively()
            return false
        }
        if (destDir.exists() && !destDir.deleteRecursively()) {
            staging.deleteRecursively()
            return false
        }
        if (!staging.renameTo(destDir)) {
            staging.deleteRecursively()
            return false
        }
        archiveFile.delete()
        return true
    }
}

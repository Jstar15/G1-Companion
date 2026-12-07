package com.example.fahrplan.download

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Manages the on-device `sherpa-onnx-zipformer-thai-2024-06-20` INT8 model bundle (~150 MB).
 * Downloads via the Models screen (`ModelDownloader`) and extracts only the 4 required INT8 files.
 */
object ZipformerThaiModelFiles {
    const val ARCHIVE_NAME = "sherpa-onnx-zipformer-thai-2024-06-20.tar.bz2"
    const val DOWNLOAD_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$ARCHIVE_NAME"
    const val MODEL_DIR_NAME = "sherpa-onnx-zipformer-thai-2024-06-20"

    const val ENCODER_FILE = "encoder-epoch-12-avg-5.int8.onnx"
    const val DECODER_FILE = "decoder-epoch-12-avg-5.int8.onnx"
    const val JOINER_FILE = "joiner-epoch-12-avg-5.int8.onnx"
    const val TOKENS_FILE = "tokens.txt"

    val REQUIRED_FILES = listOf(ENCODER_FILE, DECODER_FILE, JOINER_FILE, TOKENS_FILE)

    @JvmStatic
    fun resolveModelDir(context: Context): File? {
        val candidates = listOfNotNull(
            File(context.filesDir, MODEL_DIR_NAME),
            context.getExternalFilesDir(null)?.let { File(it, MODEL_DIR_NAME) }
        )
        return candidates.firstOrNull { dir ->
            REQUIRED_FILES.all { name ->
                val f = File(dir, name)
                f.exists() && f.length() > 0L
            }
        }
    }

    @JvmStatic
    fun isDownloaded(context: Context): Boolean = resolveModelDir(context) != null

    @JvmStatic
    fun totalSizeBytes(context: Context): Long {
        val dir = resolveModelDir(context) ?: return 0L
        return REQUIRED_FILES.sumOf { File(dir, it).length() }
    }

    @JvmStatic
    fun deleteAll(context: Context): Boolean {
        val targets = listOfNotNull(
            File(context.filesDir, MODEL_DIR_NAME),
            File(context.filesDir, ARCHIVE_NAME),
            context.getExternalFilesDir(null)?.let { File(it, MODEL_DIR_NAME) },
            context.getExternalFilesDir(null)?.let { File(it, ARCHIVE_NAME) }
        )
        var allOk = true
        for (target in targets) {
            if (target.exists() && !target.deleteRecursively()) {
                allOk = false
            }
        }
        return allOk
    }

    /**
     * Streams a downloaded `.tar.bz2` archive and extracts ONLY the 4 required INT8 files into [destDir],
     * skipping the ~600 MB FP32 duplicates and deleting the archive once done.
     */
    @JvmStatic
    fun extractInt8FromArchive(archiveFile: File, destDir: File): Boolean {
        if (!archiveFile.exists()) return false
        if (!destDir.exists()) destDir.mkdirs()

        val wanted = REQUIRED_FILES.toSet()
        val extracted = mutableSetOf<String>()
        val buffer = ByteArray(64 * 1024)

        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis, 64 * 1024).use { bis ->
                BZip2CompressorInputStream(bis).use { bzis ->
                    TarArchiveInputStream(bzis).use { tis ->
                        while (true) {
                            val entry = tis.nextEntry ?: break
                            if (entry.isDirectory) continue
                            val baseName = File(entry.name).name
                            if (baseName !in wanted) continue

                            val outFile = File(destDir, baseName)
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val read = tis.read(buffer)
                                    if (read <= 0) break
                                    fos.write(buffer, 0, read)
                                }
                            }
                            extracted.add(baseName)
                            if (extracted.size == wanted.size) break
                        }
                    }
                }
            }
        }

        val ok = REQUIRED_FILES.all { name ->
            val f = File(destDir, name)
            f.exists() && f.length() > 0L
        }
        if (ok) {
            archiveFile.delete()
        }
        return ok
    }
}

package com.example.fahrplan.download

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class ZipformerResolvedBundle(
    val dir: File,
    val encoder: File,
    val decoder: File,
    val joiner: File,
    val tokens: File
)

data class ZipformerModelSpec(
    val modelName: String,
    val languageCode: String,
    val archiveName: String,
    val modelDirName: String,
    val downloadUrl: String,
    val estimatedSizeLabel: String,
    val normalizeThaiSaraAm: Boolean = false,
    /**
     * sherpa-onnx `OfflineModelConfig.modelType`. `transducer` (the sherpa-onnx default) covers the
     * k2 Zipformer exports; `nemo_transducer` is required for NVIDIA NeMo Parakeet TDT/RNNT exports,
     * whose encoder layout differs.
     */
    val modelType: String = "transducer",
    /** True when the model already emits punctuation + casing, so no text post-pass is needed. */
    val emitsPunctuationAndCase: Boolean = false
) {
    companion object {
        private const val BASE_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"

        @JvmField
        val THAI = ZipformerModelSpec(
            modelName = "Offline Thai (Zipformer ONNX)",
            languageCode = "th",
            archiveName = "sherpa-onnx-zipformer-thai-2024-06-20.tar.bz2",
            modelDirName = "sherpa-onnx-zipformer-thai-2024-06-20",
            downloadUrl = "${BASE_URL}sherpa-onnx-zipformer-thai-2024-06-20.tar.bz2",
            estimatedSizeLabel = "~150 MB",
            normalizeThaiSaraAm = true
        )

        /**
         * English offline ASR: NVIDIA Parakeet TDT 0.6B (unified, English-only) INT8 ONNX.
         *
         * Upgraded 2026-12-12 from `sherpa-onnx-zipformer-en-libriheavy-20230830-medium-punct-case`
         * (2023 medium Zipformer, ~85 MB). Parakeet is the current accuracy leader for offline
         * English and still decodes far faster than real time (RTF ~0.03), so it costs no latency
         * headroom. Trade-off: the INT8 encoder is ~622 MB on disk, so the FIRST download+extract is
         * slow and the recognizer needs ~650 MB of native RAM while loaded.
         */
        @JvmField
        val ENGLISH = ZipformerModelSpec(
            modelName = "Offline English (Parakeet TDT 0.6B ONNX)",
            languageCode = "en",
            archiveName = "sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-non-streaming.tar.bz2",
            modelDirName = "sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-non-streaming",
            downloadUrl = "${BASE_URL}sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-non-streaming.tar.bz2",
            estimatedSizeLabel = "~635 MB",
            normalizeThaiSaraAm = false,
            modelType = "nemo_transducer",
            emitsPunctuationAndCase = true
        )

        /** The 2023 Zipformer English model that [ENGLISH] replaced; only used for pref migration. */
        private const val LEGACY_ENGLISH_MODEL_NAME = "Offline English (Zipformer ONNX)"

        /**
         * Rewrite a model name stored before the Parakeet upgrade so an existing install keeps a
         * working engine selection instead of silently falling through to the cloud/native path.
         */
        @JvmStatic
        fun migrateLegacyModelName(name: String?): String? =
            if (name == LEGACY_ENGLISH_MODEL_NAME) ENGLISH.modelName else name

        @JvmField
        val ALL = listOf(THAI, ENGLISH)

        @JvmStatic
        fun findByModelName(name: String?): ZipformerModelSpec? =
            ALL.firstOrNull { it.modelName == name }

        @JvmStatic
        fun findByArchiveName(archiveName: String?): ZipformerModelSpec? =
            ALL.firstOrNull { it.archiveName == archiveName }

        private fun findRoleFile(dir: File, prefix: String): File? {
            val files = dir.listFiles() ?: return null
            val int8 = files.firstOrNull {
                it.isFile && it.length() > 0L &&
                    it.name.startsWith(prefix) && it.name.endsWith(".int8.onnx")
            }
            if (int8 != null) return int8
            return files.firstOrNull {
                it.isFile && it.length() > 0L &&
                    it.name.startsWith(prefix) && it.name.endsWith(".onnx")
            }
        }

        @JvmStatic
        fun resolveBundle(context: Context, spec: ZipformerModelSpec): ZipformerResolvedBundle? {
            val candidates = listOfNotNull(
                File(context.filesDir, spec.modelDirName),
                context.getExternalFilesDir(null)?.let { File(it, spec.modelDirName) }
            )
            for (dir in candidates) {
                if (!dir.isDirectory) continue
                val encoder = findRoleFile(dir, "encoder") ?: continue
                val decoder = findRoleFile(dir, "decoder") ?: continue
                val joiner = findRoleFile(dir, "joiner") ?: continue
                val tokens = File(dir, "tokens.txt").takeIf { it.isFile && it.length() > 0L } ?: continue
                return ZipformerResolvedBundle(dir, encoder, decoder, joiner, tokens)
            }
            return null
        }

        @JvmStatic
        fun isDownloaded(context: Context, spec: ZipformerModelSpec): Boolean =
            resolveBundle(context, spec) != null

        @JvmStatic
        fun totalSizeBytes(context: Context, spec: ZipformerModelSpec): Long {
            val bundle = resolveBundle(context, spec) ?: return 0L
            return bundle.encoder.length() + bundle.decoder.length() + bundle.joiner.length() + bundle.tokens.length()
        }

        @JvmStatic
        fun deleteAll(context: Context, spec: ZipformerModelSpec): Boolean {
            val targets = listOfNotNull(
                File(context.filesDir, spec.modelDirName),
                File(context.filesDir, spec.archiveName),
                context.getExternalFilesDir(null)?.let { File(it, spec.modelDirName) },
                context.getExternalFilesDir(null)?.let { File(it, spec.archiveName) }
            )
            var allOk = true
            for (target in targets) {
                if (target.exists() && !target.deleteRecursively()) {
                    allOk = false
                }
            }
            return allOk
        }

        private fun isWantedModelFile(baseName: String): Boolean {
            if (baseName == "tokens.txt") return true
            if (!baseName.endsWith(".onnx")) return false
            // Always prefer INT8 encoder (skip huge ~250-600 MB FP32 encoder)
            if (baseName.startsWith("encoder")) return baseName.endsWith(".int8.onnx")
            // Decoder & joiner are tiny (~1-5 MB) and some releases ship FP32 only for them
            return baseName.startsWith("decoder") || baseName.startsWith("joiner")
        }

        /**
         * Streams a downloaded `.tar.bz2` archive and extracts ONLY the required transducer files
         * (`encoder*.int8.onnx`, `decoder*.onnx`, `joiner*.onnx`, `tokens.txt`),
         * skipping huge FP32 encoders and deleting the archive once verified.
         */
        @JvmStatic
        fun extractInt8FromArchive(archiveFile: File, destDir: File): Boolean {
            if (!archiveFile.exists()) return false
            if (!destDir.exists()) destDir.mkdirs()

            val buffer = ByteArray(64 * 1024)

            FileInputStream(archiveFile).use { fis ->
                BufferedInputStream(fis, 64 * 1024).use { bis ->
                    BZip2CompressorInputStream(bis).use { bzis ->
                        TarArchiveInputStream(bzis).use { tis ->
                            while (true) {
                                val entry = tis.nextEntry ?: break
                                if (entry.isDirectory) continue
                                val baseName = File(entry.name).name
                                if (!isWantedModelFile(baseName)) continue

                                val outFile = File(destDir, baseName)
                                FileOutputStream(outFile).use { fos ->
                                    while (true) {
                                        val read = tis.read(buffer)
                                        if (read <= 0) break
                                        fos.write(buffer, 0, read)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val ok = findRoleFile(destDir, "encoder") != null &&
                findRoleFile(destDir, "decoder") != null &&
                findRoleFile(destDir, "joiner") != null &&
                File(destDir, "tokens.txt").let { it.isFile && it.length() > 0L }
            if (ok) {
                archiveFile.delete()
            }
            return ok
        }
    }
}

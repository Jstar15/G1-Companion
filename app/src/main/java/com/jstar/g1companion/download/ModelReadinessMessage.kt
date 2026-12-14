package com.jstar.g1companion.download

import android.content.Context
import java.io.File

/**
 * One consistent "this model is not installed" message for every surface that can start an offline
 * engine (Live Translate, Transcribe, Walkie Talkie, Quick Note, Text Translate).
 *
 * Before this, each surface either started anyway and looked like it was listening while nothing
 * happened, spun on a "Loading…" state forever, or showed a raw error code. Screens render the
 * returned string in their existing red error banner, so the user is told exactly which model is
 * missing and where to get it.
 *
 * The readiness rules are pure file checks so they can be unit-tested on the JVM.
 */
object ModelReadinessMessage {

    /** Where the user installs models; kept as one string so every message points at the same place. */
    const val SETTINGS_LOCATION = "Settings \u2192 Speech Models"

    /**
     * Downloaded ONNX files the local NLLB translation engine requires in `filesDir`.
     * `sentencepiece_bpe.model` is bundled in `assets/` and copied by `Translator` on first init,
     * so it must not be required here before initialization runs.
     */
    val NLLB_REQUIRED_FILES = listOf(
        "NLLB_encoder.onnx",
        "NLLB_decoder.onnx",
        "NLLB_embed_and_lm_head.onnx",
        "NLLB_cache_initializer.onnx"
    )

    /** Friendly name used when the *translation* model is the missing one. */
    const val LOCAL_TRANSLATION_DISPLAY_NAME = "The local translation model (Local ONNX)"

    /** The exact model-selection string for the local NLLB engine. */
    const val LOCAL_TRANSLATION_ENGINE = "Local ONNX"

    /**
     * The one message every surface shows.
     *
     * `"<Model Name> is not downloaded yet. Open Settings → Speech Models to download it, or switch to
     * another model."`
     */
    fun missing(modelName: String): String =
        "$modelName is not downloaded yet. Open $SETTINGS_LOCATION to download it, " +
            "or switch to another model."

    /** True when the selected translation engine runs the local NLLB model. */
    fun isLocalTranslationEngine(engine: String?): Boolean =
        engine != null && engine.trim().equals(LOCAL_TRANSLATION_ENGINE, ignoreCase = true)

    /** NLLB files that are absent (or empty) in [filesDir]. */
    fun nllbMissingFiles(filesDir: File): List<String> =
        NLLB_REQUIRED_FILES.filter { name ->
            val file = File(filesDir, name)
            !file.isFile || file.length() <= 0L
        }

    fun nllbReady(filesDir: File): Boolean = nllbMissingFiles(filesDir).isEmpty()

    /**
     * Message for a selected offline ASR model, or null when it is installed (or not an offline
     * model at all, e.g. "Native (Android)" which needs no download).
     */
    @JvmStatic
    fun asrMessage(context: Context, modelName: String?): String? {
        val spec = ZipformerModelSpec.findByModelName(modelName) ?: return null
        return if (ZipformerModelSpec.isDownloaded(context, spec)) null else missing(spec.modelName)
    }

    /** Message for the selected translation engine, or null when it can run. */
    @JvmStatic
    fun translationMessage(context: Context, engine: String?): String? {
        if (!isLocalTranslationEngine(engine)) return null
        return if (nllbReady(context.filesDir)) null else missing(LOCAL_TRANSLATION_DISPLAY_NAME)
    }

    /** True when the local LFM3-1.7B GGUF model file exists and is non-empty in [filesDir]. */
    fun lfm3Ready(filesDir: File): Boolean {
        val file = File(filesDir, com.jstar.g1companion.assistant.Lfm3ChatProtocol.MODEL_FILE_NAME)
        return file.isFile && file.length() > 0L
    }

    /** Message for the local LFM3-1.7B AI assistant model, or null when installed. */
    @JvmStatic
    fun lfm3Message(context: Context): String? =
        if (lfm3Ready(context.filesDir)) null
        else missing(com.jstar.g1companion.assistant.Lfm3ChatProtocol.MODEL_NAME)
}

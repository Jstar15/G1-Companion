package com.jstar.g1companion.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test
import java.io.File

/**
 * Commit 3: every offline engine must say the same thing when its model is missing, and stop before
 * pretending to listen/translate.
 */
class ModelReadinessMessageTest {

    private val tempDirs = mutableListOf<File>()

    private fun filesDir(): File =
        File.createTempFile("files", "").let { probe ->
            probe.delete()
            probe.mkdirs()
            tempDirs.add(probe)
            probe
        }

    @After
    fun cleanUp() {
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
        tempDirs.clear()
    }

    @Test
    fun `message names the model and where to download it`() {
        val text = ModelReadinessMessage.missing("Offline Thai (Zipformer ONNX)")
        assertEquals(
            "Offline Thai (Zipformer ONNX) is not downloaded yet. " +
                "Open Settings \u2192 Speech Models to download it, or switch to another model.",
            text
        )
        assertTrue(text.contains("Settings \u2192 Speech Models"))
        assertTrue(text.contains("switch to another model"))
    }

    @Test
    fun `nllb is not ready on an empty files dir and reports every file`() {
        val dir = filesDir()
        assertFalse(ModelReadinessMessage.nllbReady(dir))
        assertEquals(ModelReadinessMessage.NLLB_REQUIRED_FILES, ModelReadinessMessage.nllbMissingFiles(dir))
        assertEquals(4, ModelReadinessMessage.NLLB_REQUIRED_FILES.size)
        assertFalse(ModelReadinessMessage.NLLB_REQUIRED_FILES.contains("sentencepiece_bpe.model"))
    }

    @Test
    fun `nllb is ready only when every required file exists and is non-empty`() {
        val dir = filesDir()
        ModelReadinessMessage.NLLB_REQUIRED_FILES.forEach { File(dir, it).writeText("x") }
        assertTrue(ModelReadinessMessage.nllbReady(dir))
        assertTrue(ModelReadinessMessage.nllbMissingFiles(dir).isEmpty())

        // An empty file is as unusable as a missing one.
        File(dir, "NLLB_decoder.onnx").writeText("")
        assertEquals(listOf("NLLB_decoder.onnx"), ModelReadinessMessage.nllbMissingFiles(dir))
        assertFalse(ModelReadinessMessage.nllbReady(dir))

        // So is a directory with the right name.
        File(dir, "NLLB_encoder.onnx").delete()
        File(dir, "NLLB_encoder.onnx").mkdirs()
        assertTrue(ModelReadinessMessage.nllbMissingFiles(dir).contains("NLLB_encoder.onnx"))
    }

    @Test
    fun `only the local onnx engine requires the nllb files`() {
        assertTrue(ModelReadinessMessage.isLocalTranslationEngine("Local ONNX"))
        assertTrue(ModelReadinessMessage.isLocalTranslationEngine("local onnx"))
        assertFalse(ModelReadinessMessage.isLocalTranslationEngine("gpt-4o-mini"))
        assertFalse(ModelReadinessMessage.isLocalTranslationEngine("Google Offline"))
        assertFalse(ModelReadinessMessage.isLocalTranslationEngine(null))
        assertFalse(ModelReadinessMessage.isLocalTranslationEngine(""))
    }

    @Test
    fun `local engine selection advertises the local model name in its message`() {
        val message = ModelReadinessMessage.missing(
            ModelReadinessMessage.LOCAL_TRANSLATION_DISPLAY_NAME
        )
        assertTrue(message.startsWith("The local translation model (Local ONNX) is not downloaded yet."))
    }

    @Test
    fun `offline asr specs are the downloaded models and native needs nothing`() {
        // Every downloadable offline ASR model is matched by name; anything else (e.g. the
        // on-device "Native (Android)" recogniser) has no download to check.
        assertTrue(ZipformerModelSpec.findByModelName("Offline Thai (Zipformer ONNX)") != null)
        assertTrue(ZipformerModelSpec.findByModelName("Offline English (Parakeet TDT 0.6B ONNX)") != null)
        assertTrue(ZipformerModelSpec.findByModelName("Offline Spanish (Parakeet TDT 0.6B ONNX)") != null)
        assertNull(ZipformerModelSpec.findByModelName("Native (Android)"))
        assertNull(ZipformerModelSpec.findByModelName("Cloud Whisper"))
        assertNull(ZipformerModelSpec.findByModelName(null))
    }

    @Test
    fun `every message ends the same way so the banner reads consistently`() {
        val suffix = "is not downloaded yet. Open Settings \u2192 Speech Models to download it, " +
            "or switch to another model."
        for (name in listOf(
            "Offline Thai (Zipformer ONNX)",
            "Offline English (Parakeet TDT 0.6B ONNX)",
            "Offline Spanish (Parakeet TDT 0.6B ONNX)",
            ModelReadinessMessage.LOCAL_TRANSLATION_DISPLAY_NAME
        )) {
            assertTrue(ModelReadinessMessage.missing(name).endsWith(suffix))
        }
    }

    @Test
    fun `lfm3 readiness requires non-empty gguf file`() {
        val dir = filesDir()
        assertFalse(ModelReadinessMessage.lfm3Ready(dir))
        val gguf = File(dir, com.jstar.g1companion.assistant.Lfm3ChatProtocol.MODEL_FILE_NAME)
        gguf.writeText("")
        assertFalse(ModelReadinessMessage.lfm3Ready(dir))
        gguf.writeText("gguf-bytes")
        assertTrue(ModelReadinessMessage.lfm3Ready(dir))
    }
}

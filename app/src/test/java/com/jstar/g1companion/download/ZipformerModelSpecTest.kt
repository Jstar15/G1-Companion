package com.jstar.g1companion.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The English offline engine moved from the 2023 `zipformer-en-libriheavy` export to NVIDIA
 * Parakeet TDT 0.6B (INT8 ONNX). Two things must stay pinned so the swap cannot silently regress:
 *  - the spec must declare the `nemo_transducer` model type (Parakeet will not load as `transducer`),
 *  - a preference stored before the swap must keep resolving to a real engine.
 */
class ZipformerModelSpecTest {

    @Test
    fun `english spec targets the parakeet nemo transducer bundle`() {
        val en = ZipformerModelSpec.ENGLISH
        assertEquals("en", en.languageCode)
        assertEquals("nemo_transducer", en.modelType)
        assertEquals(
            "sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-non-streaming.tar.bz2",
            en.archiveName
        )
        assertEquals(en.modelName, ZipformerModelSpec.findByModelName(en.modelName)?.modelName)
        assertEquals(en.modelName, ZipformerModelSpec.findByArchiveName(en.archiveName)?.modelName)
    }

    @Test
    fun `thai spec keeps the default sherpa-onnx transducer type`() {
        assertEquals("transducer", ZipformerModelSpec.THAI.modelType)
    }

    @Test
    fun `legacy english zipformer preference migrates to the parakeet model`() {
        assertEquals(
            ZipformerModelSpec.ENGLISH.modelName,
            ZipformerModelSpec.migrateLegacyModelName("Offline English (Zipformer ONNX)")
        )
    }

    @Test
    fun `other stored model names are left untouched`() {
        assertEquals("Native (Android)", ZipformerModelSpec.migrateLegacyModelName("Native (Android)"))
        assertEquals(
            ZipformerModelSpec.THAI.modelName,
            ZipformerModelSpec.migrateLegacyModelName(ZipformerModelSpec.THAI.modelName)
        )
        assertNull(ZipformerModelSpec.migrateLegacyModelName(null))
    }

    /**
     * Spanish rides the same `nemo_transducer` bundle family as English. Pinning the archive and
     * model type here means a future "let's use a Spanish-only export" swap cannot land without an
     * explicit test change, and the 1:1 language rule stays intact.
     */
    @Test
    fun `spanish spec reuses the parakeet v3 nemo transducer bundle`() {
        val es = ZipformerModelSpec.SPANISH
        assertEquals("es", es.languageCode)
        assertEquals("nemo_transducer", es.modelType)
        assertEquals(
            "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
            es.archiveName
        )
        assertEquals(
            "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            es.modelDirName
        )
        // Parakeet v3 emits punctuation and casing, so no text post-pass is needed.
        assertTrue(es.emitsPunctuationAndCase)
        // The Thai sara-am cleanup must never run on Spanish output.
        assertFalse(es.normalizeThaiSaraAm)
        assertEquals(es.modelName, ZipformerModelSpec.findByModelName(es.modelName)?.modelName)
        assertEquals(es.modelName, ZipformerModelSpec.findByArchiveName(es.archiveName)?.modelName)
    }

    /**
     * The Models page is generated from `ModelDownloader.DOWNLOAD_NAMES`. A spec that is selectable
     * in the language picker but has no row there would be "available" yet impossible to install.
     */
    @Test
    fun `every offline bundle has a models page download row`() {
        val installable = ModelDownloader.DOWNLOAD_NAMES.toSet()
        for (spec in ZipformerModelSpec.ALL) {
            assertTrue(
                "${spec.modelName} has no Models page download row",
                spec.archiveName in installable
            )
            // The Models page labels each row from the archive name it downloaded, so the friendly
            // model name only appears if this lookup round-trips.
            assertEquals(
                spec.modelName,
                ZipformerModelSpec.findByArchiveName(spec.archiveName)?.modelName
            )
        }
    }

    /** `downloadModel(index)` reads both arrays by the same index, so they can never drift. */
    @Test
    fun `download urls and names stay index aligned`() {
        assertEquals(
            ModelDownloader.DOWNLOAD_URLS.size.toLong(),
            ModelDownloader.DOWNLOAD_NAMES.size.toLong()
        )
    }
}

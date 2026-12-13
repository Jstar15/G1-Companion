package com.jstar.g1companion.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}

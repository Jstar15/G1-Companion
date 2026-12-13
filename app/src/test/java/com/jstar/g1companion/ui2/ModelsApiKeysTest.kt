package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.screens.G1ModelRow
import com.jstar.g1companion.ui2.screens.maskApiKey
import com.jstar.g1companion.ui2.screens.modelStatusLabel
import org.junit.Assert.assertEquals
import org.junit.Test

/** Labels for the Models and API Keys pages. */
class ModelsApiKeysTest {

    private fun row(downloaded: Boolean = false, downloading: Boolean = false, progress: Float = 0f) =
        G1ModelRow(
            name = "NLLB_decoder.onnx",
            detail = "170.8 MB",
            isDownloaded = downloaded,
            progress = progress,
            isDownloading = downloading
        )

    @Test
    fun `downloaded models read as ready`() {
        assertEquals("Ready", modelStatusLabel(row(downloaded = true)))
    }

    @Test
    fun `downloading models show percent`() {
        assertEquals("42%", modelStatusLabel(row(downloading = true, progress = 0.42f)))
    }

    @Test
    fun `idle models offer download`() {
        assertEquals("Download", modelStatusLabel(row()))
    }

    @Test
    fun `api keys are masked to prefix and suffix`() {
        assertEquals("sk-...6dc9", maskApiKey("sk-abcdefghijkl6dc9"))
        assertEquals("Not set", maskApiKey("   "))
    }
}

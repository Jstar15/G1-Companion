package com.g1.companion.v2.display

import com.g1.companion.v2.core.G1DisplayManager
import com.g1.companion.v2.dto.Subtitle
import com.g1.companion.v2.interfaces.GlassesRenderer

class G1GlassesRenderer(
    private val displayManager: G1DisplayManager
) : GlassesRenderer {

    override suspend fun renderSubtitle(subtitle: Subtitle) {
        val textToDisplay = if (subtitle.translatedText.isNotBlank()) {
            subtitle.translatedText
        } else {
            subtitle.originalText
        }
        displayManager.displayText(textToDisplay)
    }

    override suspend fun clear() {
        displayManager.clear()
    }
}

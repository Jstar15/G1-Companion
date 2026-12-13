package com.jstar.g1companion.ui2.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the design tokens to the values sampled from the shipped Even G1 app.
 * If a token drifts during page work, this test fails before the screenshots do.
 */
class G1ThemeTokensTest {

    @Test
    fun `surface tokens match the sampled reference palette`() {
        assertEquals(Color(0xFF2A2A2A), G1Colors.Background)
        assertEquals(Color(0xFF232323), G1Colors.Surface)
        assertEquals(Color(0xFF252525), G1Colors.SurfaceAlt)
    }

    @Test
    fun `type colours match the sampled reference palette`() {
        assertEquals(Color(0xFFD3D3D3), G1Colors.TextPrimary)
        assertEquals(Color(0xFF919191), G1Colors.TextSecondary)
        assertEquals(Color(0xFF656565), G1Colors.TextDim)
        assertEquals(Color(0xFFEEEEEE), G1Colors.TextBright)
    }

    @Test
    fun `accents match the reference`() {
        assertEquals(Color(0xFF5C8EDC), G1Colors.Accent)
        assertEquals(Color(0xFFFF453A), G1Colors.Alert)
        assertEquals(Color(0xFFFEF991), G1Colors.Highlight)
        assertEquals(Color(0xFF5FC95A), G1Colors.Success)
    }

    @Test
    fun `cards are darker than the page - the reference inverts elevation`() {
        val surface = G1Colors.Surface
        val background = G1Colors.Background
        val surfaceLuma = 0.299f * surface.red + 0.587f * surface.green + 0.114f * surface.blue
        val backgroundLuma = 0.299f * background.red + 0.587f * background.green + 0.114f * background.blue
        assertEquals(true, surfaceLuma < backgroundLuma)
    }

    /**
     * Re-measured against docs/ui-reference at the device density override (356 dpi = 2.225 px/dp):
     * the reference cards sit at 20 dp, rows are 165 px apart (74 dp) and chevrons are 24 dp.
     */
    @Test
    fun `layout metrics match the measured dp values`() {
        assertEquals(20f, G1Dimens.ScreenPadding.value)
        assertEquals(12f, G1Dimens.Gutter.value)
        assertEquals(56f, G1Dimens.HeaderHeight.value)
        assertEquals(74f, G1Dimens.RowHeight.value)
        assertEquals(14f, G1Dimens.CardRadius.value)
        assertEquals(140f, G1Dimens.GridCardFixedHeight.value)
        assertEquals(24f, G1Dimens.Chevron.value)
    }

    @Test
    fun `row labels match the reference text size`() {
        assertEquals(19f, G1Type.RowLabel.fontSize.value)
        assertEquals(15.5f, G1Type.SectionHeader.fontSize.value)
    }
}

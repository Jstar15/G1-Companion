package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.screens.G1ReadPaces
import com.jstar.g1companion.ui2.screens.readPaceLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Labels and preset sanity for the Companion settings page. */
class CompanionSettingsTest {

    @Test
    fun `read pace labels are two decimal places with an x suffix`() {
        assertEquals("1.00x", readPaceLabel(1.0f))
        assertEquals("1.20x", readPaceLabel(1.2f))
        assertEquals("2.00x", readPaceLabel(2f))
    }

    @Test
    fun `presets are ascending and bracketed around the default`() {
        assertTrue(G1ReadPaces.contains(1.0f))
        assertEquals(G1ReadPaces.sorted(), G1ReadPaces)
    }
}

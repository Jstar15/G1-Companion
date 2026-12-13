package com.jstar.g1companion.ui2

import com.jstar.g1companion.ui2.screens.formatMac
import org.junit.Assert.assertEquals
import org.junit.Test

/** MAC/serial formatting shown on the Device Info page. */
class DeviceInfoFormatTest {

    @Test
    fun `formats a concatenated stem id as a colon mac`() {
        assertEquals("D3:31:26:D4:04:0D", formatMac("D33126D4040D"))
    }

    @Test
    fun `blank or missing ids render as an em dash`() {
        assertEquals("—", formatMac(null))
        assertEquals("—", formatMac(""))
    }
}

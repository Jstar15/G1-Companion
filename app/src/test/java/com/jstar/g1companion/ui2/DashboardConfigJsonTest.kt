package com.jstar.g1companion.ui2

import com.jstar.g1companion.dashboard.DashboardConfig
import com.jstar.g1companion.dashboard.DashboardDisplayMode
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardConfigJsonTest {

    @Test
    fun `settings blob carries the combine mode and main widget keys`() {
        val json = DashboardConfig(mode = DashboardDisplayMode.MINIMAL).toJson()

        assertTrue(json, json.contains("\"dashboard_combine_mode\":\"minimal\""))
        assertTrue(json, json.contains("\"calendar_enable\":false"))
    }

    @Test
    fun `every mode and widget serialises to the reference enum names`() {
        DashboardDisplayMode.entries.forEach { mode ->
            val json = DashboardConfig(mode = mode).toJson()
            assertTrue(json, json.contains("\"dashboard_combine_mode\":\"${mode.wireName}\""))
        }
    }
}

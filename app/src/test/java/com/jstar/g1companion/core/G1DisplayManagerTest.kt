package com.jstar.g1companion.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertNotNull
import org.junit.Test

class G1DisplayManagerTest {

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val displayManager = G1DisplayManager(testScope)

    @Test
    fun testDisplayManagerInitialization() {
        assertNotNull(displayManager)
    }
}

package com.saksham.cailin.engine

import com.saksham.cailin.data.EngineMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineRoutingPolicyTest {

    @Test
    fun localMode_defaultsToLocalWhenOfflineOrNoKey() {
        val backend = EngineRoutingPolicy.resolveBackend(
            requestedMode = EngineMode.LOCAL,
            localAiEnabled = true,
            isOnline = false,
            hasApiKey = false,
            cloudFallbackTriggered = false
        )
        assertEquals(ActiveAiBackend.LOCAL, backend)
        assertTrue(EngineRoutingPolicy.isOfflineModeActive(isOnline = false, activeBackend = backend))
    }

    @Test
    fun cloudMode_fallsBackToLocalWhenOffline() {
        val backend = EngineRoutingPolicy.resolveBackend(
            requestedMode = EngineMode.CLOUD,
            localAiEnabled = true,
            isOnline = false,
            hasApiKey = true,
            cloudFallbackTriggered = false
        )
        assertEquals(ActiveAiBackend.LOCAL, backend)
        assertTrue(EngineRoutingPolicy.isOfflineModeActive(isOnline = false, activeBackend = backend))
    }

    @Test
    fun cloudMode_usesCloudWhenOnlineWithKeyAndNoFallback() {
        val backend = EngineRoutingPolicy.resolveBackend(
            requestedMode = EngineMode.CLOUD,
            localAiEnabled = true,
            isOnline = true,
            hasApiKey = true,
            cloudFallbackTriggered = false
        )
        assertEquals(ActiveAiBackend.CLOUD, backend)
        assertFalse(EngineRoutingPolicy.isOfflineModeActive(isOnline = true, activeBackend = backend))
    }

    @Test
    fun cloudFallbackTrigger_switchesToLocalEvenWhenOnline() {
        val backend = EngineRoutingPolicy.resolveBackend(
            requestedMode = EngineMode.CLOUD,
            localAiEnabled = true,
            isOnline = true,
            hasApiKey = true,
            cloudFallbackTriggered = true
        )
        assertEquals(ActiveAiBackend.LOCAL, backend)
        assertTrue(EngineRoutingPolicy.isOfflineModeActive(isOnline = true, activeBackend = backend))
    }
}

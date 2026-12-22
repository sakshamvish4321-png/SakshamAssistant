package com.saksham.cailin.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineActionRouterTest {

    @Test
    fun flashlightAndHinglishCommands_matchDeterministically() {
        val on = OfflineActionRouter.matchCommand("turn on flashlight")
        assertNotNull(on)
        assertEquals("set_flashlight", on!!.toolName)
        assertTrue(on.args.get("on").asBoolean)

        val off = OfflineActionRouter.matchCommand("torch band karo")
        assertNotNull(off)
        assertEquals("set_flashlight", off!!.toolName)
        assertEquals(false, off.args.get("on").asBoolean)
    }

    @Test
    fun timerAndOpenApp_respectSafetyBlocks() {
        val timer = OfflineActionRouter.matchCommand("set timer for 5 minutes")
        assertNotNull(timer)
        assertEquals("set_timer", timer!!.toolName)
        assertEquals(300, timer.args.get("seconds").asInt)

        val blocked = OfflineActionRouter.matchCommand("open gpay")
        assertNotNull(blocked)
        assertEquals("blocked_notice", blocked!!.toolName)
    }

    @Test
    fun regularQuestion_returnsNullSoLocalLlmHandlesIt() {
        assertNull(OfflineActionRouter.matchCommand("explain photosynthesis in simple words"))
    }
}

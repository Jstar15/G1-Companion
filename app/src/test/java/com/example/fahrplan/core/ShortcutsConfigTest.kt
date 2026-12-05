package com.example.fahrplan.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortcutsConfigTest {

    @Test
    fun `default actions match expected hardware ergonomics`() {
        assertEquals(G1ShortcutAction.AI_ASSISTANT, G1ShortcutTrigger.LEFT_DOUBLE_TAP.defaultAction)
        assertEquals(G1ShortcutAction.CANCEL_ALL, G1ShortcutTrigger.RIGHT_DOUBLE_TAP.defaultAction)
        assertEquals(G1ShortcutAction.LIVE_TRANSLATE, G1ShortcutTrigger.HEAD_UP_TILT.defaultAction)
    }

    @Test
    fun `fromStored resolves valid action names and falls back safely`() {
        assertEquals(G1ShortcutAction.TRANSCRIBE, G1ShortcutAction.fromStored("TRANSCRIBE", G1ShortcutAction.NONE))
        assertEquals(G1ShortcutAction.CANCEL_ALL, G1ShortcutAction.fromStored("UNKNOWN_VALUE", G1ShortcutAction.CANCEL_ALL))
        assertEquals(G1ShortcutAction.AI_ASSISTANT, G1ShortcutAction.fromStored(null, G1ShortcutAction.AI_ASSISTANT))
    }

    @Test
    fun `ShortcutTriggerMapper routes left and right stem events accurately`() {
        assertEquals(G1ShortcutTrigger.LEFT_DOUBLE_TAP, ShortcutTriggerMapper.fromLeftEvent(G1Event.TouchpadDoubleTap))
        assertNull(ShortcutTriggerMapper.fromLeftEvent(G1Event.LeftTouchpadPressedHeld))
        assertNull(ShortcutTriggerMapper.fromLeftEvent(G1Event.OpenDashboard))

        assertEquals(G1ShortcutTrigger.RIGHT_DOUBLE_TAP, ShortcutTriggerMapper.fromRightEvent(G1Event.TouchpadDoubleTap))
        assertEquals(G1ShortcutTrigger.RIGHT_DOUBLE_TAP, ShortcutTriggerMapper.fromRightEvent(G1Event.TouchpadTripleTap))
        assertEquals(G1ShortcutTrigger.HEAD_UP_TILT, ShortcutTriggerMapper.fromRightEvent(G1Event.OpenDashboard))
        assertNull(ShortcutTriggerMapper.fromRightEvent(G1Event.HeadDown))
    }
}

package com.jstar.g1companion.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortcutsConfigTest {

    @Test
    fun `default actions and allowed options match reliable G1 hardware triggers`() {
        assertEquals(G1ShortcutAction.CANCEL_ALL, G1ShortcutTrigger.RIGHT_DOUBLE_TAP.defaultAction)
        assertEquals(listOf(G1ShortcutAction.CANCEL_ALL, G1ShortcutAction.NONE), G1ShortcutTrigger.RIGHT_DOUBLE_TAP.allowedActions)
        assertEquals(G1ShortcutAction.AI_ASSISTANT, G1ShortcutTrigger.LEFT_PRESS_HOLD.defaultAction)
        assertEquals(
            listOf(
                G1ShortcutAction.AI_ASSISTANT,
                G1ShortcutAction.LIVE_TRANSLATE,
                G1ShortcutAction.TRANSCRIBE,
                G1ShortcutAction.NONE
            ),
            G1ShortcutTrigger.LEFT_PRESS_HOLD.allowedActions
        )
        // Head-up tilt is opt-in: the Shortcuts screen is the single source of truth, so an
        // unconfigured tilt must do nothing rather than arm the mic.
        assertEquals(G1ShortcutAction.NONE, G1ShortcutTrigger.HEAD_UP_TILT.defaultAction)
        assertEquals(
            listOf(
                G1ShortcutAction.LIVE_TRANSLATE,
                G1ShortcutAction.AI_ASSISTANT,
                G1ShortcutAction.TRANSCRIBE,
                G1ShortcutAction.NONE
            ),
            G1ShortcutTrigger.HEAD_UP_TILT.allowedActions
        )
    }

    @Test
    fun `fromStored resolves valid action names and falls back safely`() {
        assertEquals(G1ShortcutAction.TRANSCRIBE, G1ShortcutAction.fromStored("TRANSCRIBE", G1ShortcutAction.NONE))
        assertEquals(G1ShortcutAction.CANCEL_ALL, G1ShortcutAction.fromStored("UNKNOWN_VALUE", G1ShortcutAction.CANCEL_ALL))
        assertEquals(G1ShortcutAction.AI_ASSISTANT, G1ShortcutAction.fromStored(null, G1ShortcutAction.AI_ASSISTANT))
    }

    @Test
    fun `ShortcutTriggerMapper routes left stem, right stem, and head-up events`() {
        assertEquals(G1ShortcutTrigger.LEFT_PRESS_HOLD, ShortcutTriggerMapper.fromLeftEvent(G1Event.LeftTouchpadReleased))
        assertNull(ShortcutTriggerMapper.fromLeftEvent(G1Event.LeftTouchpadPressedHeld))
        assertNull(ShortcutTriggerMapper.fromLeftEvent(G1Event.TouchpadDoubleTap))
        assertNull(ShortcutTriggerMapper.fromLeftEvent(G1Event.TouchpadTripleTap))
        assertNull(ShortcutTriggerMapper.fromLeftEvent(G1Event.OpenDashboard))

        assertEquals(G1ShortcutTrigger.RIGHT_DOUBLE_TAP, ShortcutTriggerMapper.fromRightEvent(G1Event.TouchpadDoubleTap))
        assertEquals(G1ShortcutTrigger.RIGHT_DOUBLE_TAP, ShortcutTriggerMapper.fromRightEvent(G1Event.TouchpadTripleTap))
        assertEquals(G1ShortcutTrigger.RIGHT_DOUBLE_TAP, ShortcutTriggerMapper.fromRightEvent(G1Event.TranslateTranscribeDoubleTap))
        assertEquals(G1ShortcutTrigger.HEAD_UP_TILT, ShortcutTriggerMapper.fromRightEvent(G1Event.OpenDashboard))
        assertNull(ShortcutTriggerMapper.fromRightEvent(G1Event.HeadDown))
    }
}

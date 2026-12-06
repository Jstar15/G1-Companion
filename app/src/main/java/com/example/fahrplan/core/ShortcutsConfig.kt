package com.example.fahrplan.core

enum class G1ShortcutTrigger(
    val title: String,
    val description: String,
    val prefKey: String,
    val defaultAction: G1ShortcutAction,
    val allowedActions: List<G1ShortcutAction>
) {
    HEAD_UP_TILT(
        title = "Head-Up Tilt",
        description = "Tilt your head up to trigger on the glasses",
        prefKey = "shortcut_head_up_tilt",
        defaultAction = G1ShortcutAction.LIVE_TRANSLATE,
        allowedActions = listOf(
            G1ShortcutAction.LIVE_TRANSLATE,
            G1ShortcutAction.AI_ASSISTANT,
            G1ShortcutAction.TRANSCRIBE,
            G1ShortcutAction.NONE
        )
    ),
    LEFT_TRIPLE_TAP(
        title = "Left Stem Triple-Tap",
        description = "Triple-tap the left temple TouchBar to launch a HUD mode",
        prefKey = "shortcut_left_triple_tap",
        defaultAction = G1ShortcutAction.NONE,
        allowedActions = listOf(
            G1ShortcutAction.LIVE_TRANSLATE,
            G1ShortcutAction.AI_ASSISTANT,
            G1ShortcutAction.TRANSCRIBE,
            G1ShortcutAction.NONE
        )
    ),
    RIGHT_DOUBLE_TAP(
        title = "Right Stem Double-Tap",
        description = "Double-tap the right temple TouchBar to stop active HUD modes",
        prefKey = "shortcut_right_double_tap",
        defaultAction = G1ShortcutAction.CANCEL_ALL,
        allowedActions = listOf(G1ShortcutAction.CANCEL_ALL, G1ShortcutAction.NONE)
    )
}

enum class G1ShortcutAction(
    val label: String,
    val subtitle: String
) {
    AI_ASSISTANT("AI Assistant", "Start Realtime AI voice chat"),
    LIVE_TRANSLATE("Live Translate", "Start live voice translation"),
    TRANSCRIBE("Transcribe", "Start live captions"),
    CANCEL_ALL("Cancel All", "Stop active mode & clear HUD"),
    NONE("Disabled", "Do nothing");

    companion object {
        fun fromStored(name: String?, fallback: G1ShortcutAction): G1ShortcutAction {
            if (name.isNullOrBlank()) return fallback
            return entries.firstOrNull { it.name == name } ?: fallback
        }
    }
}

/**
 * Pure mapping from raw G1 hardware events to high-level shortcut triggers.
 * 100% JVM unit-testable.
 */
object ShortcutTriggerMapper {
    fun fromLeftEvent(event: G1Event): G1ShortcutTrigger? = when (event) {
        is G1Event.TouchpadTripleTap -> G1ShortcutTrigger.LEFT_TRIPLE_TAP
        else -> null
    }

    fun fromRightEvent(event: G1Event): G1ShortcutTrigger? = when (event) {
        is G1Event.TouchpadDoubleTap,
        is G1Event.TouchpadTripleTap,
        is G1Event.TranslateTranscribeDoubleTap -> G1ShortcutTrigger.RIGHT_DOUBLE_TAP
        is G1Event.OpenDashboard -> G1ShortcutTrigger.HEAD_UP_TILT
        else -> null
    }
}

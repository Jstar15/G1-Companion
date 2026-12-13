package com.jstar.g1companion.ui2.data

import android.content.Context

/** Remembers that the new-UI first-run flow (splash → onboarding → connect guide) has been seen. */
class UiPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("ui2_prefs", Context.MODE_PRIVATE)

    var onboarded: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDED, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDED, value).apply()

    /** Transcribe new Quick Notes automatically (Quick Note settings). */
    var autoTranscribeNotes: Boolean
        get() = prefs.getBoolean(KEY_AUTO_TRANSCRIBE, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_TRANSCRIBE, value).apply()

    /** Language used when auto-transcribing a Quick Note (ISO code, e.g. `th`, `en`). */
    var quickNoteLanguage: String
        get() = prefs.getString(KEY_QUICK_NOTE_LANGUAGE, java.util.Locale.getDefault().language)
            ?: "en"
        set(value) = prefs.edit().putString(KEY_QUICK_NOTE_LANGUAGE, value).apply()

    /** Speech model for Quick Note transcription; Native or a concrete Zipformer bundle. */
    var quickNoteAsrModel: String
        get() = prefs.getString(KEY_QUICK_NOTE_ASR, "Native (Android)") ?: "Native (Android)"
        set(value) = prefs.edit().putString(KEY_QUICK_NOTE_ASR, value).apply()

    /** True once the first-connect prompt offering to download offline ONNX models has been shown. */
    var offlineModelsPromptShown: Boolean
        get() = prefs.getBoolean(KEY_OFFLINE_MODELS_PROMPT_SHOWN, false)
        set(value) = prefs.edit().putBoolean(KEY_OFFLINE_MODELS_PROMPT_SHOWN, value).apply()

    private companion object {
        const val KEY_ONBOARDED = "onboarded"
        const val KEY_AUTO_TRANSCRIBE = "auto_transcribe_notes"
        const val KEY_QUICK_NOTE_LANGUAGE = "quick_note_language"
        const val KEY_QUICK_NOTE_ASR = "quick_note_asr"
        const val KEY_OFFLINE_MODELS_PROMPT_SHOWN = "offline_models_prompt_shown"
    }
}

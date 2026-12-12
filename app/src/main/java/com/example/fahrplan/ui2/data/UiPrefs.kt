package com.example.fahrplan.ui2.data

import android.content.Context

/** Remembers that the new-UI first-run flow (splash → onboarding → connect guide) has been seen. */
class UiPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("ui2_prefs", Context.MODE_PRIVATE)

    var onboarded: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDED, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDED, value).apply()

    private companion object {
        const val KEY_ONBOARDED = "onboarded"
    }
}

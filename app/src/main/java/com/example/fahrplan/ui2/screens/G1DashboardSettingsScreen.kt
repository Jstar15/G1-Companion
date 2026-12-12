package com.example.fahrplan.ui2.screens

import androidx.compose.runtime.Composable

/**
 * Dashboard settings: which panels the lens dashboard shows. The flags are sent to the glasses in
 * the same `04 01 00 {json}` settings blob the shipped app uses, so the lens stops waiting on data
 * for panels that are switched off.
 */
@Composable
fun G1DashboardSettingsScreen(
    calendar: Boolean,
    calls: Boolean,
    messages: Boolean,
    mail: Boolean,
    onToggleCalendar: (Boolean) -> Unit,
    onToggleCalls: (Boolean) -> Unit,
    onToggleMessages: (Boolean) -> Unit,
    onToggleMail: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    G1FeatureSettingsScreen(
        title = "Dashboard",
        sections = listOf(
            "Lens panels" to listOf(
                G1SettingRow(
                    label = "Calendar",
                    switchValue = calendar,
                    onToggle = onToggleCalendar
                ),
                G1SettingRow(
                    label = "Calls",
                    switchValue = calls,
                    onToggle = onToggleCalls
                ),
                G1SettingRow(
                    label = "Messages",
                    switchValue = messages,
                    onToggle = onToggleMessages
                ),
                G1SettingRow(
                    label = "Mail",
                    switchValue = mail,
                    onToggle = onToggleMail
                )
            )
        ),
        onBack = onBack
    )
}

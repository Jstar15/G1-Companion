package com.example.fahrplan.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.example.fahrplan.ui2.data.TranslationUsageStore
import com.example.fahrplan.viewmodel.LiveTranslationViewModel
import com.example.fahrplan.viewmodel.SettingsViewModel
import kotlinx.coroutines.delay

/**
 * Binds the reference-styled Translate screen to the real pipeline: the same
 * [LiveTranslationViewModel] the classic screen drives, so audio, ASR and translation behaviour are
 * untouched \u2014 only the presentation changed.
 */
@Composable
fun G1TranslateRoute(
    settings: SettingsViewModel,
    translation: LiveTranslationViewModel,
    onBack: () -> Unit,
    onOpenFeatureSettings: (() -> Unit)? = null
) {
    val sourceCode by settings.sourceLanguage.collectAsState()
    val targetCode by settings.targetLanguage.collectAsState()
    val isListening by translation.liveTranscriptionController.isListening.collectAsState()
    val isStarting by translation.isStarting.collectAsState()
    val phrasesState by translation.translatedPhrases.collectAsState()

    val context = LocalContext.current
    val usageStore = remember { TranslationUsageStore(context) }
    var monthly by remember { mutableLongStateOf(usageStore.monthlyMinutes()) }
    var total by remember { mutableLongStateOf(usageStore.totalMinutes()) }

    // Count listening time locally (the reference shows monthly/total minutes on this page).
    LaunchedEffect(isListening) {
        while (isListening) {
            delay(30_000)
            usageStore.addSeconds(30)
            monthly = usageStore.monthlyMinutes()
            total = usageStore.totalMinutes()
        }
    }

    val nameByCode = settings.supportedLanguages
    val languageNames = remember(nameByCode) { nameByCode.keys.sorted() }
    val codeByName = remember(nameByCode) { nameByCode.entries.associate { it.key to it.value } }

    G1TranslateScreen(
        sourceLanguageName = languageNames.firstOrNull { codeByName[it] == sourceCode } ?: "English",
        targetLanguageName = languageNames.firstOrNull { codeByName[it] == targetCode } ?: "English",
        languageNames = languageNames,
        monthlyMinutes = monthly,
        totalMinutes = total,
        isListening = isListening,
        isStarting = isStarting,
        phrases = phrasesState
            .map { it.translatedText }
            .filter { it.isNotBlank() && it != "Translating..." },
        onSelectSource = { name -> codeByName[name]?.let { settings.setSourceLanguage(it) } },
        onSelectTarget = { name -> codeByName[name]?.let { settings.setTargetLanguage(it) } },
        onSwap = {
            settings.setSourceLanguage(targetCode)
            settings.setTargetLanguage(sourceCode)
        },
        onEngage = { translation.startLiveTranscription() },
        onStop = { translation.stopLiveTranscription() },
        onBack = onBack,
        onOpenTranslationSettings = onOpenFeatureSettings
    )
}

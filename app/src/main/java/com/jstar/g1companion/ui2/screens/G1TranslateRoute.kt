package com.jstar.g1companion.ui2.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.jstar.g1companion.ui2.data.TranslationUsageStore
import com.jstar.g1companion.viewmodel.LiveTranslationViewModel
import com.jstar.g1companion.viewmodel.SettingsViewModel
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
    onOpenFeatureSettings: (() -> Unit)? = null,
    onOpenLanguagePacks: (() -> Unit)? = null,
    onOpenMic: (() -> Unit)? = null,
    micLabel: String = ""
) {
    val sourceCode by settings.sourceLanguage.collectAsState()
    val targetCode by settings.targetLanguage.collectAsState()
    val whisperModel by settings.whisperModel.collectAsState()
    val isListening by translation.liveTranscriptionController.isListening.collectAsState()
    val isStarting by translation.isStarting.collectAsState()
    val phrasesState by translation.translatedPhrases.collectAsState()
    val partialTranscript by translation.partialTranscript.collectAsState()
    val isSpeaking by translation.isSpeaking.collectAsState()
    val errorMessage by translation.errorMessage.collectAsState()
    // Engine failures (invalid key, exhausted credits, HTTP errors) happen *during* a session, while
    // only the view model's start-up error was rendered. A failing cloud call therefore looked like
    // "it transcribes but never translates".
    val translationError by translation.translationError.collectAsState()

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

    // Source list follows the selected ASR model: offline Thai/English can only decode themselves.
    val sourceByCode = remember(whisperModel) { settings.sourceLanguagesForModel(whisperModel) }
    val targetByCode = settings.supportedLanguages
    val sourceLanguageNames = remember(sourceByCode) { sourceByCode.keys.sorted() }
    val targetLanguageNames = remember(targetByCode) { targetByCode.keys.sorted() }
    val codeByName = remember(sourceByCode) { sourceByCode.entries.associate { it.key to it.value } }
    val targetCodeByName = remember(targetByCode) {
        targetByCode.entries.associate { it.key to it.value }
    }
    val sourceName = sourceByCode.entries.firstOrNull { it.value == sourceCode }?.key
        ?: sourceLanguageNames.firstOrNull()
        ?: "English"

    G1TranslateScreen(
        sourceLanguageName = sourceName,
        targetLanguageName = targetLanguageNames
            .firstOrNull { targetCodeByName[it] == targetCode }
            ?: targetLanguageNames.firstOrNull()
            ?: "English",
        sourceLanguageCode = sourceCode,
        targetLanguageCode = targetCode,
        sourceLanguageNames = sourceLanguageNames,
        targetLanguageNames = targetLanguageNames,
        monthlyMinutes = monthly,
        totalMinutes = total,
        isListening = isListening,
        isStarting = isStarting,
        phrases = phrasesState,
        partialTranscript = partialTranscript,
        isSpeaking = isSpeaking,
        onSpeak = { phrase -> translation.speakPhrase(phrase, targetCode) },
        errorMessage = errorMessage ?: translationError,
        micLabel = micLabel,
        onOpenMic = onOpenMic,
        onOpenLanguagePacks = onOpenLanguagePacks,
        onSelectSource = { name -> codeByName[name]?.let { settings.setSourceLanguage(it) } },
        onSelectTarget = { name -> targetCodeByName[name]?.let { settings.setTargetLanguage(it) } },
        onSwap = { settings.swapLanguages() },
        canSwapSource = settings.canSelectSourceLanguage(targetCode),
        onEngage = { translation.startLiveTranscription() },
        onStop = { translation.stopLiveTranscription() },
        onClear = { translation.clearLiveTranscription() },
        onBack = onBack,
        onOpenTranslationSettings = onOpenFeatureSettings
    )
}

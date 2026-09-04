package com.g1.companion.v2.enums

enum class AudioSourceType(val displayName: String) {
    PHONE_MIC("Phone Microphone"),
    G1_GLASSES_MIC("G1 Glasses Microphone")
}

enum class TranscriptionModel(val displayName: String) {
    CLOUD_WHISPER("OpenAI Whisper API"),
    GOOGLE_ONLINE("Google Speech-to-Text"),
    NATIVE_SPEECH("Android Native Speech"),
    MOCK("Mock Transcriber")
}

enum class TranslationModel(val displayName: String) {
    GPT_4O_MINI("OpenAI GPT-4o-mini"),
    GPT_4O("OpenAI GPT-4o"),
    GPT_35_TURBO("OpenAI GPT-3.5-Turbo"),
    GOOGLE_ONLINE("Google Translate"),
    OFFLINE_MLKIT("MLKit On-Device Translate"),
    MOCK("Mock Translator")
}

enum class GlassesDisplayMode(val displayName: String) {
    NATIVE_TEXT("Native HUD Text (Page 0x4E)"),
    BITMAP_1BIT("1-Bit Bitmap Image")
}

enum class Language(val displayName: String, val bcp47: String, val iso639: String) {
    ENGLISH("English", "en-US", "en"),
    SPANISH("Spanish", "es-ES", "es"),
    THAI("Thai", "th-TH", "th"),
    JAPANESE("Japanese", "ja-JP", "ja"),
    KOREAN("Korean", "ko-KR", "ko"),
    GERMAN("German", "de-DE", "de"),
    FRENCH("French", "fr-FR", "fr"),
    CHINESE("Chinese", "zh-CN", "zh"),
    ITALIAN("Italian", "it-IT", "it"),
    PORTUGUESE("Portuguese", "pt-BR", "pt"),
    DUTCH("Dutch", "nl-NL", "nl"),
    RUSSIAN("Russian", "ru-RU", "ru"),
    ARABIC("Arabic", "ar-SA", "ar"),
    HINDI("Hindi", "hi-IN", "hi"),
    VIETNAMESE("Vietnamese", "vi-VN", "vi"),
    INDONESIAN("Indonesian", "id-ID", "id");

    companion object {
        fun fromDisplayName(name: String): Language {
            return entries.firstOrNull { it.displayName.equals(name, ignoreCase = true) } ?: ENGLISH
        }

        fun fromIso(iso: String): Language {
            return entries.firstOrNull { it.iso639.equals(iso, ignoreCase = true) } ?: ENGLISH
        }
    }
}

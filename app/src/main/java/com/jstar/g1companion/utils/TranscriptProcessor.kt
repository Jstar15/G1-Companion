package com.jstar.g1companion.utils

import android.util.Log
import com.jstar.g1companion.utils.textstabilizer.TranscriptStabilizer

object TranscriptProcessor {

    private const val TAG = "TranscriptProcessor"

    fun isExpectedLanguage(text: String, expectedLang: String): Boolean {
        val code = expectedLang.lowercase().take(2)
        return when (code) {
            "th" -> text.any { it in '\u0E00'..'\u0E7F' } // Thai
            "ja" -> text.any { it in '\u3040'..'\u30FF' || it in '\u4E00'..'\u9FAF' } // Japanese
            "ko" -> text.any { it in '\uAC00'..'\uD7AF' } // Korean
            "zh" -> text.any { it in '\u4E00'..'\u9FAF' } // Chinese
            "ar" -> text.any { it in '\u0600'..'\u06FF' } // Arabic
            "ru", "uk" -> text.any { it in '\u0400'..'\u04FF' } // Cyrillic
            "hi" -> text.any { it in '\u0900'..'\u097F' } // Hindi
            else -> true // For Latin scripts (Spanish, French, English, etc.)
        }
    }

    fun isGibberish(text: String): Boolean {
        val trimmed = text.trim().lowercase()

        // 1. Bracketed or parenthesized annotations (hallucinations e.g. "[inaudible]", "(silence)", "[music]")
        if ((trimmed.startsWith("[") && trimmed.endsWith("]")) ||
            (trimmed.startsWith("(") && trimmed.endsWith(")"))) {
            return true
        }

        // 2. Heavy single-word repetitions (e.g. "oh oh oh oh")
        val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size >= 3) {
            val firstWord = words[0]
            if (words.all { it == firstWord }) {
                return true
            }
        }

        // 3. Common rubbish phrases in hallucination formatting
        val rubbishMarkers = listOf("inaudible", "silence", "noise", "music", "background", "laughter")
        if (rubbishMarkers.any { trimmed.contains(it) && (trimmed.contains("[") || trimmed.contains("(")) }) {
            return true
        }

        return false
    }

    fun createStabilizer(
        sourceLangSupplier: () -> String,
        onValidChunk: (chunk: String, remainder: String) -> Unit,
        onDropChunk: ((remainder: String) -> Unit)? = null
    ): TranscriptStabilizer {
        return TranscriptStabilizer { chunk, remainder ->
            val sourceLang = sourceLangSupplier()

            if (!isExpectedLanguage(chunk, sourceLang)) {
                Log.d(TAG, "Dropped chunk '$chunk' (fails character check for $sourceLang)")
                onDropChunk?.invoke(remainder)
                return@TranscriptStabilizer
            }

            if (isGibberish(chunk)) {
                Log.d(TAG, "Dropped chunk '$chunk' (detected gibberish/hallucination)")
                onDropChunk?.invoke(remainder)
                return@TranscriptStabilizer
            }

            onValidChunk(chunk, remainder)
        }
    }
}

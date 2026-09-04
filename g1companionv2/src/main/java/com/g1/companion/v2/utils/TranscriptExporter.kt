package com.g1.companion.v2.utils

import android.content.Context
import com.g1.companion.v2.dto.Subtitle
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TranscriptExporter {

    fun exportToText(context: Context, subtitles: List<Subtitle>): File? {
        if (subtitles.isEmpty()) return null
        val exportDir = File(context.filesDir, "transcripts").apply { if (!exists()) mkdirs() }
        val dateStr = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(exportDir, "Transcript_$dateStr.txt")

        file.printWriter().use { out ->
            out.println("G1 Companion v2 - Session Transcript")
            out.println("Export Date: ${Date()}")
            out.println("----------------------------------------\n")
            for (sub in subtitles) {
                out.println("[${sub.timestamp}] (${sub.sourceLang} -> ${sub.targetLang})")
                out.println("Original: ${sub.originalText}")
                out.println("Translated: ${sub.translatedText}\n")
            }
        }
        return file
    }
}

package com.example.fahrplan.navigate

import com.example.fahrplan.core.G1DistanceUnit
import com.example.fahrplan.core.G1TurnIcon

data class NavigationCue(
    val turnIcon: G1TurnIcon,
    val distanceValue: Int,
    val distanceUnit: G1DistanceUnit,
    val streetName: String,
    val etaText: String,
    val remainingDistanceText: String,
    val rawInstruction: String
)

/**
 * Pure Kotlin parser for Google Maps ongoing navigation notifications.
 * Extracts turn icon, distance-to-turn, street name, ETA, and remaining distance
 * across metric (m/km) and imperial (ft/mi) formats for walking, driving, and cycling.
 */
object GoogleMapsNotificationParser {

    private val distanceRegex = Regex("""(\d+(?:\.\d+)?)\s*(km|m|mi|ft|yds?|yards?)\b""", RegexOption.IGNORE_CASE)
    private val etaRegex = Regex(
        """(Arrive\s+\d{1,2}:\d{2}(?:\s*[AP]M)?|\d+\s*(?:hr|h)\s*\d+\s*min|\d+\s*(?:min|hr|h))\b""",
        RegexOption.IGNORE_CASE
    )
    private val primaryStreetClauseRegex = Regex(
        """\b(?:onto|on|toward|towards|via)\s+([^·•\n]+)$""",
        RegexOption.IGNORE_CASE
    )
    private val fallbackStreetClauseRegex = Regex(
        """\bat\s+([^·•\n]+)$""",
        RegexOption.IGNORE_CASE
    )

    fun parse(
        title: String?,
        text: String?,
        subText: String? = null,
        bigText: String? = null
    ): NavigationCue? {
        val cleanTitle = title?.replace('\u00A0', ' ')?.trim().orEmpty()
        val cleanText = text?.replace('\u00A0', ' ')?.trim().orEmpty()
        val cleanSubText = subText?.replace('\u00A0', ' ')?.trim().orEmpty()
        val cleanBigText = bigText?.replace('\u00A0', ' ')?.trim().orEmpty()

        val primaryInstruction = listOf(cleanTitle, cleanBigText, cleanText)
            .firstOrNull { it.isNotBlank() } ?: return null

        val combined = listOf(cleanTitle, cleanText, cleanSubText, cleanBigText)
            .filter { it.isNotBlank() }
            .joinToString(" | ")

        // Ignore generic Google Maps non-navigation notifications (e.g., "Rate this place", "Offline maps")
        val hasNavSignal = distanceRegex.containsMatchIn(combined) ||
            etaRegex.containsMatchIn(combined) ||
            isNavKeywordPresent(combined)
        if (!hasNavSignal) return null

        // Distance to next maneuver usually lives in title or leading text
        val distSource = if (distanceRegex.containsMatchIn(cleanTitle)) cleanTitle else cleanText
        val (distVal, distUnit) = parseDistance(distSource)

        val turnIcon = inferTurnIcon("$cleanTitle $cleanText $cleanBigText")
        val streetName = extractStreetName(cleanTitle, cleanText, cleanBigText)

        // ETA & remaining distance usually live in subText or secondary text separated by '·' or '•'
        val metaSource = listOf(cleanSubText, cleanText, cleanBigText)
            .firstOrNull { etaRegex.containsMatchIn(it) } ?: combined
        val (etaText, remainingText) = parseMeta(metaSource)

        return NavigationCue(
            turnIcon = turnIcon,
            distanceValue = distVal,
            distanceUnit = distUnit,
            streetName = streetName.ifBlank { primaryInstruction.take(40) },
            etaText = etaText.ifBlank { "--" },
            remainingDistanceText = remainingText.ifBlank { formatDistance(distVal, distUnit) },
            rawInstruction = primaryInstruction
        )
    }

    private fun isNavKeywordPresent(s: String): Boolean {
        val lower = s.lowercase()
        return listOf(
            "turn left", "turn right", "slight left", "slight right",
            "sharp left", "sharp right", "u-turn", "roundabout",
            "head north", "head south", "head east", "head west",
            "continue on", "keep left", "keep right", "arrive", "destination",
            "rerouting", "exit"
        ).any { lower.contains(it) }
    }

    private fun parseDistance(source: String): Pair<Int, G1DistanceUnit> {
        val match = distanceRegex.find(source) ?: return Pair(0, G1DistanceUnit.METERS)
        val rawNum = match.groupValues[1].toDoubleOrNull() ?: 0.0
        val unitToken = match.groupValues[2].lowercase()
        return when (unitToken) {
            "km" -> if (rawNum < 10.0 && rawNum != rawNum.toInt().toDouble()) {
                Pair((rawNum * 1000).toInt(), G1DistanceUnit.METERS)
            } else {
                Pair(rawNum.toInt().coerceAtLeast(1), G1DistanceUnit.KILOMETERS)
            }
            "m" -> Pair(rawNum.toInt(), G1DistanceUnit.METERS)
            "ft" -> Pair(rawNum.toInt(), G1DistanceUnit.FEET)
            "yd", "yds", "yard", "yards" -> Pair((rawNum * 3.0).toInt(), G1DistanceUnit.FEET)
            "mi" -> if (rawNum < 1.0 && rawNum > 0.0) {
                Pair((rawNum * 5280).toInt(), G1DistanceUnit.FEET)
            } else {
                Pair(rawNum.toInt().coerceAtLeast(1), G1DistanceUnit.MILES)
            }
            else -> Pair(rawNum.toInt(), G1DistanceUnit.METERS)
        }
    }

    private fun inferTurnIcon(instruction: String): G1TurnIcon {
        val lower = instruction.lowercase()
        return when {
            lower.contains("arrive") || lower.contains("destination") -> G1TurnIcon.ARRIVE
            lower.contains("u-turn") || lower.contains("u turn") -> G1TurnIcon.U_TURN
            lower.contains("roundabout") || lower.contains("traffic circle") -> G1TurnIcon.ROUNDABOUT
            lower.contains("sharp right") -> G1TurnIcon.SHARP_RIGHT
            lower.contains("slight right") || lower.contains("keep right") || lower.contains("bear right") -> G1TurnIcon.SLIGHT_RIGHT
            lower.contains("right") -> G1TurnIcon.TURN_RIGHT
            lower.contains("sharp left") -> G1TurnIcon.SHARP_LEFT
            lower.contains("slight left") || lower.contains("keep left") || lower.contains("bear left") -> G1TurnIcon.SLIGHT_LEFT
            lower.contains("left") -> G1TurnIcon.TURN_LEFT
            else -> G1TurnIcon.STRAIGHT
        }
    }

    private fun extractStreetName(title: String, text: String, bigText: String): String {
        for (candidate in listOf(title, bigText, text)) {
            if (candidate.isBlank()) continue
            val primary = primaryStreetClauseRegex.findAll(candidate).lastOrNull()?.groupValues?.getOrNull(1)?.trim()
            if (!primary.isNullOrBlank()) return primary.take(48)
            val fallback = fallbackStreetClauseRegex.findAll(candidate).lastOrNull()?.groupValues?.getOrNull(1)?.trim()
            if (!fallback.isNullOrBlank()) return fallback.take(48)
        }
        // Fallback: if title is just a distance ("150 m") and text is the street ("Perry Road")
        if (distanceRegex.matches(title.trim()) && text.isNotBlank() && !etaRegex.containsMatchIn(text)) {
            return text.split("·", "•", "-").first().trim().take(48)
        }
        // Strip leading distance token from title if present
        val stripped = title.replace(distanceRegex, "").trim(' ', '-', '·', '•', ',')
        return stripped.ifBlank { text.split("·", "•").firstOrNull()?.trim().orEmpty() }.take(48)
    }

    private fun parseMeta(source: String): Pair<String, String> {
        val parts = source.split("·", "•", "|").map { it.trim() }.filter { it.isNotEmpty() }
        var eta = ""
        var remaining = ""
        for (part in parts) {
            if (eta.isEmpty()) {
                val etaMatch = etaRegex.find(part)
                if (etaMatch != null) {
                    eta = etaMatch.value.trim()
                    continue
                }
            }
            if (remaining.isEmpty()) {
                val distMatch = distanceRegex.find(part)
                if (distMatch != null) {
                    remaining = distMatch.value.trim()
                }
            }
        }
        return Pair(eta, remaining)
    }

    private fun formatDistance(value: Int, unit: G1DistanceUnit): String = when (unit) {
        G1DistanceUnit.METERS -> "$value m"
        G1DistanceUnit.KILOMETERS -> "$value km"
        G1DistanceUnit.FEET -> "$value ft"
        G1DistanceUnit.MILES -> "$value mi"
    }
}

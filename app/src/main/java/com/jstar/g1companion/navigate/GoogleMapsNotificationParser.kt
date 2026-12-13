package com.jstar.g1companion.navigate

import com.jstar.g1companion.core.G1DistanceUnit
import com.jstar.g1companion.core.G1TurnIcon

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

    /**
     * Distances with an optional thousands separator and either a comma or a dot decimal mark:
     * `1.2 km`, `1,2 km` (European), `1,200 ft` (US thousands). The old pattern read "1,2 km" as
     * 2 km and "1,200 ft" as 200 ft.
     */
    private val distanceRegex = Regex(
        """(\d{1,3}(?:[.,]\d{3})+|\d+(?:[.,]\d+)?)\s*(km|m|mi|ft|yds?|yards?)\b""",
        RegexOption.IGNORE_CASE
    )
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

    /**
     * Maneuver keywords as whole words.
     *
     * The old `lower.contains("right")` matched any street or word containing it, so "Brighton Rd"
     * produced TURN_RIGHT and "Wright Street" produced a right turn too.
     */
    private val turnRightRegex = Regex("""\bright\b""", RegexOption.IGNORE_CASE)
    private val turnLeftRegex = Regex("""\bleft\b""", RegexOption.IGNORE_CASE)
    private val sharpRightRegex = Regex("""\bsharp right\b""", RegexOption.IGNORE_CASE)
    private val sharpLeftRegex = Regex("""\bsharp left\b""", RegexOption.IGNORE_CASE)
    private val slightRightRegex = Regex("""\b(slight right|keep right|bear right)\b""", RegexOption.IGNORE_CASE)
    private val slightLeftRegex = Regex("""\b(slight left|keep left|bear left)\b""", RegexOption.IGNORE_CASE)
    private val uturnRegex = Regex("""\b(u-?turn)\b""", RegexOption.IGNORE_CASE)
    private val roundaboutRegex = Regex("""\b(roundabout|traffic circle)\b""", RegexOption.IGNORE_CASE)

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

        // Strip the ETA before inferring the icon: "Arrive 14:32" is present on every turn card, so
        // matching it made every maneuver render as ARRIVE.
        val iconSource = etaRegex.replace("$cleanTitle $cleanText $cleanBigText", " ")
        val turnIcon = inferTurnIcon(iconSource)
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
        val rawNum = match.groupValues[1].toDecimalOrNull() ?: 0.0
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

    /**
     * Parses `12`, `1.2`, `1,2` and `1,200`.
     *
     * A single comma with one or two trailing digits is a decimal mark (European formatting); a
     * comma followed by exactly three digits is a thousands separator.
     */
    private fun String.toDecimalOrNull(): Double? {
        val cleaned = when {
            contains(',') && contains('.') -> replace(",", "")
            Regex("""^\d{1,3}(,\d{3})+$""").matches(this) -> replace(",", "")
            Regex("""^\d+,\d{1,2}$""").matches(this) -> replace(',', '.')
            else -> replace(",", "")
        }
        return cleaned.toDoubleOrNull()
    }

    private fun inferTurnIcon(instruction: String): G1TurnIcon {
        return when {
            // Match the maneuver keywords as words, on an instruction with the ETA stripped: an
            // "Arrive 14:32" notification used to force ARRIVE for every turn.
            Regex("""\b(arrive|destination)\b""", RegexOption.IGNORE_CASE).containsMatchIn(instruction) ->
                G1TurnIcon.ARRIVE
            uturnRegex.containsMatchIn(instruction) -> G1TurnIcon.U_TURN
            roundaboutRegex.containsMatchIn(instruction) -> G1TurnIcon.ROUNDABOUT
            sharpRightRegex.containsMatchIn(instruction) -> G1TurnIcon.SHARP_RIGHT
            slightRightRegex.containsMatchIn(instruction) -> G1TurnIcon.SLIGHT_RIGHT
            turnRightRegex.containsMatchIn(instruction) -> G1TurnIcon.TURN_RIGHT
            sharpLeftRegex.containsMatchIn(instruction) -> G1TurnIcon.SHARP_LEFT
            slightLeftRegex.containsMatchIn(instruction) -> G1TurnIcon.SLIGHT_LEFT
            turnLeftRegex.containsMatchIn(instruction) -> G1TurnIcon.TURN_LEFT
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

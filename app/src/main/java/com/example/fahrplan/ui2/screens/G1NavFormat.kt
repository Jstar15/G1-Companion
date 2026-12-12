package com.example.fahrplan.ui2.screens

import com.example.fahrplan.core.G1DistanceUnit
import java.util.Locale

/** Formatting used by the Navigate page (kept pure so it can be unit-tested). */
object G1NavFormat {

    /** `350 m`, `1.2 km`, `900 ft`, `0.8 mi` */
    fun distance(value: Int, unit: G1DistanceUnit): String = when (unit) {
        G1DistanceUnit.METERS -> "$value m"
        G1DistanceUnit.KILOMETERS -> String.format(Locale.UK, "%.1f km", value / 10.0)
        G1DistanceUnit.FEET -> "$value ft"
        G1DistanceUnit.MILES -> String.format(Locale.UK, "%.1f mi", value / 10.0)
    }

    /** `Drive 260 m - 137` style label for the zoom chip. */
    fun zoomLabel(isDriving: Boolean, headingDegrees: Float): String =
        if (isDriving) "Drive - ${headingDegrees.toInt()}" else "Walk - ${headingDegrees.toInt()}"

    /** `Arrive 14:32 - 1.2 km` */
    fun cueMeta(etaText: String, remainingDistanceText: String): String {
        val eta = etaText.trim()
        val remaining = remainingDistanceText.trim()
        return when {
            eta.isEmpty() && remaining.isEmpty() -> ""
            eta.isEmpty() -> remaining
            remaining.isEmpty() -> eta
            else -> "$eta - $remaining"
        }
    }
}

package com.jstar.g1companion.ui2.screens

import com.jstar.g1companion.core.G1DistanceUnit
import java.util.Locale

/** Formatting used by the Navigate page (kept pure so it can be unit-tested). */
object G1NavFormat {

    /**
     * `350 m`, `2 km`, `900 ft`, `1 mi`
     *
     * `value` is already in whole kilometres/miles (the parser converts a fractional km into
     * metres), so it used to be shown at one tenth of its real size: 2 km rendered as "0.2 km" and
     * 12 km as "1.2 km".
     */
    fun distance(value: Int, unit: G1DistanceUnit): String = when (unit) {
        G1DistanceUnit.METERS -> "$value m"
        G1DistanceUnit.KILOMETERS -> "$value km"
        G1DistanceUnit.FEET -> "$value ft"
        G1DistanceUnit.MILES -> "$value mi"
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

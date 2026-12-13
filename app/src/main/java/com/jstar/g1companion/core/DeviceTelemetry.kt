package com.jstar.g1companion.core

/**
 * Live device telemetry decoded from the G1 event stream (case, charging and wear state).
 *
 * The glasses report these as discrete events rather than a queryable snapshot, so the repository
 * folds each event into this immutable state and the UI reads the latest value.
 */
data class DeviceTelemetry(
    val caseBatteryPercent: Int? = null,
    val caseCharging: Boolean? = null,
    val glassesCharging: Boolean? = null,
    val glassesBatteryPercent: Int? = null,
    val lidOpen: Boolean? = null,
    val worn: Boolean? = null
) {
    /** Folds one device event into the running state. Unknown events are ignored. */
    fun reduce(event: G1Event): DeviceTelemetry = when (event) {
        is G1Event.CaseBatteryLevel -> copy(caseBatteryPercent = event.level.coerceIn(0, 100))
        is G1Event.CaseCharging -> copy(caseCharging = event.isCharging)
        is G1Event.GlassesSideCharging -> copy(glassesCharging = event.isCharging)
        is G1Event.GlassesSideBatteryLevel -> copy(glassesBatteryPercent = event.level.coerceIn(0, 100))
        is G1Event.InCaseLidOpen -> copy(lidOpen = true, worn = false)
        is G1Event.InCaseLidClosedCharging -> copy(lidOpen = false, worn = false)
        // Worn means the glasses are out of the case, so a stale "lid open" must not survive.
        is G1Event.Worn -> copy(worn = true, lidOpen = null)
        is G1Event.NotWorn -> copy(worn = false)
        else -> this
    }

    /** Human summary used by My G1's status rows. */
    fun wearLabel(): String = when {
        worn == true -> "Wearing"
        lidOpen == true -> "In case (lid open)"
        lidOpen == false -> if (caseCharging == false) "In case (lid closed)" else "In case (charging)"
        else -> "Unknown"
    }

    fun chargingLabel(): String = when {
        caseCharging == true || glassesCharging == true -> "Charging"
        // A single reported flag is enough to say "not charging"; requiring both made a lone
        // `caseCharging = false` render as "Unknown".
        caseCharging == false || glassesCharging == false -> "Not charging"
        else -> "Unknown"
    }
}

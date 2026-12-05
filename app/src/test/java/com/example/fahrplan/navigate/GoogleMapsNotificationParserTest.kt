package com.example.fahrplan.navigate

import com.example.fahrplan.core.G1DistanceUnit
import com.example.fahrplan.core.G1TurnIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GoogleMapsNotificationParserTest {

    @Test
    fun parsesMetricTurnRightWithEtaAndRemaining() {
        val cue = GoogleMapsNotificationParser.parse(
            title = "150 m · Turn right onto Perry Road",
            text = "12 min · 1.4 km · 19:52 ETA"
        )
        assertNotNull(cue)
        assertEquals(G1TurnIcon.TURN_RIGHT, cue!!.turnIcon)
        assertEquals(150, cue.distanceValue)
        assertEquals(G1DistanceUnit.METERS, cue.distanceUnit)
        assertEquals("Perry Road", cue.streetName)
        assertEquals("12 min", cue.etaText)
        assertEquals("1.4 km", cue.remainingDistanceText)
    }

    @Test
    fun parsesImperialFractionalMilesToFeet() {
        val cue = GoogleMapsNotificationParser.parse(
            title = "0.25 mi",
            text = "Turn left onto Market St",
            subText = "1 hr 3 min · 3.4 mi"
        )
        assertNotNull(cue)
        assertEquals(G1TurnIcon.TURN_LEFT, cue!!.turnIcon)
        assertEquals(1320, cue.distanceValue)
        assertEquals(G1DistanceUnit.FEET, cue.distanceUnit)
        assertEquals("Market St", cue.streetName)
        assertEquals("1 hr 3 min", cue.etaText)
        assertEquals("3.4 mi", cue.remainingDistanceText)
    }

    @Test
    fun parsesRoundaboutAndArriveIcons() {
        val roundabout = GoogleMapsNotificationParser.parse(
            title = "200 m",
            text = "Take the 2nd exit at the roundabout onto Rama IV",
            subText = "8 min · 2.1 km"
        )
        assertNotNull(roundabout)
        assertEquals(G1TurnIcon.ROUNDABOUT, roundabout!!.turnIcon)
        assertEquals("Rama IV", roundabout.streetName)

        val arrive = GoogleMapsNotificationParser.parse(
            title = "Arrive at destination",
            text = "1 min · 50 m"
        )
        assertNotNull(arrive)
        assertEquals(G1TurnIcon.ARRIVE, arrive!!.turnIcon)
    }

    @Test
    fun parsesUkYardsWithNonBreakingSpaceAndArriveTime() {
        val cue = GoogleMapsNotificationParser.parse(
            title = "160\u00A0yd · Turn right onto Flintham Dr",
            text = null,
            subText = "Arrive 20:08"
        )
        assertNotNull(cue)
        assertEquals(G1TurnIcon.TURN_RIGHT, cue!!.turnIcon)
        assertEquals(480, cue.distanceValue)
        assertEquals(G1DistanceUnit.FEET, cue.distanceUnit)
        assertEquals("Flintham Dr", cue.streetName)
        assertEquals("Arrive 20:08", cue.etaText)
    }

    @Test
    fun ignoresNonNavigationGoogleMapsNotifications() {
        val cue = GoogleMapsNotificationParser.parse(
            title = "How was Coffee Club?",
            text = "Share your review and photos to help others"
        )
        assertNull(cue)
    }
}

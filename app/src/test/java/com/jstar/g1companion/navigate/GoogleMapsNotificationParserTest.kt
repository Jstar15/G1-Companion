package com.jstar.g1companion.navigate

import com.jstar.g1companion.core.G1DistanceUnit
import com.jstar.g1companion.core.G1TurnIcon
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

    @Test
    fun arriveTimeOnEveryCardDoesNotForceTheArriveIcon() {
        // Google Maps shows "Arrive 14:32" on every instruction card. Matching the word alone made
        // every turn render as ARRIVE.
        val cue = GoogleMapsNotificationParser.parse(
            title = "150 m · Turn right onto Perry Road",
            text = "12 min · 1.4 km",
            subText = "Arrive 14:32"
        )
        assertNotNull(cue)
        assertEquals(G1TurnIcon.TURN_RIGHT, cue!!.turnIcon)
    }

    @Test
    fun streetNamesContainingTurnWordsDoNotChangeTheIcon() {
        // "Brighton Rd" / "Wright Street" used to match a bare `contains("right")`.
        val brighton = GoogleMapsNotificationParser.parse(
            title = "350 m · Head north on Brighton Rd",
            text = "5 min · 2 km"
        )
        assertNotNull(brighton)
        assertEquals(G1TurnIcon.STRAIGHT, brighton!!.turnIcon)

        val wright = GoogleMapsNotificationParser.parse(
            title = "200 m · Continue on Wright Street",
            text = "4 min · 1 km"
        )
        assertNotNull(wright)
        assertEquals(G1TurnIcon.STRAIGHT, wright!!.turnIcon)
    }

    @Test
    fun commaDecimalAndThousandsSeparatorDistancesParse() {
        val european = GoogleMapsNotificationParser.parse(
            title = "1,2 km · Turn left onto Market St",
            text = "6 min"
        )
        assertNotNull(european)
        assertEquals(1200, european!!.distanceValue)
        assertEquals(G1DistanceUnit.METERS, european.distanceUnit)

        val usThousands = GoogleMapsNotificationParser.parse(
            title = "1,200 ft · Turn right onto I-95",
            text = "3 min"
        )
        assertNotNull(usThousands)
        assertEquals(1200, usThousands!!.distanceValue)
        assertEquals(G1DistanceUnit.FEET, usThousands.distanceUnit)
    }
}

package com.jstar.g1companion.navigate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DestinationRouteTest {

    @Test
    fun `fitPoints fits both origin and destination inside 488x136 with padding`() {
        val origin = GeoPoint(52.4862, -1.8904)      // Birmingham city centre
        val destination = GeoPoint(52.5090, -1.8840) // ~2.5km north
        val vp = OverviewBoundsMath.fitPoints(listOf(origin, destination))

        assertTrue("zoom should be reasonable for ~2.5km span: ${vp.zoom}", vp.zoom in 10..15)
        val (ox, oy) = OverviewBoundsMath.geoToOverviewPixel(origin, vp)
        val (dx, dy) = OverviewBoundsMath.geoToOverviewPixel(destination, vp)

        assertTrue("origin x=$ox should be inside frame", ox in 20f..468f)
        assertTrue("origin y=$oy should be inside frame", oy in 12f..124f)
        assertTrue("dest x=$dx should be inside frame", dx in 20f..468f)
        assertTrue("dest y=$dy should be inside frame", dy in 12f..124f)
        assertTrue("dest north of origin -> smaller y ($dy < $oy)", dy < oy)
    }

    @Test
    fun `fitPoints handles long distance trips by zooming out cleanly`() {
        val origin = GeoPoint(52.4862, -1.8904)
        val destination = GeoPoint(51.5074, -0.1278) // London (~163km away)
        val vp = OverviewBoundsMath.fitPoints(listOf(origin, destination))
        assertTrue("should zoom out enough to fit 163km: ${vp.zoom}", vp.zoom in 4..8)
        assertTrue(OverviewBoundsMath.isInsideViewport(origin, vp))
        assertTrue(OverviewBoundsMath.isInsideViewport(destination, vp))
    }

    @Test
    fun `approaching destination moves user marker closer on locked stationary viewport`() {
        val start = GeoPoint(52.4862, -1.8904)
        val halfway = GeoPoint(52.4976, -1.8872)
        val destination = GeoPoint(52.5090, -1.8840)
        val lockedVp = OverviewBoundsMath.fitPoints(listOf(start, destination))

        val (sx, sy) = OverviewBoundsMath.geoToOverviewPixel(start, lockedVp)
        val (hx, hy) = OverviewBoundsMath.geoToOverviewPixel(halfway, lockedVp)
        val (dx, dy) = OverviewBoundsMath.geoToOverviewPixel(destination, lockedVp)

        val distStart = kotlin.math.hypot((dx - sx).toDouble(), (dy - sy).toDouble())
        val distHalfway = kotlin.math.hypot((dx - hx).toDouble(), (dy - hy).toDouble())
        assertTrue("halfway pixel distance ($distHalfway) should be smaller than start ($distStart)", distHalfway < distStart * 0.6)
    }

    @Test
    fun `parseNominatimFirst parses short name and coordinates`() {
        val json = """
            [
              {
                "lat": "52.4778",
                "lon": "-1.8989",
                "name": "New Street Station",
                "display_name": "New Street Station, Birmingham, UK"
              }
            ]
        """.trimIndent()
        val info = DestinationJsonParser.parseNominatimFirst(json)
        assertNotNull(info)
        assertEquals("New Street Station", info!!.name)
        assertEquals(52.4778, info.point.lat, 1e-4)
        assertEquals(-1.8989, info.point.lon, 1e-4)
    }

    @Test
    fun `parseNominatimFirst returns null on empty array`() {
        assertNull(DestinationJsonParser.parseNominatimFirst("[]"))
    }

    @Test
    fun `parseNominatimBest picks closest street aligned with heading over distant duplicate`() {
        val origin = GeoPoint(52.9500, -1.1500)
        val json = """
            [
              {
                "lat": "52.9700",
                "lon": "-1.1500",
                "name": "High Street",
                "display_name": "High Street, Far Town"
              },
              {
                "lat": "52.9485",
                "lon": "-1.1500",
                "name": "High Street",
                "display_name": "High Street, South"
              },
              {
                "lat": "52.9515",
                "lon": "-1.1500",
                "name": "High Street",
                "display_name": "High Street, North"
              }
            ]
        """.trimIndent()
        val best = DestinationJsonParser.parseNominatimBest(json, near = origin, preferredBearingDeg = 0f)
        assertNotNull(best)
        assertEquals(52.9515, best!!.point.lat, 1e-4)
    }

    @Test
    fun `parseOsrmRoute decodes lon-lat geojson coordinates into GeoPoints`() {
        val json = """
            {
              "routes": [
                {
                  "geometry": {
                    "type": "LineString",
                    "coordinates": [[-1.8904, 52.4862], [-1.8880, 52.4950], [-1.8840, 52.5090]]
                  }
                }
              ]
            }
        """.trimIndent()
        val pts = DestinationJsonParser.parseOsrmRoute(json)
        assertEquals(3, pts.size)
        assertEquals(52.4862, pts[0].lat, 1e-4)
        assertEquals(-1.8904, pts[0].lon, 1e-4)
        assertEquals(52.5090, pts[2].lat, 1e-4)
    }

    @Test
    fun `bearingDegrees and signedAngleDelta guide user toward target street`() {
        val origin = GeoPoint(52.4862, -1.8904)
        val east = GeoPoint(52.4862, -1.8804)
        val bearing = GeoMath.bearingDegrees(origin, east)
        assertEquals(90f, bearing, 1.5f)

        // Facing North (0), target East (90) -> turn right +90
        assertEquals(90f, GeoMath.signedAngleDelta(0f, 90f), 0.1f)
        // Facing East (90), target North (0) -> turn left -90
        assertEquals(-90f, GeoMath.signedAngleDelta(90f, 0f), 0.1f)
        // Parse cardinal bearing from Google Maps text
        assertEquals(45f, GeoMath.parseCardinalBearing("Head northeast on High St")!!, 0.1f)
        assertNull(GeoMath.parseCardinalBearing("Turn right onto Perry Road"))
    }
}

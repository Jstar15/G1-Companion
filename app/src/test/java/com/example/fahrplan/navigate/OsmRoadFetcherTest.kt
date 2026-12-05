package com.example.fahrplan.navigate

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OsmRoadFetcherTest {

    private val sampleOverpassJson = """
        {
          "elements": [
            {
              "type": "way",
              "id": 101,
              "tags": { "highway": "primary", "name": "London Road" },
              "geometry": [
                { "lat": 52.9460, "lon": -1.1450 },
                { "lat": 52.9470, "lon": -1.1450 }
              ]
            },
            {
              "type": "way",
              "id": 102,
              "tags": { "highway": "residential", "name": "Perry Road" },
              "geometry": [
                { "lat": 52.9465, "lon": -1.1460 },
                { "lat": 52.9465, "lon": -1.1440 }
              ]
            },
            {
              "type": "way",
              "id": 103,
              "tags": { "highway": "footway" },
              "geometry": [
                { "lat": 52.9462, "lon": -1.1452 },
                { "lat": 52.9463, "lon": -1.1451 }
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parsesOverpassRoadsAndClassifiesHighways() {
        val roads = OsmRoadFetcher.parseOverpassJson(sampleOverpassJson)
        assertEquals(3, roads.size)
        assertEquals("London Road", roads[0].name)
        assertEquals(RoadClass.MAJOR, roads[0].roadClass)
        assertEquals(RoadClass.RESIDENTIAL, roads[1].roadClass)
        assertEquals(RoadClass.FOOTWAY, roads[2].roadClass)
        assertEquals(2, roads[0].points.size)
    }

    @Test
    fun malformedJsonReturnsEmptyListSafely() {
        assertTrue(OsmRoadFetcher.parseOverpassJson("not json").isEmpty())
    }

    @Test
    fun spatialCacheHitsWithin180mAndRefetchesBeyond180m() = runBlocking {
        var networkCalls = 0
        var nowMs = 10_000L
        val fetcher = OsmRoadFetcher(
            cacheValidDistanceMeters = 180.0,
            minCooldownMs = 5_000L,
            clock = { nowMs },
            transport = {
                networkCalls++
                sampleOverpassJson
            }
        )

        val origin = GeoPoint(52.9465, -1.1450)
        val first = fetcher.getRoadsAround(origin)
        assertNotNull(first)
        assertEquals(1, networkCalls)

        // Move ~55m north -> cache hit, no new network call
        nowMs += 10_000L
        val nearby = GeoPoint(52.9470, -1.1450)
        val second = fetcher.getRoadsAround(nearby)
        assertNotNull(second)
        assertEquals(1, networkCalls)

        // Move ~250m north -> cache miss, triggers second network call
        nowMs += 10_000L
        val far = GeoPoint(52.9488, -1.1450)
        val third = fetcher.getRoadsAround(far)
        assertNotNull(third)
        assertEquals(2, networkCalls)
    }
}

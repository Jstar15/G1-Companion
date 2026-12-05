package com.example.fahrplan.navigate

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.floor

class TileMiniMapTest {

    @Test
    fun nottinghamCoordinatesMapToExpectedZoom17Tile() {
        val pos = SlippyTileMath.latLonToTile(52.985, -1.150, zoom = 17)
        assertEquals(65117, floor(pos.tileX).toInt())
        assertEquals(42706, floor(pos.tileY).toInt())
    }

    @Test
    fun neighborhoodReturns9SurroundingTiles() {
        val tiles = SlippyTileMath.neighborhood3x3(65119, 42505, 17)
        assertEquals(9, tiles.size)
        assertEquals(TileCoord(17, 65118, 42504), tiles.first())
        assertEquals(TileCoord(17, 65120, 42506), tiles.last())
    }
}

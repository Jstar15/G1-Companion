package com.jstar.g1companion.navigate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    // ---- Round 2 / R2.6: tiles, marker and route must share one clamped zoom -------------------

    @Test
    fun tileZoomClampsToTheTileServersMaximum() {
        assertEquals("z17 must render in z16 space", 16, SlippyTileMath.tileZoom(17))
        assertEquals(16, SlippyTileMath.tileZoom(19))
        assertEquals("zooms the server supports are untouched", 15, SlippyTileMath.tileZoom(15))
        assertEquals(16, SlippyTileMath.tileZoom(16))
    }

    @Test
    fun tileZoomHasALowerBound() {
        assertEquals(1, SlippyTileMath.tileZoom(0))
        assertEquals(1, SlippyTileMath.tileZoom(-3))
    }

    @Test
    fun zoomShiftMatchesTheShiftFetchTileApplies() {
        // fetchTile does `coord.x shr shift`; renderers must project in the same space.
        assertEquals(0, SlippyTileMath.zoomShift(16))
        assertEquals(1, SlippyTileMath.zoomShift(17))
        assertEquals(0, SlippyTileMath.zoomShift(15))
        assertEquals(16, SlippyTileMath.fetchZoom(17))
    }

    @Test
    fun clampingFirstKeepsTheMarkerInsideItsOwnTile() {
        // The bug: the marker was projected at z17 while the stitched grid was z16, so the fraction
        // inside the tile disagreed with the tile the center was taken from.
        val lat = 52.985
        val lon = -1.150
        val z = SlippyTileMath.tileZoom(17)
        val pos = SlippyTileMath.latLonToTile(lat, lon, z)
        val cxTile = floor(pos.tileX).toInt()
        val cyTile = floor(pos.tileY).toInt()

        // The parent tile of the z17 coordinate is exactly the clamped z16 coordinate.
        val raw17 = SlippyTileMath.latLonToTile(lat, lon, 17)
        assertEquals(floor(raw17.tileX).toInt() shr 1, cxTile)
        assertEquals(floor(raw17.tileY).toInt() shr 1, cyTile)

        // And the user's pixel position inside the 3x3 stitched grid stays inside it.
        val userGridX = (pos.tileX - (cxTile - 1)) * SlippyTileMath.TILE_SIZE
        val userGridY = (pos.tileY - (cyTile - 1)) * SlippyTileMath.TILE_SIZE
        val grid = SlippyTileMath.TILE_SIZE * 3
        assertTrue("user x=$userGridX outside 0..$grid", userGridX in 0.0..grid.toDouble())
        assertTrue("user y=$userGridY outside 0..$grid", userGridY in 0.0..grid.toDouble())
    }

    @Test
    fun neighborhoodAtTheClampedZoomUsesClampedTileIndices() {
        val z = SlippyTileMath.tileZoom(17)
        val tiles = SlippyTileMath.neighborhood3x3(32558, 21353, z)
        assertEquals(9, tiles.size)
        assertTrue("every tile must carry the clamped zoom", tiles.all { it.z == 16 })
    }
}

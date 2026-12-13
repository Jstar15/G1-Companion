package com.jstar.g1companion.navigate

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniMapRendererTest {

    @Test
    fun userLocationProjectsToCenterAnchor() {
        val user = GeoPoint(52.9465, -1.1450)
        val p = MiniMapMath.project(user, user, headingDegrees = 0f, width = 136, height = 136)
        assertEquals(68f, p.x, 0.1f)
        assertEquals(136f * 0.70f, p.y, 0.1f)
    }

    @Test
    fun pointAheadAlwaysProjectsDirectlyAboveUserRegardlessOfHeading() {
        val user = GeoPoint(52.9465, -1.1450)
        // ~70m directly North
        val northPt = GeoPoint(52.9465 + (70.0 / 111_320.0), -1.1450)

        // Facing North (0 deg): northPt is straight ahead (x = 68, y < anchorY)
        val pNorth = MiniMapMath.project(northPt, user, headingDegrees = 0f, width = 136, height = 136, viewRadiusMeters = 140.0)
        assertEquals(68f, pNorth.x, 0.5f)
        assertTrue(pNorth.y < 136f * 0.70f - 25f)

        // Facing East (90 deg): northPt is now to our LEFT (x < 68, y == anchorY)
        val pEast = MiniMapMath.project(northPt, user, headingDegrees = 90f, width = 136, height = 136, viewRadiusMeters = 140.0)
        assertTrue(pEast.x < 40f)
        assertEquals(136f * 0.70f, pEast.y, 0.5f)
    }

    @Test
    fun cleanRoadMaskRemovesIsolatedSpeckleAndFillsSingleHole() {
        // 5x5 grid: isolated speckle at (1,1), solid 3x3 block with hole at (3,3)
        val mask = BooleanArray(25)
        mask[1 * 5 + 1] = true // isolated speckle (0 neighbors)
        for (y in 2..4) for (x in 2..4) mask[y * 5 + x] = true
        mask[3 * 5 + 3] = false // hole surrounded by 8 lit neighbors

        val cleaned = MiniMapMath.cleanRoadMask(mask, 5, 5)
        assertEquals(false, cleaned[1 * 5 + 1])
        assertEquals(true, cleaned[3 * 5 + 3])
    }

    @Test
    fun pack1BitPixelsAndRleEncodeCorrectly() {
        // 8x2 grid: row 0 has x=0 only (LSB-first -> 0x01), row 1 has x=1..7 (0xFE)
        val pixels = BooleanArray(16)
        pixels[0] = true
        for (x in 1..7) pixels[8 + x] = true
        val packed = MiniMapMath.pack1BitPixels(pixels, width = 8, height = 2)
        assertArrayEquals(byteArrayOf(0x01, 0xFE.toByte()), packed)

        val rle = MiniMapMath.encodeRle(byteArrayOf(0x00, 0x00, 0x00, 0xFF.toByte()))
        assertArrayEquals(byteArrayOf(0x03, 0x00, 0x01, 0xFF.toByte()), rle)
    }
}

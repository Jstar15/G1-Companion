package com.jstar.g1companion.navigate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import java.io.ByteArrayOutputStream
import kotlin.math.cos
import kotlin.math.sin

data class ProjectedPoint(val x: Float, val y: Float)

/**
 * Pure Kotlin geographic-to-screen heading-up projection math + 1-bit RLE packer.
 * Separated from Android Canvas so projection and bit-packing are 100% JVM unit-testable.
 */
object MiniMapMath {
    const val DEFAULT_SIZE = 136
    const val ANCHOR_Y_RATIO = 0.70f
    private const val METERS_PER_DEGREE_LAT = 111_320.0

    fun project(
        point: GeoPoint,
        userLocation: GeoPoint,
        headingDegrees: Float,
        width: Int = DEFAULT_SIZE,
        height: Int = DEFAULT_SIZE,
        viewRadiusMeters: Double = 140.0
    ): ProjectedPoint {
        val dNorth = (point.lat - userLocation.lat) * METERS_PER_DEGREE_LAT
        val dEast = (point.lon - userLocation.lon) * METERS_PER_DEGREE_LAT *
            cos(Math.toRadians(userLocation.lat))

        val rad = Math.toRadians(headingDegrees.toDouble())
        val cosH = cos(rad)
        val sinH = sin(rad)

        // Rotate so the user's heading points straight UP (-Y on Canvas)
        val forward = dNorth * cosH + dEast * sinH
        val right = -dNorth * sinH + dEast * cosH

        val anchorX = width / 2.0
        val anchorY = height * ANCHOR_Y_RATIO.toDouble()
        val scale = (width / 2.0) / viewRadiusMeters

        val px = (anchorX + right * scale).toFloat()
        val py = (anchorY - forward * scale).toFloat()
        return ProjectedPoint(px, py)
    }

    /**
     * 1-pass 3x3 morphological cleanup for 1-bit road masks:
     * - Closes tiny holes (e.g. OSM street-name letters inside roads) if >= 5 neighbors are lit.
     * - Removes isolated 1-pixel speckles if <= 1 neighbor is lit.
     */
    fun cleanRoadMask(mask: BooleanArray, width: Int, height: Int): BooleanArray {
        val out = mask.copyOf()
        for (y in 1 until height - 1) {
            val rowOff = y * width
            for (x in 1 until width - 1) {
                var neighbors = 0
                for (dy in -1..1) {
                    val nRow = (y + dy) * width
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        if (mask[nRow + x + dx]) neighbors++
                    }
                }
                val idx = rowOff + x
                if (mask[idx]) {
                    if (neighbors <= 1) out[idx] = false
                } else {
                    if (neighbors >= 5) out[idx] = true
                }
            }
        }
        return out
    }

    /**
     * 1-pixel cross dilation to thicken thin 1-2px road lines into bold 3px lines for 1-bit micro-OLED.
     */
    fun dilateCross(mask: BooleanArray, width: Int, height: Int): BooleanArray {
        val out = mask.copyOf()
        for (y in 1 until height - 1) {
            val rowOff = y * width
            for (x in 1 until width - 1) {
                if (mask[rowOff + x]) {
                    out[rowOff + x - 1] = true
                    out[rowOff + x + 1] = true
                    out[rowOff - width + x] = true
                    out[rowOff + width + x] = true
                }
            }
        }
        return out
    }

    /**
     * Packs a boolean pixel grid (row-major, width divisible by 8) into 1-bit LSB-first bytes
     * matching G1 FW 1.6.6 0x0A sub=0x02 mini-map format (bit 0 = leftmost pixel in each 8px group).
     */
    fun pack1BitPixels(pixels: BooleanArray, width: Int, height: Int): ByteArray {
        val bytesPerRow = (width + 7) / 8
        val out = ByteArray(bytesPerRow * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (pixels[y * width + x]) {
                    val byteIdx = y * bytesPerRow + (x / 8)
                    val bitMask = 1 shl (x % 8)
                    out[byteIdx] = (out[byteIdx].toInt() or bitMask).toByte()
                }
            }
        }
        return out
    }

    /**
     * Encodes packed 1-bit bytes into G1 Navigate [count, byte] RLE pairs (max run 255).
     */
    fun encodeRle(rawBytes: ByteArray): ByteArray {
        if (rawBytes.isEmpty()) return ByteArray(0)
        val out = ByteArrayOutputStream(rawBytes.size / 2)
        var i = 0
        while (i < rawBytes.size) {
            val value = rawBytes[i]
            var count = 1
            while (i + count < rawBytes.size && rawBytes[i + count] == value && count < 255) {
                count++
            }
            out.write(count)
            out.write(value.toInt() and 0xFF)
            i += count
        }
        return out.toByteArray()
    }
}

/**
 * Renders a crisp 136x136 heading-up monochrome mini-map from OSM road vectors.
 */
object MiniMapRenderer {

    fun renderBitmap(
        snapshot: LocalRoadSnapshot?,
        userLocation: GeoPoint,
        headingDegrees: Float,
        highlightStreetName: String? = null,
        viewRadiusMeters: Double = 140.0,
        size: Int = MiniMapMath.DEFAULT_SIZE,
        foregroundColor: Int = Color.parseColor("#2EFF7A")
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)

        val roadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = foregroundColor
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        val highlightTarget = highlightStreetName?.trim()?.lowercase()?.takeIf { it.length >= 3 }
        val roads = snapshot?.roads.orEmpty()

        // 1. Draw regular road network (minor -> major)
        val ordered = roads.sortedBy {
            when (it.roadClass) {
                RoadClass.FOOTWAY -> 0
                RoadClass.RESIDENTIAL -> 1
                RoadClass.SECONDARY -> 2
                RoadClass.MAJOR -> 3
            }
        }

        for (road in ordered) {
            val isHighlighted = highlightTarget != null &&
                road.name?.lowercase()?.contains(highlightTarget) == true

            roadPaint.strokeWidth = when {
                isHighlighted -> 5.2f
                road.roadClass == RoadClass.MAJOR -> 3.8f
                road.roadClass == RoadClass.SECONDARY -> 2.8f
                road.roadClass == RoadClass.RESIDENTIAL -> 2.0f
                else -> 1.1f
            }
            roadPaint.alpha = when {
                isHighlighted -> 255
                road.roadClass == RoadClass.FOOTWAY -> 150
                else -> 225
            }

            val path = Path()
            road.points.forEachIndexed { idx, pt ->
                val proj = MiniMapMath.project(pt, userLocation, headingDegrees, size, size, viewRadiusMeters)
                if (idx == 0) path.moveTo(proj.x, proj.y) else path.lineTo(proj.x, proj.y)
            }
            canvas.drawPath(path, roadPaint)
        }

        // 2. Draw crisp upward user position chevron with black halo for readability
        val cx = size / 2f
        val cy = size * MiniMapMath.ANCHOR_Y_RATIO
        val arrowPath = Path().apply {
            moveTo(cx, cy - 11f)
            lineTo(cx + 8f, cy + 7f)
            lineTo(cx, cy + 3f)
            lineTo(cx - 8f, cy + 7f)
            close()
        }

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            strokeJoin = Paint.Join.ROUND
        }
        val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = foregroundColor
            style = Paint.Style.FILL
        }
        canvas.drawPath(arrowPath, haloPaint)
        canvas.drawPath(arrowPath, arrowFillPaint)

        // 3. Subtle clean border
        val borderPaint = Paint().apply {
            color = foregroundColor
            alpha = 90
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }
        canvas.drawRect(1f, 1f, size - 1f, size - 1f, borderPaint)

        return bitmap
    }

    fun toG1RleBytes(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val intPixels = IntArray(w * h)
        bitmap.getPixels(intPixels, 0, w, 0, 0, w, h)
        val bools = BooleanArray(w * h) { idx ->
            val c = intPixels[idx]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            (r + g + b) > 120
        }
        val packed = MiniMapMath.pack1BitPixels(bools, w, h)
        return MiniMapMath.encodeRle(packed)
    }
}

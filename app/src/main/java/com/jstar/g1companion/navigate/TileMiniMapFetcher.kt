package com.jstar.g1companion.navigate

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Log
import com.jstar.g1companion.core.G1TurnIcon
import com.jstar.g1companion.utils.G1HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

data class TileCoord(val z: Int, val x: Int, val y: Int)
data class SlippyPosition(val tileX: Double, val tileY: Double)
data class OverviewRenderResult(
    val previewBitmap: Bitmap,
    val g1Bytes: ByteArray
)

/**
 * Pure Web Mercator (Slippy Map) tile math — 100% JVM unit-testable.
 */
object SlippyTileMath {
    const val TILE_SIZE = 256

    /** ArcGIS World_Dark_Gray_Base serves tiles up to z16; above that the parent tile is reused. */
    const val MAX_TILE_ZOOM = 16
    const val MIN_TILE_ZOOM = 1

    /**
     * The zoom everything on the mini-map must be projected in.
     *
     * [TileMiniMapFetcher] rendered z17 tiles by shifting them to their z16 parent, but projected the
     * user marker and the route in z17 space: neighbouring tiles collapsed onto the same parent and
     * the route no longer lined up with the roads. Clamping *before* any projection keeps tiles,
     * marker and route in one coordinate space.
     */
    fun tileZoom(zoom: Int): Int = zoom.coerceIn(MIN_TILE_ZOOM, MAX_TILE_ZOOM)

    /** Parent zoom used for the tile request of a z[zoom] coordinate (never above [MAX_TILE_ZOOM]). */
    fun fetchZoom(zoom: Int): Int = tileZoom(zoom)

    /** How many times [fetchZoom] tiles have to be subdivided to reach [zoom]. */
    fun zoomShift(zoom: Int): Int = (zoom - fetchZoom(zoom)).coerceAtLeast(0)

    fun latLonToTile(lat: Double, lon: Double, zoom: Int): SlippyPosition {
        val n = (1 shl zoom).toDouble()
        val x = (lon + 180.0) / 360.0 * n
        val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
        return SlippyPosition(x, y)
    }

    fun neighborhood3x3(centerTileX: Int, centerTileY: Int, zoom: Int): List<TileCoord> {
        val maxIdx = (1 shl zoom) - 1
        val out = ArrayList<TileCoord>(9)
        for (dy in -1..1) {
            for (dx in -1..1) {
                val tx = (centerTileX + dx).coerceIn(0, maxIdx)
                val ty = (centerTileY + dy).coerceIn(0, maxIdx)
                out.add(TileCoord(zoom, tx, ty))
            }
        }
        return out
    }
}

/**
 * Fast CDN-backed CartoDB Dark Matter (no-labels) tile fetcher + 1-bit heading-up G1 mini-map renderer.
 * Zero API keys, ~50-300ms CDN response, local in-memory tile cache.
 */
class TileMiniMapFetcher {
    companion object {
        private const val TAG = "TileMiniMapFetcher"
        private val SUBDOMAINS = arrayOf("a", "b", "c", "d")

        private val httpClient: OkHttpClient by lazy {
            G1HttpClient.client(connectSec = 6, readSec = 8)
        }
    }

    private val tileCache = ConcurrentHashMap<TileCoord, Bitmap>()

    /**
     * Drops every cached bitmap (tiles plus the stitched 3x3 grid).
     *
     * Tiles are large ARGB bitmaps; without this they stayed alive for the life of the process even
     * after the Navigate screen was gone.
     */
    @Synchronized
    fun clearCaches() {
        synchronized(stitchLock) {
            cachedStitchedBitmap?.let { runCatching { it.recycle() } }
            cachedStitchedBitmap = null
            cachedStitchKey = null
        }
        tileCache.values.forEach { runCatching { it.recycle() } }
        tileCache.clear()
    }

    // Cached 3x3 stitched 768x768 grid so in-place compass rotation does 0 network calls AND 0 re-stitching!
    private val stitchLock = Any()
    @Volatile private var cachedStitchKey: TileCoord? = null
    @Volatile private var cachedStitchedBitmap: Bitmap? = null

    private suspend fun getOrStitch3x3(cxTile: Int, cyTile: Int, zoom: Int): Bitmap? {
        val key = TileCoord(zoom, cxTile, cyTile)
        synchronized(stitchLock) {
            val existing = cachedStitchedBitmap
            if (cachedStitchKey == key && existing != null && !existing.isRecycled) {
                return existing
            }
        }

        val coords = SlippyTileMath.neighborhood3x3(cxTile, cyTile, zoom)
        val tiles = coroutineScope {
            coords.map { coord -> async { coord to fetchTile(coord) } }.awaitAll()
        }
        // Require the center tile (where the user actually is) so we never render an empty black void
        val centerLoaded = tiles.any { it.first == key && it.second != null }
        if (!centerLoaded) return null

        val gridSize = SlippyTileMath.TILE_SIZE * 3
        val stitched = Bitmap.createBitmap(gridSize, gridSize, Bitmap.Config.ARGB_8888)
        val stitchCanvas = Canvas(stitched)
        stitchCanvas.drawColor(Color.BLACK)
        for ((coord, bmp) in tiles) {
            if (bmp == null) continue
            val dx = coord.x - (cxTile - 1)
            val dy = coord.y - (cyTile - 1)
            stitchCanvas.drawBitmap(
                bmp,
                (dx * SlippyTileMath.TILE_SIZE).toFloat(),
                (dy * SlippyTileMath.TILE_SIZE).toFloat(),
                null
            )
        }

        synchronized(stitchLock) {
            cachedStitchKey = key
            cachedStitchedBitmap = stitched
        }
        return stitched
    }

    suspend fun renderHeadingUpMiniMap(
        location: GeoPoint,
        headingDegrees: Float,
        zoom: Int = 17,
        size: Int = MiniMapMath.DEFAULT_SIZE,
        routePoints: List<GeoPoint> = emptyList(),
        targetBearingDeg: Float? = null,
        /** Screen pixels per tile pixel. Keep the same value at different [size]s to keep framing. */
        viewScale: Float = 0.75f,
        foregroundColor: Int = Color.parseColor("#2EFF7A"),
        roadColor: Int = 0,
        markerColor: Int = 0,
        routeColor: Int = 0,
        backgroundColor: Int = Color.BLACK,
        drawFrame: Boolean = true
    ): Bitmap? = withContext(Dispatchers.IO) {
        val effectiveRoad = if (roadColor == 0) foregroundColor else roadColor
        val effectiveMarker = if (markerColor == 0) foregroundColor else markerColor
        val effectiveRoute = if (routeColor == 0) foregroundColor else routeColor
        // Stroke/arrow weight, relative to the 136 px lens target. Capped on the preview so lines
        // stay navigation-bold without turning into blobs.
        val px = (size / MiniMapMath.DEFAULT_SIZE.toFloat()).coerceIn(1f, 1.75f)
        // Clamp BEFORE projecting anything: the tile server stops at z16, and projecting the marker
        // and route in z17 while stitching z16 parents put them in different coordinate spaces.
        val z = SlippyTileMath.tileZoom(zoom)
        val pos = SlippyTileMath.latLonToTile(location.lat, location.lon, z)
        val cxTile = floor(pos.tileX).toInt()
        val cyTile = floor(pos.tileY).toInt()

        val stitched = getOrStitch3x3(cxTile, cyTile, z) ?: return@withContext null

        // User's exact pixel coordinate inside the 768x768 stitched tile grid
        val userGridX = ((pos.tileX - (cxTile - 1)) * SlippyTileMath.TILE_SIZE).toFloat()
        val userGridY = ((pos.tileY - (cyTile - 1)) * SlippyTileMath.TILE_SIZE).toFloat()

        // Rotate heading-up around user position and place at (size/2, size*0.70)
        val rotated = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val rotCanvas = Canvas(rotated)
        rotCanvas.drawColor(backgroundColor)

        val matrix = Matrix().apply {
            postTranslate(-userGridX, -userGridY)
            postRotate(-headingDegrees)
            postScale(viewScale, viewScale)
            postTranslate(size / 2f, size * MiniMapMath.ANCHOR_Y_RATIO)
        }
        rotCanvas.drawBitmap(stitched, matrix, Paint(Paint.FILTER_BITMAP_FLAG))

        // Esri World_Dark_Gray_Base has a clean bimodal luma split:
        // Land/parks ~60-79, buildings ~80-86, continuous roads >= 92.
        val pixels = IntArray(size * size)
        rotated.getPixels(pixels, 0, size, 0, 0, size, size)
        val rawMask = BooleanArray(size * size) { i ->
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val luma = (r * 3 + g * 6 + b) / 10
            luma >= 92
        }
        // Keep surrounding background roads thin & crisp so the bold target route stands out unmistakably!
        val cleaned = MiniMapMath.cleanRoadMask(rawMask, size, size)
        var roadPixelCount = 0
        for (i in pixels.indices) {
            if (cleaned[i]) {
                roadPixelCount++
                pixels[i] = effectiveRoad
            } else {
                pixels[i] = backgroundColor
            }
        }
        // Do not send an empty/unrendered map to glasses until actual road geometry is visible
        if (roadPixelCount < 35 && routePoints.size < 2) {
            return@withContext null
        }
        rotated.setPixels(pixels, 0, size, 0, 0, size, size)

        // Overlay the real geographic route path (highlighted differently from normal roads)
        // + a real-world target bearing pointer on the rim so you know if you're facing the right way!
        val overlay = Canvas(rotated)
        val cx = size / 2f
        val cy = size * MiniMapMath.ANCHOR_Y_RATIO

        if (routePoints.size >= 2) {
            val routePath = Path()
            val ptArr = FloatArray(2)
            routePoints.forEachIndexed { idx, gp ->
                // Same clamped zoom as the tiles and the marker, so the route lines up with the roads.
                val gpTile = SlippyTileMath.latLonToTile(gp.lat, gp.lon, z)
                ptArr[0] = ((gpTile.tileX - (cxTile - 1)) * SlippyTileMath.TILE_SIZE).toFloat()
                ptArr[1] = ((gpTile.tileY - (cyTile - 1)) * SlippyTileMath.TILE_SIZE).toFloat()
                matrix.mapPoints(ptArr)
                if (idx == 0) routePath.moveTo(ptArr[0], ptArr[1]) else routePath.lineTo(ptArr[0], ptArr[1])
            }
            // Thick black halo + bold dotted/dashed bright route line so the target road stands out clearly!
            overlay.drawPath(
                routePath,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    style = Paint.Style.STROKE
                    strokeWidth = 9f * px
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
            )
            overlay.drawPath(
                routePath,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = effectiveRoute
                    style = Paint.Style.STROKE
                    strokeWidth = 4.5f * px
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
            )
        }

        // Draw crisp upward user chevron + subtle frame
        val arrowPath = Path().apply {
            moveTo(cx, cy - 11f * px)
            lineTo(cx + 8f * px, cy + 7f * px)
            lineTo(cx, cy + 3f * px)
            lineTo(cx - 8f * px, cy + 7f * px)
            close()
        }
        overlay.drawPath(
            arrowPath,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.STROKE
                strokeWidth = 4.5f * px
                strokeJoin = Paint.Join.ROUND
            }
        )
        overlay.drawPath(
            arrowPath,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = effectiveMarker
                style = Paint.Style.FILL
            }
        )
        if (drawFrame) {
            overlay.drawRect(
                1f, 1f, size - 1f, size - 1f,
                Paint().apply {
                    color = foregroundColor
                    alpha = 90
                    style = Paint.Style.STROKE
                    strokeWidth = 1.5f * px
                }
            )
        }

        rotated
    }

    /**
     * Draws a crisp real-world target direction pointer near the rim of the 136x136 mini-map.
     * Points straight up (12 o'clock) when you are facing the right way!
     */
    private fun drawTargetRimPointer(
        canvas: Canvas,
        relativeDeg: Float,
        size: Int,
        fgColor: Int
    ) {
        val center = size / 2f
        val radius = size * 0.43f
        val rad = Math.toRadians(relativeDeg.toDouble())
        val tipX = center + (kotlin.math.sin(rad) * radius).toFloat()
        val tipY = center - (kotlin.math.cos(rad) * radius).toFloat()

        canvas.save()
        canvas.rotate(relativeDeg, tipX, tipY)
        val pointer = Path().apply {
            moveTo(tipX, tipY - 6f)
            lineTo(tipX - 7f, tipY + 6f)
            lineTo(tipX + 7f, tipY + 6f)
            close()
        }
        canvas.drawPath(
            pointer,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.STROKE
                strokeWidth = 4.5f
                strokeJoin = Paint.Join.ROUND
            }
        )
        canvas.drawPath(
            pointer,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fgColor
                style = Paint.Style.FILL
            }
        )
        canvas.restore()
    }

    /**
     * Renders a wide 488x136 2-plane Overview Map (8,296-byte dim roads plane + 8,296-byte bright
     * overlay plane = 16,592 bytes total, exact G1 FW 1.6.6 `0x0A sub=0x03` format!).
     */
    suspend fun renderOverview(
        location: GeoPoint,
        headingDegrees: Float,
        destination: GeoPoint? = null,
        routePoints: List<GeoPoint> = emptyList(),
        lockedViewport: OverviewViewport? = null,
        zoom: Int = 15,
        foregroundColor: Int = Color.parseColor("#2EFF7A")
    ): OverviewRenderResult? = withContext(Dispatchers.IO) {
        val width = OverviewBoundsMath.OVERVIEW_WIDTH   // 488
        val height = OverviewBoundsMath.OVERVIEW_HEIGHT // 136
        val dimRoadColor = Color.parseColor("#147A3C")

        if (destination != null) {
            return@withContext renderDestinationOverview(
                location = location,
                headingDegrees = headingDegrees,
                destination = destination,
                routePoints = routePoints,
                lockedViewport = lockedViewport,
                foregroundColor = foregroundColor,
                dimRoadColor = dimRoadColor
            )
        }

        // Same rule as the heading-up renderer: never project above the tile server's max zoom.
        val z = SlippyTileMath.tileZoom(zoom)
        val pos = SlippyTileMath.latLonToTile(location.lat, location.lon, z)
        val cxTile = floor(pos.tileX).toInt()
        val cyTile = floor(pos.tileY).toInt()

        val stitched = getOrStitch3x3(cxTile, cyTile, z) ?: return@withContext null

        val userGridX = ((pos.tileX - (cxTile - 1)) * SlippyTileMath.TILE_SIZE).toFloat()
        val userGridY = ((pos.tileY - (cyTile - 1)) * SlippyTileMath.TILE_SIZE).toFloat()

        val roadBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val roadCanvas = Canvas(roadBmp)
        roadCanvas.drawColor(Color.BLACK)
        val matrix = Matrix().apply {
            postTranslate(-userGridX, -userGridY)
            postRotate(-headingDegrees)
            postScale(0.70f, 0.70f)
            postTranslate(width / 2f, height * 0.56f)
        }
        roadCanvas.drawBitmap(stitched, matrix, Paint(Paint.FILTER_BITMAP_FLAG))

        val pixels = IntArray(width * height)
        roadBmp.getPixels(pixels, 0, width, 0, 0, width, height)
        val rawMask = BooleanArray(width * height) { i ->
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            ((r * 3 + g * 6 + b) / 10) >= 84
        }
        val baseMask = MiniMapMath.dilateCross(
            MiniMapMath.cleanRoadMask(rawMask, width, height),
            width,
            height
        )
        roadBmp.recycle()

        // Plane 2 (bright overlay): user ring + facing chevron + North compass
        val overlayBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val ovCanvas = Canvas(overlayBmp)
        ovCanvas.drawColor(Color.BLACK)
        drawUserMarker(ovCanvas, width / 2f, height * 0.56f, rotationDeg = 0f, fgColor = Color.WHITE)
        drawCompassNorth(ovCanvas, width - 24f, 24f, northAngleDeg = -headingDegrees, fgColor = Color.WHITE)

        overlayBmp.getPixels(pixels, 0, width, 0, 0, width, height)
        val overlayMask = BooleanArray(width * height) { i -> (pixels[i] and 0xFF) > 128 }
        overlayBmp.recycle()

        // Pack 2 planes: 8,296 bytes (base roads) + 8,296 bytes (bright overlay) = 16,592 bytes
        val baseBytes = MiniMapMath.pack1BitPixels(baseMask, width, height)
        val overlayBytes = MiniMapMath.pack1BitPixels(overlayMask, width, height)
        val packed = baseBytes + overlayBytes

        // Composite WYSIWYG 2-tone green preview bitmap (488x136)
        val preview = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (i in pixels.indices) {
            pixels[i] = when {
                overlayMask[i] -> foregroundColor
                baseMask[i] -> dimRoadColor
                else -> Color.BLACK
            }
        }
        preview.setPixels(pixels, 0, width, 0, 0, width, height)

        OverviewRenderResult(previewBitmap = preview, g1Bytes = packed)
    }

    private suspend fun renderDestinationOverview(
        location: GeoPoint,
        headingDegrees: Float,
        destination: GeoPoint,
        routePoints: List<GeoPoint>,
        lockedViewport: OverviewViewport?,
        foregroundColor: Int,
        dimRoadColor: Int
    ): OverviewRenderResult? = withContext(Dispatchers.IO) {
        val width = OverviewBoundsMath.OVERVIEW_WIDTH   // 488
        val height = OverviewBoundsMath.OVERVIEW_HEIGHT // 136
        val vp = if (lockedViewport != null &&
            OverviewBoundsMath.isInsideViewport(location, lockedViewport) &&
            OverviewBoundsMath.isInsideViewport(destination, lockedViewport)
        ) {
            lockedViewport
        } else {
            val fitList = buildList {
                add(location)
                add(destination)
                addAll(routePoints)
            }
            OverviewBoundsMath.fitPoints(fitList, width = width, height = height)
        }

        val coords = ArrayList<TileCoord>()
        // OverviewBoundsMath may fit at a zoom above the tile server's maximum; the coordinate list
        // must use the same clamped zoom the tiles are actually fetched at, otherwise the prefetch
        // asked for z17 tiles that fetchTile silently shifted to z16.
        val tileZ = SlippyTileMath.tileZoom(vp.zoom)
        for (ty in vp.minTileY..vp.maxTileY) {
            for (tx in vp.minTileX..vp.maxTileX) {
                coords.add(TileCoord(tileZ, tx, ty))
            }
        }
        val tiles = coroutineScope {
            coords.map { coord -> async { coord to fetchTile(coord) } }.awaitAll()
        }

        val roadBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val roadCanvas = Canvas(roadBmp)
        roadCanvas.drawColor(Color.BLACK)
        for ((coord, bmp) in tiles) {
            if (bmp == null) continue
            val left = (width / 2.0 + (coord.x - vp.centerTileX) * SlippyTileMath.TILE_SIZE).toFloat()
            val top = (height / 2.0 + (coord.y - vp.centerTileY) * SlippyTileMath.TILE_SIZE).toFloat()
            roadCanvas.drawBitmap(bmp, left, top, null)
        }

        val pixels = IntArray(width * height)
        roadBmp.getPixels(pixels, 0, width, 0, 0, width, height)
        val rawMask = BooleanArray(width * height) { i ->
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            ((r * 3 + g * 6 + b) / 10) >= 82
        }
        val baseMask = MiniMapMath.cleanRoadMask(rawMask, width, height)
        roadBmp.recycle()

        // Plane 2 (bright overlay): route polyline + YOU marker + Destination pin + North compass
        val overlayBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val overlay = Canvas(overlayBmp)
        overlay.drawColor(Color.BLACK)

        val pathPts = if (routePoints.size >= 2) routePoints else listOf(location, destination)
        val routePath = Path()
        pathPts.forEachIndexed { idx, pt ->
            val (px, py) = OverviewBoundsMath.geoToOverviewPixel(pt, vp, width, height)
            if (idx == 0) routePath.moveTo(px, py) else routePath.lineTo(px, py)
        }
        overlay.drawPath(
            routePath,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 4f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        )

        val (ux, uy) = OverviewBoundsMath.geoToOverviewPixel(location, vp, width, height)
        drawUserMarker(overlay, ux, uy, rotationDeg = headingDegrees, fgColor = Color.WHITE)

        val (dx, dy) = OverviewBoundsMath.geoToOverviewPixel(destination, vp, width, height)
        drawDestinationPin(overlay, dx, dy, fgColor = Color.WHITE)

        drawCompassNorth(overlay, width - 24f, 24f, northAngleDeg = 0f, fgColor = Color.WHITE)

        overlayBmp.getPixels(pixels, 0, width, 0, 0, width, height)
        val overlayMask = BooleanArray(width * height) { i -> (pixels[i] and 0xFF) > 128 }
        overlayBmp.recycle()

        val baseBytes = MiniMapMath.pack1BitPixels(baseMask, width, height)
        val overlayBytes = MiniMapMath.pack1BitPixels(overlayMask, width, height)
        val packed = baseBytes + overlayBytes

        val preview = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (i in pixels.indices) {
            pixels[i] = when {
                overlayMask[i] -> foregroundColor
                baseMask[i] -> dimRoadColor
                else -> Color.BLACK
            }
        }
        preview.setPixels(pixels, 0, width, 0, 0, width, height)

        OverviewRenderResult(previewBitmap = preview, g1Bytes = packed)
    }

    private fun drawUserMarker(canvas: Canvas, cx: Float, cy: Float, rotationDeg: Float, fgColor: Int) {
        // Outer position ring + dark halo
        canvas.drawCircle(
            cx, cy, 20f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.STROKE
                strokeWidth = 6f
            }
        )
        canvas.drawCircle(
            cx, cy, 20f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fgColor
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }
        )

        canvas.save()
        canvas.rotate(rotationDeg, cx, cy)
        val arrow = Path().apply {
            moveTo(cx, cy - 14f)
            lineTo(cx + 11f, cy + 9f)
            lineTo(cx, cy + 3f)
            lineTo(cx - 11f, cy + 9f)
            close()
        }
        canvas.drawPath(
            arrow,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.STROKE
                strokeWidth = 5.5f
                strokeJoin = Paint.Join.ROUND
            }
        )
        canvas.drawPath(
            arrow,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fgColor
                style = Paint.Style.FILL
            }
        )
        canvas.restore()
    }

    private fun drawDestinationPin(canvas: Canvas, tipX: Float, tipY: Float, fgColor: Int) {
        // Bold teardrop map pin standing above (tipX, tipY) + ground target ring
        canvas.drawCircle(
            tipX, tipY, 5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.FILL
            }
        )
        canvas.drawCircle(
            tipX, tipY, 3f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fgColor
                style = Paint.Style.FILL
            }
        )

        val headCy = tipY - 24f
        val pinPath = Path().apply {
            moveTo(tipX, tipY - 2f)
            lineTo(tipX - 13f, headCy + 5f)
            lineTo(tipX + 13f, headCy + 5f)
            close()
        }
        // Black halo around pin body & head
        canvas.drawPath(
            pinPath,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.STROKE
                strokeWidth = 6f
                strokeJoin = Paint.Join.ROUND
            }
        )
        canvas.drawCircle(
            tipX, headCy, 15f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.FILL
            }
        )
        // Filled pin head + stem
        canvas.drawPath(
            pinPath,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fgColor
                style = Paint.Style.FILL
            }
        )
        canvas.drawCircle(
            tipX, headCy, 12.5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fgColor
                style = Paint.Style.FILL
            }
        )
        // Hollow dark center hole so it reads unmistakably as a map pin
        canvas.drawCircle(
            tipX, headCy, 5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.FILL
            }
        )
    }

    private fun drawCompassNorth(canvas: Canvas, nCx: Float, nCy: Float, northAngleDeg: Float, fgColor: Int) {
        val northRad = Math.toRadians(northAngleDeg.toDouble())
        val nDx = (kotlin.math.sin(northRad) * 13.0).toFloat()
        val nDy = (-kotlin.math.cos(northRad) * 13.0).toFloat()
        canvas.drawCircle(
            nCx, nCy, 16f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.FILL
            }
        )
        canvas.drawCircle(
            nCx, nCy, 16f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fgColor
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
        )
        canvas.drawLine(
            nCx, nCy, nCx + nDx, nCy + nDy,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fgColor
                strokeWidth = 3f
                strokeCap = Paint.Cap.ROUND
            }
        )
    }

    suspend fun renderOverviewBytes(
        location: GeoPoint,
        headingDegrees: Float,
        zoom: Int = 15
    ): ByteArray? {
        val res = renderOverview(location, headingDegrees, zoom = zoom) ?: return null
        res.previewBitmap.recycle()
        return res.g1Bytes
    }

    private fun fetchTile(coord: TileCoord): Bitmap? {
        tileCache[coord]?.let { return it }
        if (tileCache.size > 48) tileCache.clear()

        // ArcGIS World_Dark_Gray_Base uses /{z}/{y}/{x} order (max zoom 16, free, no API key).
        // The requested zoom has to be scaled down with the tile index: at z17 the same place is
        // tile (2x, 2y) of z16, so sending the z17 x/y with a z16 URL fetched a tile from a
        // completely different area (the map showed a random part of the city).
        val safeZ = coord.z.coerceAtMost(16)
        val shift = (coord.z - safeZ).coerceAtLeast(0)
        val tileX = coord.x shr shift
        val tileY = coord.y shr shift
        val url = "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/$safeZ/$tileY/$tileX"
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "G1Companion/1.2 (Android; Even Realities G1)")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Tile HTTP ${resp.code} for $url")
                    return null
                }
                val bytes = resp.body?.bytes() ?: return null
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
                tileCache[coord] = bmp
                bmp
            }
        } catch (e: Exception) {
            Log.w(TAG, "Tile fetch failed for $url: ${e.message}")
            null
        }
    }
}

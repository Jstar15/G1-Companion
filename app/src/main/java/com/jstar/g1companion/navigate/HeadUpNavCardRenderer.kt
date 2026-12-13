package com.jstar.g1companion.navigate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.jstar.g1companion.core.G1DistanceUnit
import com.jstar.g1companion.core.G1TurnIcon
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Renders a crisp, 3-zone 488x136 2-plane Head-Up Navigation Cockpit Card for G1 `0x0A sub=0x03`
 * (8,296-byte dim frame/label plane + 8,296-byte bright arrow/data overlay plane = 16,592 bytes).
 *
 * Layout (488 x 136):
 * - Left  (12..114):  Bold turn arrow + maneuver label ("RIGHT", "LEFT", "STRAIGHT", etc.)
 * - Center(126..390): Next step distance & action, bold street name, divider, Arrival/ETA + remaining
 * - Right (400..476): Live compass ring with North needle + cardinal heading ("NE 45°") + mode
 */
object HeadUpNavCardRenderer {
    const val WIDTH = 488
    const val HEIGHT = 136

    fun render(
        cue: NavigationCue?,
        headingDegrees: Float = 0f,
        targetBearingDeg: Float? = null,
        isDriving: Boolean = false,
        brightColor: Int = Color.parseColor("#2EFF7A"),
        dimColor: Int = Color.parseColor("#147A3C")
    ): OverviewRenderResult {
        // Plane 1 (dim base): outer border, icon box, dividers, subtle labels, compass ring
        val baseBmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val baseCanvas = Canvas(baseBmp)
        baseCanvas.drawColor(Color.BLACK)

        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val dimLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 14f
        }

        // Outer frame + left icon box + center horizontal divider + right vertical divider
        baseCanvas.drawRoundRect(RectF(2f, 2f, WIDTH - 2f, HEIGHT - 2f), 14f, 14f, framePaint)
        baseCanvas.drawRoundRect(RectF(12f, 14f, 114f, 122f), 12f, 12f, framePaint)
        baseCanvas.drawLine(126f, 84f, 386f, 84f, framePaint)
        baseCanvas.drawLine(394f, 14f, 394f, 122f, framePaint)

        val rightCx = 438f
        val modeLabel = if (isDriving) "DRIVE" else "WALK"
        val modePaint = Paint(dimLabelPaint).apply {
            textSize = 13f
            textAlign = Paint.Align.CENTER
        }
        val thenStep = parseThenTurn(cue?.rawInstruction.orEmpty())
        baseCanvas.drawText(if (thenStep != null) "THEN" else "MODE", rightCx, 30f, modePaint)
        baseCanvas.drawText(modeLabel, rightCx, 118f, modePaint)

        // Plane 2 (bright overlay): turn arrow, action text, next step, street, ETA, compass needle + cardinal
        val overlayBmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val ovCanvas = Canvas(overlayBmp)
        ovCanvas.drawColor(Color.BLACK)

        val turnIcon = cue?.turnIcon ?: G1TurnIcon.STRAIGHT
        drawTurnArrow(ovCanvas, turnIcon, cx = 63f, cy = 54f)

        val actionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 14f
            textAlign = Paint.Align.CENTER
        }
        ovCanvas.drawText(turnShortLabel(turnIcon), 63f, 112f, actionPaint)

        val textX = 128f
        val maxTextW = 384f - textX

        val distText = if (cue != null && cue.distanceValue > 0) {
            "${cue.distanceValue} ${unitShort(cue.distanceUnit)}"
        } else {
            ""
        }
        val streetText = (cue?.streetName?.ifBlank { null } ?: "Ready for Google Maps").trim()
        val etaRaw = cue?.etaText?.trim().orEmpty()
        val remRaw = cue?.remainingDistanceText?.trim().orEmpty()
        val bottomLine = buildString {
            if (etaRaw.isNotEmpty()) {
                val hasPrefix = etaRaw.startsWith("Arrive", ignoreCase = true) ||
                    etaRaw.startsWith("ETA", ignoreCase = true)
                append(if (hasPrefix) etaRaw else "ETA $etaRaw")
            } else {
                append("Head-Up Nav")
            }
            if (remRaw.isNotEmpty() && remRaw != "0 m") {
                append("  •  ")
                append(remRaw)
            }
        }

        val bigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 28f
        }
        val streetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 22f
        }
        val etaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 21f
        }

        if (distText.isNotEmpty()) {
            // Top line: big bright distance + dim maneuver eyebrow
            val distW = bigPaint.measureText(distText)
            ovCanvas.drawText(distText, textX, 40f, bigPaint)
            val actionCue = "• ${turnLongLabel(turnIcon)}"
            val eyebrowX = textX + distW + 10f
            if (eyebrowX < 370f) {
                baseCanvas.drawText(
                    ellipsize(actionCue, dimLabelPaint, 384f - eyebrowX),
                    eyebrowX,
                    38f,
                    dimLabelPaint
                )
            }
            // Middle line: street name
            ovCanvas.drawText(ellipsize(streetText, streetPaint, maxTextW), textX, 72f, streetPaint)
        } else {
            // No next-turn distance yet (e.g. "Head towards Gamston Cres")
            baseCanvas.drawText("NEXT DIRECTION", textX, 32f, dimLabelPaint)
            ovCanvas.drawText(ellipsize(streetText, bigPaint, maxTextW), textX, 68f, bigPaint)
        }

        // Bottom line: Arrival / ETA + remaining distance
        ovCanvas.drawText(ellipsize(bottomLine, etaPaint, maxTextW), textX, 114f, etaPaint)

        // Right panel: "THEN" next direction after (if Google Maps includes a "then ..." step),
        // otherwise a clean big ETA/Arrival time readout so the space is genuinely useful at a glance!
        val rightLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 14f
            textAlign = Paint.Align.CENTER
        }
        if (thenStep != null) {
            drawTurnArrow(ovCanvas, thenStep, cx = rightCx, cy = 62f)
            ovCanvas.drawText(turnShortLabel(thenStep), rightCx, 100f, rightLabelPaint)
        } else {
            val clockText = etaRaw.replace(Regex("^Arrive\\s+", RegexOption.IGNORE_CASE), "").trim()
                .ifBlank { "--:--" }
            val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textSize = if (clockText.length <= 5) 24f else 18f
                textAlign = Paint.Align.CENTER
            }
            ovCanvas.drawText(ellipsize(clockText, clockPaint, 78f), rightCx, 72f, clockPaint)
            ovCanvas.drawText("ETA", rightCx, 94f, rightLabelPaint)
        }

        // Pack into 2-plane 16,592-byte LSB-first buffer (8,296 base + 8,296 overlay)
        val pixels = IntArray(WIDTH * HEIGHT)
        baseBmp.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        val baseMask = BooleanArray(WIDTH * HEIGHT) { i -> (pixels[i] and 0xFF) > 128 }
        baseBmp.recycle()

        overlayBmp.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        val overlayMask = BooleanArray(WIDTH * HEIGHT) { i -> (pixels[i] and 0xFF) > 128 }
        overlayBmp.recycle()

        val g1Bytes = MiniMapMath.pack1BitPixels(baseMask, WIDTH, HEIGHT) +
            MiniMapMath.pack1BitPixels(overlayMask, WIDTH, HEIGHT)

        // Composite 2-tone green WYSIWYG preview bitmap
        val preview = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        for (i in pixels.indices) {
            pixels[i] = when {
                overlayMask[i] -> brightColor
                baseMask[i] -> dimColor
                else -> Color.BLACK
            }
        }
        preview.setPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)

        return OverviewRenderResult(previewBitmap = preview, g1Bytes = g1Bytes)
    }

    /** Extracts a secondary "then ..." maneuver if present in Google Maps' instruction text. */
    private fun parseThenTurn(rawInstruction: String): G1TurnIcon? {
        val idx = rawInstruction.lowercase().indexOf("then ")
        if (idx < 0) return null
        val after = rawInstruction.substring(idx + 5).lowercase()
        return when {
            after.contains("arrive") || after.contains("destination") -> G1TurnIcon.ARRIVE
            after.contains("u-turn") || after.contains("u turn") -> G1TurnIcon.U_TURN
            after.contains("roundabout") -> G1TurnIcon.ROUNDABOUT
            after.contains("sharp right") -> G1TurnIcon.SHARP_RIGHT
            after.contains("slight right") || after.contains("keep right") -> G1TurnIcon.SLIGHT_RIGHT
            after.contains("right") -> G1TurnIcon.TURN_RIGHT
            after.contains("sharp left") -> G1TurnIcon.SHARP_LEFT
            after.contains("slight left") || after.contains("keep left") -> G1TurnIcon.SLIGHT_LEFT
            after.contains("left") -> G1TurnIcon.TURN_LEFT
            after.contains("straight") || after.contains("continue") -> G1TurnIcon.STRAIGHT
            else -> null
        }
    }

    private fun turnShortLabel(icon: G1TurnIcon): String = when (icon) {
        G1TurnIcon.STRAIGHT -> "AHEAD"
        G1TurnIcon.SLIGHT_RIGHT -> "BEAR R"
        G1TurnIcon.TURN_RIGHT -> "RIGHT"
        G1TurnIcon.SHARP_RIGHT -> "SHARP R"
        G1TurnIcon.U_TURN -> "U-TURN"
        G1TurnIcon.SHARP_LEFT -> "SHARP L"
        G1TurnIcon.TURN_LEFT -> "LEFT"
        G1TurnIcon.SLIGHT_LEFT -> "BEAR L"
        G1TurnIcon.ROUNDABOUT -> "EXIT"
        G1TurnIcon.ARRIVE -> "ARRIVE"
    }

    private fun turnLongLabel(icon: G1TurnIcon): String = when (icon) {
        G1TurnIcon.STRAIGHT -> "GO STRAIGHT"
        G1TurnIcon.SLIGHT_RIGHT -> "SLIGHT RIGHT"
        G1TurnIcon.TURN_RIGHT -> "TURN RIGHT"
        G1TurnIcon.SHARP_RIGHT -> "SHARP RIGHT"
        G1TurnIcon.U_TURN -> "MAKE U-TURN"
        G1TurnIcon.SHARP_LEFT -> "SHARP LEFT"
        G1TurnIcon.TURN_LEFT -> "TURN LEFT"
        G1TurnIcon.SLIGHT_LEFT -> "SLIGHT LEFT"
        G1TurnIcon.ROUNDABOUT -> "ROUNDABOUT"
        G1TurnIcon.ARRIVE -> "DESTINATION"
    }

    private fun drawTurnArrow(canvas: Canvas, icon: G1TurnIcon, cx: Float, cy: Float) {
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 6.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        when (icon) {
            G1TurnIcon.STRAIGHT -> {
                canvas.drawLine(cx, cy + 24f, cx, cy - 12f, stroke)
                drawArrowHead(canvas, cx, cy - 24f, angleDeg = 0f, fill = fill)
            }
            G1TurnIcon.TURN_RIGHT, G1TurnIcon.SHARP_RIGHT -> {
                val p = Path().apply {
                    moveTo(cx - 12f, cy + 24f)
                    lineTo(cx - 12f, cy - 2f)
                    quadTo(cx - 12f, cy - 10f, cx - 2f, cy - 10f)
                    lineTo(cx + 12f, cy - 10f)
                }
                canvas.drawPath(p, stroke)
                drawArrowHead(canvas, cx + 23f, cy - 10f, angleDeg = 90f, fill = fill)
            }
            G1TurnIcon.TURN_LEFT, G1TurnIcon.SHARP_LEFT -> {
                val p = Path().apply {
                    moveTo(cx + 12f, cy + 24f)
                    lineTo(cx + 12f, cy - 2f)
                    quadTo(cx + 12f, cy - 10f, cx + 2f, cy - 10f)
                    lineTo(cx - 12f, cy - 10f)
                }
                canvas.drawPath(p, stroke)
                drawArrowHead(canvas, cx - 23f, cy - 10f, angleDeg = -90f, fill = fill)
            }
            G1TurnIcon.SLIGHT_RIGHT -> {
                val p = Path().apply {
                    moveTo(cx - 9f, cy + 24f)
                    lineTo(cx - 9f, cy + 4f)
                    lineTo(cx + 10f, cy - 14f)
                }
                canvas.drawPath(p, stroke)
                drawArrowHead(canvas, cx + 18f, cy - 22f, angleDeg = 45f, fill = fill)
            }
            G1TurnIcon.SLIGHT_LEFT -> {
                val p = Path().apply {
                    moveTo(cx + 9f, cy + 24f)
                    lineTo(cx + 9f, cy + 4f)
                    lineTo(cx - 10f, cy - 14f)
                }
                canvas.drawPath(p, stroke)
                drawArrowHead(canvas, cx - 18f, cy - 22f, angleDeg = -45f, fill = fill)
            }
            G1TurnIcon.U_TURN -> {
                val p = Path().apply {
                    moveTo(cx + 12f, cy + 24f)
                    lineTo(cx + 12f, cy - 6f)
                    arcTo(RectF(cx - 12f, cy - 22f, cx + 12f, cy + 2f), 0f, -180f, false)
                    lineTo(cx - 12f, cy + 10f)
                }
                canvas.drawPath(p, stroke)
                drawArrowHead(canvas, cx - 12f, cy + 21f, angleDeg = 180f, fill = fill)
            }
            G1TurnIcon.ROUNDABOUT -> {
                canvas.drawCircle(cx, cy - 4f, 13f, stroke)
                canvas.drawLine(cx, cy + 24f, cx, cy + 9f, stroke)
                canvas.drawLine(cx + 9f, cy - 12f, cx + 18f, cy - 20f, stroke)
                drawArrowHead(canvas, cx + 22f, cy - 24f, angleDeg = 45f, fill = fill)
            }
            G1TurnIcon.ARRIVE -> {
                canvas.drawLine(cx - 12f, cy + 24f, cx - 12f, cy - 20f, stroke)
                val flag = Path().apply {
                    moveTo(cx - 10f, cy - 20f)
                    lineTo(cx + 20f, cy - 9f)
                    lineTo(cx - 10f, cy + 2f)
                    close()
                }
                canvas.drawPath(flag, fill)
            }
        }
    }

    private fun drawArrowHead(canvas: Canvas, tipX: Float, tipY: Float, angleDeg: Float, fill: Paint) {
        canvas.save()
        canvas.rotate(angleDeg, tipX, tipY)
        val head = Path().apply {
            moveTo(tipX, tipY)
            lineTo(tipX - 11f, tipY + 15f)
            lineTo(tipX + 11f, tipY + 15f)
            close()
        }
        canvas.drawPath(head, fill)
        canvas.restore()
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }

    private fun unitShort(unit: G1DistanceUnit): String = when (unit) {
        G1DistanceUnit.METERS -> "m"
        G1DistanceUnit.KILOMETERS -> "km"
        G1DistanceUnit.FEET -> "ft"
        G1DistanceUnit.MILES -> "mi"
    }
}

package com.jstar.g1companion.ui2.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.jstar.g1companion.R
import com.jstar.g1companion.ui2.theme.G1Colors
import kotlin.math.cos
import kotlin.math.sin

/**
 * The reference HeadUp dial: their arc artwork (ticks 0-60 degrees and the dashed horizontal
 * baseline), the head profile and the "HeadUp Display" leader, with a live shaded wedge and a
 * draggable handle showing the exact angle.
 *
 * Dragging anywhere on the illustration sets the angle directly against the printed ticks, which is
 * the interaction the original app uses.
 */
@Composable
fun G1HeadUpDial(
    angle: Int,
    enabled: Boolean,
    onAngleChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.aspectRatio(1083f / 1008f)) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val textMeasurer = rememberTextMeasurer()

        Image(
            painter = painterResource(R.drawable.headup_arc),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds
        )
        Image(
            painter = painterResource(R.drawable.headup_head),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds
        )
        Image(
            painter = painterResource(R.drawable.headup_leader),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(enabled, width, height) {
                    if (!enabled) return@pointerInput
                    detectDragGestures(
                        onDragStart = { offset ->
                            onAngleChange(
                                HeadUpDialGeometry.angleFor(offset.x, offset.y, width, height)
                            )
                        }
                    ) { change, _ ->
                        onAngleChange(
                            HeadUpDialGeometry.angleFor(change.position.x, change.position.y, width, height)
                        )
                        change.consume()
                    }
                }
        ) {
            val cx = HeadUpDialGeometry.CENTER_X * size.width
            val cy = HeadUpDialGeometry.CENTER_Y * size.height
            val radius = HeadUpDialGeometry.RADIUS * size.width
            val clamped = HeadUpDialGeometry.clamp(angle)

            // Shaded wedge: the available range, exactly like the reference's filled sector.
            val wedge = Path().apply {
                moveTo(cx, cy)
                val maxRad = Math.toRadians(HeadUpDialGeometry.MAX_ANGLE.toDouble())
                lineTo(
                    cx + radius * cos(maxRad).toFloat(),
                    cy - radius * sin(maxRad).toFloat()
                )
                arcTo(
                    rect = androidx.compose.ui.geometry.Rect(
                        offset = Offset(cx - radius, cy - radius),
                        size = Size(radius * 2f, radius * 2f)
                    ),
                    startAngleDegrees = -HeadUpDialGeometry.MAX_ANGLE.toFloat(),
                    sweepAngleDegrees = HeadUpDialGeometry.MAX_ANGLE.toFloat(),
                    forceMoveTo = false
                )
                close()
            }
            drawPath(wedge, color = Color.White.copy(alpha = 0.10f))

            // Wedge outline along the 60 degree edge, like the reference illustration.
            val maxRad = Math.toRadians(HeadUpDialGeometry.MAX_ANGLE.toDouble())
            drawLine(
                color = G1Colors.TextSecondary,
                start = Offset(cx, cy),
                end = Offset(
                    cx + radius * cos(maxRad).toFloat(),
                    cy - radius * sin(maxRad).toFloat()
                ),
                strokeWidth = 1.5f
            )

            // "HeadUp Display" label beside its leader line.
            drawText(
                textMeasurer = textMeasurer,
                text = "HeadUp Display",
                topLeft = Offset(size.width * 0.072f, size.height * 0.205f),
                style = TextStyle(
                    color = G1Colors.TextSecondary,
                    fontSize = (size.width / 1083f * 26f / density).sp
                )
            )

            // Handle position on the arc for the current angle.
            val radians = Math.toRadians(clamped.toDouble())
            val hx = cx + radius * cos(radians).toFloat()
            val hy = cy - radius * sin(radians).toFloat()

            // Handle: small rounded pill with up/down arrows, upright like the reference.
            val handleWidth = size.width * 0.028f
            val handleHeight = size.height * 0.058f
            drawRoundRect(
                color = G1Colors.SurfaceAlt,
                topLeft = Offset(hx - handleWidth / 2f, hy - handleHeight / 2f),
                size = Size(handleWidth, handleHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(handleWidth / 2f)
            )
            drawRoundRect(
                color = G1Colors.TextPrimary,
                topLeft = Offset(hx - handleWidth / 2f, hy - handleHeight / 2f),
                size = Size(handleWidth, handleHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(handleWidth / 2f),
                style = Stroke(width = 1.5f)
            )
            // Arrow triangles
            val arrow = handleWidth * 0.22f
            drawPath(
                Path().apply {
                    moveTo(hx - arrow, hy - arrow * 0.6f)
                    lineTo(hx + arrow, hy - arrow * 0.6f)
                    lineTo(hx, hy - arrow * 1.9f)
                    close()
                },
                color = G1Colors.TextPrimary
            )
            drawPath(
                Path().apply {
                    moveTo(hx - arrow, hy + arrow * 0.6f)
                    lineTo(hx + arrow, hy + arrow * 0.6f)
                    lineTo(hx, hy + arrow * 1.9f)
                    close()
                },
                color = G1Colors.TextPrimary
            )

            // Degree readout to the right of the handle.
            drawText(
                textMeasurer = textMeasurer,
                text = "$clamped\u00B0",
                topLeft = Offset(hx + handleWidth, hy - handleHeight * 0.85f),
                style = TextStyle(
                    color = G1Colors.TextPrimary,
                    fontSize = (size.width / 1083f * 62f / density).sp
                )
            )
        }
    }
}

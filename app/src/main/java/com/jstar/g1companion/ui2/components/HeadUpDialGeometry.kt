package com.jstar.g1companion.ui2.components

/**
 * Geometry of the reference HeadUp dial, expressed against the 1083 x 1008 artwork so the drawn
 * wedge and handle always line up with the recovered arc image.
 */
object HeadUpDialGeometry {
    /** Arc centre (the eye) in normalised artwork coordinates. */
    const val CENTER_X = 0.148f
    const val CENTER_Y = 0.789f

    /** Arc radius relative to the artwork width. */
    const val RADIUS = 0.688f

    const val MIN_ANGLE = 0
    const val MAX_ANGLE = 60

    fun clamp(angle: Int): Int = angle.coerceIn(MIN_ANGLE, MAX_ANGLE)

    /** Screen point on the arc for [angleDeg], in pixels. */
    fun pointFor(angleDeg: Int, widthPx: Float, heightPx: Float): Pair<Float, Float> {
        val cx = CENTER_X * widthPx
        val cy = CENTER_Y * heightPx
        val r = RADIUS * widthPx
        val radians = Math.toRadians(clamp(angleDeg).toDouble())
        val x = (cx + r * Math.cos(radians)).toFloat()
        val y = (cy - r * Math.sin(radians)).toFloat()
        return x to y
    }

    /** Inverse mapping used while dragging: angle under the finger, clamped to the dial range. */
    fun angleFor(xPx: Float, yPx: Float, widthPx: Float, heightPx: Float): Int {
        val cx = CENTER_X * widthPx
        val cy = CENTER_Y * heightPx
        val dx = xPx - cx
        val dy = cy - yPx
        val degrees = Math.round(Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble()))).toInt()
        return clamp(degrees)
    }
}

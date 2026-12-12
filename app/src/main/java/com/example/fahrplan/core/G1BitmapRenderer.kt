package com.example.fahrplan.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Renderer for Even Realities G1 bitmap display.
 *
 * Produces:
 *   - 576 x 136
 *   - 1-bit monochrome
 *   - Windows BMP
 *   - black/off background
 *   - white/on foreground
 *
 * The generated BMP is then passed to G1.displayBitmap().
 */
object G1BitmapRenderer {

    const val G1_WIDTH = 576
    const val G1_HEIGHT = 136

    private const val BITS_PER_PIXEL = 1

    /**
     * Render text into a G1-compatible 1-bit BMP.
     *
     * Start with normal ASCII:
     *
     *     createTextBmp("HELLO G1")
     *
     * Once bitmap transfer is confirmed, try:
     *
     *     createTextBmp("สวัสดีครับ")
     */
    fun createTextBmp(
        text: String,
        textSize: Float = 26f
    ): ByteArray {

        val bitmap = Bitmap.createBitmap(
            G1_WIDTH,
            G1_HEIGHT,
            Bitmap.Config.ARGB_8888
        )

        try {
            val canvas = Canvas(bitmap)

            // Background = OFF.
            canvas.drawColor(Color.BLACK)

            // Use TextPaint instead of Paint for StaticLayout support
            val paint = TextPaint(
                Paint.ANTI_ALIAS_FLAG
            ).apply {

                color = Color.WHITE

                this.textSize = textSize

                typeface = Typeface.create(
                    Typeface.DEFAULT,
                    Typeface.NORMAL
                )

                // These help make the rendered bitmap deterministic.
                isSubpixelText = false
                isLinearText = false

                // We threshold the result later, so don't rely
                // on the alpha channel for transparency.
                alpha = 255
            }

            drawCenteredText(
                canvas = canvas,
                paint = paint,
                text = text
            )

            return bitmapTo1BitBmp(bitmap)

        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Draw one or more lines centered in the display using StaticLayout.
     * StaticLayout is required for complex scripts like Thai so that
     * vowels and tone marks stack properly above and below consonants.
     */
    private fun drawCenteredText(
        canvas: Canvas,
        paint: TextPaint,
        text: String
    ) {
        if (text.isEmpty()) {
            return
        }

        // StaticLayout handles paragraph wrapping, complex text shaping (Thai/Arabic),
        // and horizontal alignment natively.
        val staticLayout = StaticLayout.Builder.obtain(
            text, 0, text.length, paint, G1_WIDTH
        )
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 1f)
            .setIncludePad(true)
            .build()

        // Calculate vertical centering
        val totalHeight = staticLayout.height
        val yPos = (G1_HEIGHT - totalHeight) / 2f

        canvas.save()
        // Translate the canvas to the vertically centered position
        canvas.translate(0f, yPos)
        // Draw the fully shaped and aligned text block
        staticLayout.draw(canvas)
        canvas.restore()
    }

    /**
     * Converts an Android ARGB bitmap to a real 1-bit Windows BMP.
     *
     * BMP format:
     *
     *  BITMAPFILEHEADER       14 bytes
     *  BITMAPINFOHEADER       40 bytes
     *  palette                  8 bytes
     *  pixel data
     *
     * The resulting bitmap is:
     *
     *   576 x 136
     *   1 bit/pixel
     *   BI_RGB
     *   bottom-up rows
     *
     * Pixel mapping inverted for G1 hardware:
     *
     *   1 = black/off (Background)
     *   0 = white/on  (Text)
     */
    private fun bitmapTo1BitBmp(
        bitmap: Bitmap
    ): ByteArray {

        require(bitmap.width == G1_WIDTH) {
            "Invalid bitmap width: ${bitmap.width}"
        }

        require(bitmap.height == G1_HEIGHT) {
            "Invalid bitmap height: ${bitmap.height}"
        }

        val width = bitmap.width
        val height = bitmap.height

        // BMP scanlines must be padded to a 4-byte boundary.
        val rowBytes =
            ((width * BITS_PER_PIXEL + 31) / 32) * 4

        val pixelDataSize =
            rowBytes * height

        val fileHeaderSize = 14
        val infoHeaderSize = 40
        val paletteSize = 8

        val pixelOffset =
            fileHeaderSize +
                    infoHeaderSize +
                    paletteSize

        val fileSize =
            pixelOffset +
                    pixelDataSize

        val buffer = ByteBuffer
            .allocate(fileSize)
            .order(ByteOrder.LITTLE_ENDIAN)

        // =================================================================
        // BITMAPFILEHEADER
        // =================================================================

        // "BM"
        buffer.put(0x42.toByte())
        buffer.put(0x4D.toByte())

        // File size
        buffer.putInt(fileSize)

        // Reserved
        buffer.putShort(0)
        buffer.putShort(0)

        // Pixel data offset
        buffer.putInt(pixelOffset)

        // =================================================================
        // BITMAPINFOHEADER
        // =================================================================

        // Header size
        buffer.putInt(infoHeaderSize)

        // Width
        buffer.putInt(width)

        // Height
        // Positive = bottom-up BMP.
        buffer.putInt(height)

        // Planes
        buffer.putShort(1)

        // Bits per pixel
        buffer.putShort(BITS_PER_PIXEL.toShort())

        // Compression = BI_RGB
        buffer.putInt(0)

        // Image size
        buffer.putInt(pixelDataSize)

        // Horizontal resolution
        buffer.putInt(0)

        // Vertical resolution
        buffer.putInt(0)

        // Number of palette colours
        buffer.putInt(2)

        // Important colours
        buffer.putInt(0)

        // =================================================================
        // PALETTE
        // =================================================================
        //
        // Because the G1 hardware treats bit '0' as ON and bit '1' as OFF,
        // we swap the palette here. This ensures that if you view the generated
        // .bmp file on a computer, it still renders correctly.
        //
        // BMP palette order is B,G,R,0.

        // Index 0: WHITE (Mapped to bit = 0, meaning LED ON)
        buffer.put(0xFF.toByte())
        buffer.put(0xFF.toByte())
        buffer.put(0xFF.toByte())
        buffer.put(0x00)

        // Index 1: BLACK (Mapped to bit = 1, meaning LED OFF)
        buffer.put(0x00)
        buffer.put(0x00)
        buffer.put(0x00)
        buffer.put(0x00)

        // =================================================================
        // PIXELS
        // =================================================================

        val row = ByteArray(rowBytes)

        // BMP stores rows bottom-to-top.
        for (y in height - 1 downTo 0) {

            // IMPORTANT FOR G1 HARDWARE:
            //
            // We fill the row with 1s (0xFF). Since the glasses treat 1 as OFF,
            // this makes the default background dark/transparent.
            row.fill(0xFF.toByte())

            for (x in 0 until width) {

                val pixel = bitmap.getPixel(x, y)
                val alpha = Color.alpha(pixel)

                // Treat transparent pixels as OFF (leave bit as 1)
                if (alpha < 128) {
                    continue
                }

                val red = Color.red(pixel)
                val green = Color.green(pixel)
                val blue = Color.blue(pixel)

                // Convert to luminance.
                val luminance =
                    0.299f * red +
                            0.587f * green +
                            0.114f * blue

                // Anything bright enough becomes ON (which means we set the bit to 0 for the G1).
                if (luminance >= 128f) {

                    val byteIndex = x shr 3
                    val bitIndex = 7 - (x and 7)

                    // Clear the specific bit to 0 using an inverted mask (e.g. 11110111)
                    row[byteIndex] = (row[byteIndex].toInt() and (1 shl bitIndex).inv()).toByte()
                }
            }

            buffer.put(row)
        }

        val result = buffer.array()

        // Sanity checks.
        check(result.size == fileSize) {
            "Generated BMP size mismatch"
        }

        check(result[0] == 0x42.toByte()) {
            "BMP signature missing"
        }

        check(result[1] == 0x4D.toByte()) {
            "BMP signature missing"
        }

        return result
    }

    /**
     * Own dashboard render: clock/date on the left, the selected widget on the right (map bitmap or
     * wrapped text), converted to the 576x136 1-bit BMP the lens accepts.
     */
    fun createDashboardBmp(
        timeText: String,
        dateText: String,
        statusText: String,
        panelTitle: String,
        panelBody: String,
        panelMap: Bitmap?
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(G1_WIDTH, G1_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            isSubpixelText = false
        }

        paint.textSize = 46f
        canvas.drawText(timeText, 12f, 58f, paint)
        paint.textSize = 18f
        canvas.drawText(dateText, 12f, 86f, paint)
        paint.textSize = 15f
        canvas.drawText(statusText, 12f, 112f, paint)

        val dividerX = 240f
        paint.strokeWidth = 1f
        canvas.drawLine(dividerX, 8f, dividerX, (G1_HEIGHT - 8).toFloat(), paint)

        val panelLeft = dividerX + 10f
        val panelWidth = (G1_WIDTH - panelLeft - 8f).toInt()
        val panelHeight = G1_HEIGHT - 16

        if (panelMap != null) {
            val scaled = Bitmap.createScaledBitmap(panelMap, panelWidth, panelHeight, true)
            canvas.drawBitmap(scaled, panelLeft, 8f, null)
        } else {
            paint.textSize = 18f
            canvas.drawText(panelTitle, panelLeft, 26f, paint)
            paint.textSize = 19f
            var y = 52f
            for (line in wrapText(panelBody, 26)) {
                if (y > G1_HEIGHT - 8) break
                canvas.drawText(line, panelLeft, y, paint)
                y += 22f
            }
        }

        return bitmapTo1BitBmp(bitmap)
    }

    private fun wrapText(text: String, maxChars: Int): List<String> {
        val words = text.split(' ')
        val lines = mutableListOf<String>()
        var current = StringBuilder()
        for (word in words) {
            if (current.length + word.length + 1 > maxChars) {
                if (current.isNotEmpty()) {
                    lines += current.toString()
                    current = StringBuilder()
                }
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(word)
        }
        if (current.isNotEmpty()) lines += current.toString()
        return lines
    }

}
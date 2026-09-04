package com.g1.companion.v2.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextPaint

object G1BitmapRenderer {

    fun renderTextTo1BitBmp(
        text: String,
        width: Int = 576,
        height: Int = 136,
        textSizeSp: Float = 28f
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)

        val paint = TextPaint().apply {
            color = Color.WHITE
            textSize = textSizeSp * 2
            isAntiAlias = true
        }

        val words = text.split(" ")
        var y = 40f
        var line = ""

        for (word in words) {
            val testLine = if (line.isEmpty()) word else "$line $word"
            val textWidth = paint.measureText(testLine)
            if (textWidth > width - 20) {
                canvas.drawText(line, 10f, y, paint)
                line = word
                y += 45f
                if (y > height - 10) break
            } else {
                line = testLine
            }
        }
        if (line.isNotEmpty() && y <= height) {
            canvas.drawText(line, 10f, y, paint)
        }

        return bitmap
    }
}

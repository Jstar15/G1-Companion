package com.jstar.g1companion.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperLogMelTest {
    @Test fun filterbankShapeAndNormalisation() {
        val f = WhisperLogMel.filters
        assertEquals(80, f.size)
        assertEquals(201, f[0].size)
        // Every mel bin has some weight and no negative weights.
        f.forEach { row -> assertTrue(row.any { it > 0f }); assertTrue(row.all { it >= 0f }) }
    }

    @Test fun outputIsNormalisedAndFullLength() {
        val samples = FloatArray(32_000) { (0.3 * Math.sin(2 * Math.PI * 220 * it / 16000.0)).toFloat() }
        val mel = WhisperLogMel.compute(samples)
        assertEquals(80 * 3000, mel.size)
        val max = mel.max()
        val min = mel.min()
        assertTrue(max - min <= 2.0001f) // (x+4)/4 over an 8-unit dynamic range
        // Padded tail sits at the floor.
        assertEquals(min, mel[2999], 1e-5f)
    }

    // Golden values from the Python reference (matches faster-whisper's feature extractor to 1e-7).
    @Test fun matchesPythonReference() {
        val x = FloatArray(32_000) {
            val t = it / 16000.0
            (0.3 * Math.sin(2 * Math.PI * 220 * t) + 0.2 * Math.sin(2 * Math.PI * 1000 * t)).toFloat()
        }
        val mel = WhisperLogMel.compute(x)
        assertEquals(-0.69814f, mel.min(), 2e-3f)
        assertEquals(1.30186f, mel.max(), 2e-3f)
        assertEquals(-0.67576f, mel.average().toFloat(), 2e-3f)
        val frame100 = floatArrayOf(0.03532f, 0.26161f, 0.50807f, 0.92273f, 1.26203f, 1.30185f)
        frame100.forEachIndexed { m, v -> assertEquals("mel bin $m", v, mel[m * 3000 + 100], 5e-3f) }
        assertEquals(0.0019908f, WhisperLogMel.filters[1][1], 1e-4f)
        assertEquals(0.0228718f, WhisperLogMel.filters[1][2], 1e-4f)
    }
}

package com.jstar.g1companion.utils

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [WavUtils.writeWavHeader] used to read the whole PCM file into memory before writing the WAV.
 * It now streams in 64 KB chunks, so the header must still describe the exact payload length.
 */
class WavUtilsStreamingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun writePcm(bytes: ByteArray): File {
        val file = tempFolder.newFile("note.pcm")
        file.writeBytes(bytes)
        return file
    }

    private fun leInt(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int

    @Test
    fun `header describes the full payload across many chunks`() {
        // 200 KB forces three 64 KB read chunks.
        val payload = ByteArray(200_000) { (it % 251).toByte() }
        val pcm = writePcm(payload)
        val wav = tempFolder.newFile("note.wav")

        WavUtils.writeWavHeader(pcm, wav, sampleRate = 16000, channels = 1)

        val bytes = wav.readBytes()
        assertEquals(44 + payload.size, bytes.size)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
        assertEquals(payload.size + 36, leInt(bytes, 4))
        assertEquals("data", String(bytes, 36, 4, Charsets.US_ASCII))
        assertEquals(payload.size, leInt(bytes, 40))
        assertEquals(16000, leInt(bytes, 24))
        assertEquals(1, bytes[22].toInt())
        assertEquals(16, bytes[34].toInt())
        assertArrayEquals(payload, bytes.copyOfRange(44, bytes.size))
    }

    @Test
    fun `empty pcm still produces a valid 44 byte header`() {
        val pcm = writePcm(ByteArray(0))
        val wav = tempFolder.newFile("empty.wav")

        WavUtils.writeWavHeader(pcm, wav)

        val bytes = wav.readBytes()
        assertEquals(44, bytes.size)
        assertEquals(0, leInt(bytes, 40))
        assertTrue(String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF")
    }
}

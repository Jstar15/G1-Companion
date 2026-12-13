package com.jstar.g1companion.note

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Round 2 / R2.9: the note list must get a WAV's duration from its header without loading the PCM.
 * The old path read the entire file (twice) for every row.
 */
class WavPcmDurationTest {

    private val tempFiles = mutableListOf<File>()

    @After
    fun cleanUp() {
        tempFiles.forEach { runCatching { it.delete() } }
        tempFiles.clear()
    }

    /** Builds a PCM16 WAV: 44-byte header + payload, matching what the note recorder writes. */
    private fun wav(
        sampleRate: Int,
        channels: Int,
        bits: Short,
        payloadBytes: Int,
        extraChunkBeforeData: Boolean = false
    ): File {
        val fmt = ByteArray(24).apply {
            putAscii(0, "fmt ")
            putIntLe(4, 16)
            putShortLe(8, 1) // PCM
            putShortLe(10, channels.toShort())
            putIntLe(12, sampleRate)
            putIntLe(16, sampleRate * channels * (bits / 8))
            putShortLe(20, (channels * (bits / 8)).toShort())
            putShortLe(22, bits)
        }
        val extra = if (extraChunkBeforeData) {
            ByteArray(12).apply {
                putAscii(0, "LIST")
                putIntLe(4, 4)
                putAscii(8, "INFO")
            }
        } else {
            ByteArray(0)
        }
        val dataHeader = ByteArray(8).apply {
            putAscii(0, "data")
            putIntLe(4, payloadBytes)
        }
        val payload = ByteArray(payloadBytes)
        val riffSize = 4 + fmt.size + extra.size + dataHeader.size + payload.size
        val header = ByteArray(12).apply {
            putAscii(0, "RIFF")
            putIntLe(4, riffSize)
            putAscii(8, "WAVE")
        }
        val file = File.createTempFile("wavpcm-duration-", ".wav")
        file.writeBytes(header + fmt + extra + dataHeader + payload)
        tempFiles.add(file)
        return file
    }

    private fun ByteArray.putAscii(offset: Int, value: String) {
        value.toByteArray(Charsets.US_ASCII).copyInto(this, offset)
    }

    private fun ByteArray.putIntLe(offset: Int, value: Int) {
        ByteBuffer.wrap(this, offset, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
    }

    private fun ByteArray.putShortLe(offset: Int, value: Short) {
        ByteBuffer.wrap(this, offset, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(value)
    }

    @Test
    fun `reads duration from a 48 kHz mono note without touching the payload`() {
        // 48 kHz * 2 bytes = 96 000 B/s, so 480 000 bytes = 5 000 ms.
        val file = wav(sampleRate = 48_000, channels = 1, bits = 16, payloadBytes = 480_000)
        assertEquals(5_000, WavPcm.readDurationMs(file))
    }

    @Test
    fun `skips unknown chunks before the data chunk`() {
        val file = wav(
            sampleRate = 16_000,
            channels = 1,
            bits = 16,
            payloadBytes = 32_000, // 1 s at 16 kHz mono 16-bit
            extraChunkBeforeData = true
        )
        assertEquals(1_000, WavPcm.readDurationMs(file))
    }

    @Test
    fun `handles stereo`() {
        val file = wav(sampleRate = 48_000, channels = 2, bits = 16, payloadBytes = 192_000)
        assertEquals(1_000, WavPcm.readDurationMs(file))
    }

    @Test
    fun `returns zero for a missing file`() {
        assertEquals(0, WavPcm.readDurationMs(File("does-not-exist-42.wav")))
    }

    @Test
    fun `returns zero for a non-wav file`() {
        val file = File.createTempFile("not-a-wav-", ".bin")
        file.writeBytes(ByteArray(128) { 7 })
        tempFiles.add(file)
        assertEquals(0, WavPcm.readDurationMs(file))
    }

    @Test
    fun `returns zero for a truncated header`() {
        val file = File.createTempFile("truncated-", ".wav")
        file.writeBytes(ByteArray(20))
        tempFiles.add(file)
        assertEquals(0, WavPcm.readDurationMs(file))
    }

    @Test
    fun `returns zero for non 16-bit audio`() {
        val file = wav(sampleRate = 48_000, channels = 1, bits = 8, payloadBytes = 48_000)
        assertEquals(0, WavPcm.readDurationMs(file))
    }

    @Test
    fun `duration matches readPcm16Mono for the same file`() {
        val file = wav(sampleRate = 44_100, channels = 1, bits = 16, payloadBytes = 44_100 * 2)
        val (pcm, rate) = WavPcm.readPcm16Mono(file)!!
        val expected = (pcm.size.toLong() * 1000L / (rate.toLong() * 2L)).toInt()
        assertEquals(expected, WavPcm.readDurationMs(file))
    }
}

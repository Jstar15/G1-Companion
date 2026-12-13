package com.jstar.g1companion.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The mix bus sums the G1 BLE mic into the phone/BT primary stream.
 *
 * Every assertion here is a regression: the previous implementation could drive its internal ring
 * size negative from a single odd byte, which silently muted the secondary mic for the rest of the
 * session.
 */
class PcmMixBusTest {

    private fun pcm16(vararg samples: Short): ByteArray {
        val out = ByteArray(samples.size * 2)
        samples.forEachIndexed { index, sample ->
            out[index * 2] = (sample.toInt() and 0xFF).toByte()
            out[index * 2 + 1] = ((sample.toInt() ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun samples(bytes: ByteArray): List<Short> =
        (0 until bytes.size - 1 step 2).map { index ->
            (((bytes[index + 1].toInt() and 0xFF) shl 8) or (bytes[index].toInt() and 0xFF)).toShort()
        }

    @Test
    fun `with no secondary audio the primary passes through unchanged`() {
        val bus = PcmMixBus()
        val primary = pcm16(1000, -1000, 500)
        assertArrayEquals(primary, bus.mix(primary))
    }

    @Test
    fun `secondary audio is summed into the primary`() {
        val bus = PcmMixBus(secondaryGain = 1.0f)
        bus.addSecondary(pcm16(100, 200))
        val mixed = bus.mix(pcm16(10, 20))
        assertEquals(listOf<Short>(110, 220), samples(mixed))
    }

    @Test
    fun `secondary gain is applied`() {
        val bus = PcmMixBus(secondaryGain = 0.5f)
        bus.addSecondary(pcm16(1000))
        val mixed = bus.mix(pcm16(0))
        assertEquals(500, samples(mixed)[0].toInt())
    }

    @Test
    fun `mixed samples saturate instead of wrapping`() {
        val bus = PcmMixBus(secondaryGain = 1.0f)
        bus.addSecondary(pcm16(Short.MAX_VALUE))
        val mixed = bus.mix(pcm16(Short.MAX_VALUE))
        assertEquals(Short.MAX_VALUE.toInt(), samples(mixed)[0].toInt())
    }

    @Test
    fun `a trailing odd secondary byte is trimmed and cannot poison the ring`() {
        val bus = PcmMixBus(secondaryGain = 1.0f)
        // One complete sample (1000) followed by a stray half sample.
        bus.addSecondary(byteArrayOf(0xE8.toByte(), 0x03, 0x7F))

        val first = bus.mix(pcm16(0))
        assertEquals(1000, samples(first)[0].toInt())

        // The ring must now be empty. Before the fix the size went negative here, so the stream
        // either skipped samples or read stale bytes as audio.
        assertEquals(0, samples(bus.mix(pcm16(0)))[0].toInt())
    }

    @Test
    fun `an odd sized primary keeps both streams sample aligned`() {
        val bus = PcmMixBus(secondaryGain = 1.0f)
        bus.addSecondary(pcm16(1000, 2000))

        // 3-byte primary = one whole sample plus a stray trailing byte.
        val oddPrimary = byteArrayOf(0, 0, 0x7F)
        val first = bus.mix(oddPrimary)
        assertEquals(1, samples(first).size)
        assertEquals(1000, samples(first)[0].toInt())

        // The second sample must still line up.
        assertEquals(2000, samples(bus.mix(pcm16(0)))[0].toInt())
    }

    @Test
    fun `primary audio is still emitted when the secondary runs dry`() {
        val bus = PcmMixBus(secondaryGain = 1.0f)
        bus.addSecondary(pcm16(100))
        val mixed = bus.mix(pcm16(0, 5000))
        assertEquals(listOf<Short>(100, 5000), samples(mixed))
    }

    @Test
    fun `reset drops buffered secondary audio`() {
        val bus = PcmMixBus(secondaryGain = 1.0f)
        bus.addSecondary(pcm16(1000))
        bus.reset()
        assertEquals(0, samples(bus.mix(pcm16(0)))[0].toInt())
    }

    @Test
    fun `a single byte primary is returned untouched`() {
        val bus = PcmMixBus()
        val single = byteArrayOf(0x42)
        assertArrayEquals(single, bus.mix(single))
    }
}

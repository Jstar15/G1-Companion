package com.g1.companion.v2.cpp

object Cpp {

    init {
        runCatching {
            System.loadLibrary("lc3")
        }
    }

    @JvmStatic
    external fun createLC3Decoder(sampleRate: Int): Long

    @JvmStatic
    external fun destroyLC3Decoder(state: Long)

    @JvmStatic
    external fun decodeLC3(state: Long, lc3Data: ByteArray?, sampleRate: Int): ByteArray?

    @JvmStatic
    external fun concealLC3(state: Long, numFrames: Int, sampleRate: Int): ByteArray

    @JvmStatic
    external fun rnNoise(st: Long, input: FloatArray): FloatArray

    @JvmStatic
    external fun createRNNoiseState(): Long

    @JvmStatic
    external fun destroyRNNoiseState(st: Long)
}

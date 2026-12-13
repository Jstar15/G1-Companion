package com.jstar.g1companion.cpp

object Cpp {

    init {
        System.loadLibrary("lc3")
    }

    @JvmStatic
    external fun createLC3Decoder(sampleRate: Int): Long

    @JvmStatic
    external fun destroyLC3Decoder(state: Long)

    @JvmStatic
    external fun decodeLC3(state: Long, lc3Data: ByteArray?, sampleRate: Int): ByteArray?

    // NEW: Method to trigger PLC for missing frames
    @JvmStatic
    external fun concealLC3(state: Long, numFrames: Int, sampleRate: Int): ByteArray

    @JvmStatic
    external fun rnNoise(st: Long, input: FloatArray): FloatArray

    @JvmStatic
    external fun createRNNoiseState(): Long

    @JvmStatic
    external fun destroyRNNoiseState(st: Long)
}
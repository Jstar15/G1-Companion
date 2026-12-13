package com.jstar.g1companion.cpp

/**
 * LC3 codec bridge for the G1 glasses' BLE microphone.
 *
 * RNNoise used to live here as well; it now belongs to `com.github.Jstar15:adaptive-speech-dsp`
 * (`libdsp_rnnoise.so`), so this class is only the glasses codec plus SentencePiece's sibling JNI.
 */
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
}

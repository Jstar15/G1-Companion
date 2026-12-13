#include <jni.h>
#include <string>
#include <cstdlib>
#include <cstdio>
#include <sys/types.h>
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>
#include "include/lc3.h"
#include "include/rnnoise.h"
#include <android/log.h>
#include <cstring>
#include <cerrno>
#include <climits>
#include <cstddef>
#include <cstdint>

namespace {

constexpr int kDtUs = 10000;           // 10 ms LC3 frames
constexpr int kSourceHz = 16000;       // G1 always captures at 16 kHz
constexpr int kCompressedFrameBytes = 20; // LC3 payload size from the G1

/**
 * The decoder memory returned by `lc3_setup_decoder()` lives inside the block we allocated, so it
 * cannot be freed on its own. Keeping the PCM rate next to it lets every decode validate that the
 * caller's buffer expectation matches the rate the decoder was actually configured for.
 */
struct Lc3DecoderHandle {
    lc3_decoder_t decoder;
    void* mem;
    int srPcmHz;
};

jbyteArray emptyBytes(JNIEnv* env, const char* where) {
    jbyteArray empty = env->NewByteArray(0);
    if (empty == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "NewByteArray(0) failed in %s", where);
    }
    return empty;
}

/** Frame size in PCM samples, or 0 when the rate is unsupported (lc3_frame_samples returns < 0). */
size_t frameSamplesOrZero(int srHz, const char* where) {
    if (srHz <= 0) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "%s: invalid PCM rate %d", where, srHz);
        return 0;
    }
    const int samples = lc3_frame_samples(kDtUs, srHz);
    if (samples <= 0) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3",
                            "%s: lc3_frame_samples(%d, %d) = %d", where, kDtUs, srHz, samples);
        return 0;
    }
    return static_cast<size_t>(samples);
}

Lc3DecoderHandle* asHandle(jlong state) {
    return reinterpret_cast<Lc3DecoderHandle*>(state);
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_jstar_g1companion_cpp_Cpp_createLC3Decoder(JNIEnv *env, jclass clazz, jint sampleRate) {
    if (frameSamplesOrZero(sampleRate, "createLC3Decoder") == 0) {
        return 0;
    }

    const unsigned decodeSize = lc3_decoder_size(kDtUs, sampleRate);
    if (decodeSize == 0) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "Invalid decoder size");
        return 0;
    }

    auto* handle = static_cast<Lc3DecoderHandle*>(malloc(sizeof(Lc3DecoderHandle)));
    if (handle == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "Failed to allocate handles");
        return 0;
    }

    void* decMem = malloc(decodeSize);
    if (decMem == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "Failed to allocate decoder");
        free(handle);
        return 0;
    }

    lc3_decoder_t decoder = lc3_setup_decoder(kDtUs, kSourceHz, sampleRate, decMem);
    if (decoder == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "Failed to setup decoder");
        free(decMem);
        free(handle);
        return 0;
    }

    handle->decoder = decoder;
    handle->mem = decMem;
    handle->srPcmHz = sampleRate;
    return (jlong)handle;
}

extern "C" JNIEXPORT void JNICALL
Java_com_jstar_g1companion_cpp_Cpp_destroyLC3Decoder(JNIEnv *env, jclass clazz, jlong state) {
    Lc3DecoderHandle* handle = asHandle(state);
    if (handle != nullptr) {
        free(handle->mem);
        free(handle);
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_jstar_g1companion_cpp_Cpp_decodeLC3(JNIEnv *env, jclass instance, jlong state, jbyteArray lc3Data, jint sampleRate) {
    if (state == 0 || lc3Data == nullptr) {
        return emptyBytes(env, "decodeLC3");
    }

    Lc3DecoderHandle* handle = asHandle(state);
    if (handle == nullptr || handle->decoder == nullptr) {
        return emptyBytes(env, "decodeLC3");
    }

    // A decoder built for one PCM rate writes that rate's frame size. Decoding into a buffer sized
    // for a different rate is a heap overflow, so refuse instead of trusting the caller.
    if (sampleRate != handle->srPcmHz) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3",
                            "decodeLC3: rate %d does not match decoder rate %d",
                            sampleRate, handle->srPcmHz);
        return emptyBytes(env, "decodeLC3");
    }

    const size_t bytesPerFrame = frameSamplesOrZero(handle->srPcmHz, "decodeLC3") * 2;
    if (bytesPerFrame == 0) {
        return emptyBytes(env, "decodeLC3");
    }

    const jsize lc3Length = env->GetArrayLength(lc3Data);
    const size_t frameCount = static_cast<size_t>(lc3Length) / kCompressedFrameBytes;
    if (frameCount == 0) {
        return emptyBytes(env, "decodeLC3");
    }
    if (frameCount > static_cast<size_t>(INT_MAX) / bytesPerFrame) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3",
                            "decodeLC3: %zu frames overflow the output buffer", frameCount);
        return emptyBytes(env, "decodeLC3");
    }
    const size_t outSize = frameCount * bytesPerFrame;

    jbyte *lc3Bytes = env->GetByteArrayElements(lc3Data, nullptr);
    if (lc3Bytes == nullptr) {
        return emptyBytes(env, "decodeLC3");
    }

    auto* outArray = static_cast<unsigned char*>(malloc(outSize));
    if (outArray == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "decodeLC3: failed to allocate %zu bytes", outSize);
        env->ReleaseByteArrayElements(lc3Data, lc3Bytes, JNI_ABORT);
        return emptyBytes(env, "decodeLC3");
    }

    for (size_t frame = 0; frame < frameCount; frame++) {
        const size_t inOffset = frame * kCompressedFrameBytes;
        unsigned char* outPtr = outArray + frame * bytesPerFrame;

        // Decode straight into the final array: no per-packet scratch buffer or memcpy.
        int result = lc3_decode(
                handle->decoder,
                reinterpret_cast<const unsigned char*>(lc3Bytes) + inOffset,
                kCompressedFrameBytes,
                LC3_PCM_FORMAT_S16,
                outPtr,
                1
        );

        if (result < 0) {
            __android_log_print(ANDROID_LOG_WARN, "LC3", "lc3_decode failed: %d", result);
            memset(outPtr, 0, bytesPerFrame);
        }
    }

    jbyteArray resultArray = env->NewByteArray(static_cast<jsize>(outSize));
    if (resultArray == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "decodeLC3: NewByteArray(%zu) failed", outSize);
    } else {
        env->SetByteArrayRegion(resultArray, 0, static_cast<jsize>(outSize),
                                reinterpret_cast<const jbyte*>(outArray));
    }

    env->ReleaseByteArrayElements(lc3Data, lc3Bytes, JNI_ABORT);
    free(outArray);
    return resultArray != nullptr ? resultArray : emptyBytes(env, "decodeLC3");
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_jstar_g1companion_cpp_Cpp_concealLC3(JNIEnv *env, jclass instance, jlong state, jint numFrames, jint sampleRate) {
    if (numFrames <= 0 || state == 0) {
        return emptyBytes(env, "concealLC3");
    }

    Lc3DecoderHandle* handle = asHandle(state);
    if (handle == nullptr || handle->decoder == nullptr) {
        return emptyBytes(env, "concealLC3");
    }

    if (sampleRate != handle->srPcmHz) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3",
                            "concealLC3: rate %d does not match decoder rate %d",
                            sampleRate, handle->srPcmHz);
        return emptyBytes(env, "concealLC3");
    }

    const size_t bytesPerFrame = frameSamplesOrZero(handle->srPcmHz, "concealLC3") * 2;
    if (bytesPerFrame == 0) {
        return emptyBytes(env, "concealLC3");
    }

    if (static_cast<size_t>(numFrames) > static_cast<size_t>(INT_MAX) / bytesPerFrame) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3",
                            "concealLC3: %d frames overflow the output buffer", numFrames);
        return emptyBytes(env, "concealLC3");
    }
    const size_t outSize = static_cast<size_t>(numFrames) * bytesPerFrame;

    auto* outArray = static_cast<unsigned char*>(malloc(outSize));
    if (outArray == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "concealLC3: failed to allocate %zu bytes", outSize);
        return emptyBytes(env, "concealLC3");
    }

    for (int frame = 0; frame < numFrames; frame++) {
        unsigned char* outPtr = outArray + static_cast<size_t>(frame) * bytesPerFrame;

        int result = lc3_decode(
                handle->decoder,
                nullptr,
                0,
                LC3_PCM_FORMAT_S16,
                outPtr,
                1
        );

        if (result < 0) {
            __android_log_print(ANDROID_LOG_WARN, "LC3", "PLC failed: %d", result);
            memset(outPtr, 0, bytesPerFrame);
        }
    }

    jbyteArray resultArray = env->NewByteArray(static_cast<jsize>(outSize));
    if (resultArray == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "concealLC3: NewByteArray(%zu) failed", outSize);
    } else {
        env->SetByteArrayRegion(resultArray, 0, static_cast<jsize>(outSize),
                                reinterpret_cast<const jbyte*>(outArray));
    }

    free(outArray);
    return resultArray != nullptr ? resultArray : emptyBytes(env, "concealLC3");
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_jstar_g1companion_cpp_Cpp_rnNoise(JNIEnv *env, jclass clazz, jlong st, jfloatArray input) {
    if (st == 0 || input == nullptr) {
        return input;
    }

    // rnnoise_process_frame always reads and writes rnnoise_get_frame_size() floats. A shorter
    // array was a silent heap overflow.
    const int frameSize = rnnoise_get_frame_size();
    const jsize inputLength = env->GetArrayLength(input);
    if (frameSize <= 0 || inputLength < frameSize) {
        __android_log_print(ANDROID_LOG_ERROR, "RNNoise",
                            "input of %d floats is smaller than the %d-sample frame",
                            static_cast<int>(inputLength), frameSize);
        return input;
    }

    jfloat *inputArray = env->GetFloatArrayElements(input, NULL);
    if (inputArray == nullptr) {
        return input;
    }

    rnnoise_process_frame((DenoiseState*)st, inputArray, inputArray);
    env->ReleaseFloatArrayElements(input, inputArray, 0);
    return input;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_jstar_g1companion_cpp_Cpp_createRNNoiseState(JNIEnv *env, jclass clazz) {
    return (jlong)rnnoise_create(NULL);
}

extern "C" JNIEXPORT void JNICALL
Java_com_jstar_g1companion_cpp_Cpp_destroyRNNoiseState(JNIEnv *env, jclass clazz, jlong st) {
    if (st != 0) {
        rnnoise_destroy((DenoiseState*)st);
    }
}

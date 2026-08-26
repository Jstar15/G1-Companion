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

extern "C" JNIEXPORT jlong JNICALL
Java_com_example_fahrplan_cpp_Cpp_createLC3Decoder(JNIEnv *env, jclass clazz, jint sampleRate) {
    int dtUs = 10000;
    int srHz = 16000; // Source is always 16kHz from G1
    int srPcmHz = sampleRate; // Target PCM sample rate (e.g. 16000, 24000 or 48000)

    unsigned decodeSize = lc3_decoder_size(dtUs, srPcmHz);

    if (decodeSize == 0) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "Invalid decoder size");
        return 0;
    }

    void* decMem = malloc(decodeSize);
    if (decMem == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "Failed to allocate decoder");
        return 0;
    }

    lc3_decoder_t decoder = lc3_setup_decoder(dtUs, srHz, srPcmHz, decMem);

    if (decoder == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "LC3", "Failed to setup decoder");
        free(decMem);
        return 0;
    }

    return (jlong)decoder;
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_fahrplan_cpp_Cpp_destroyLC3Decoder(JNIEnv *env, jclass clazz, jlong state) {
    if (state != 0) {
        free((void*)state);
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_example_fahrplan_cpp_Cpp_decodeLC3(JNIEnv *env, jclass instance, jlong state, jbyteArray lc3Data, jint sampleRate) {
    if (state == 0 || lc3Data == nullptr) {
        return env->NewByteArray(0);
    }

    jbyte *lc3Bytes = env->GetByteArrayElements(lc3Data, nullptr);
    if (lc3Bytes == nullptr) {
        return env->NewByteArray(0);
    }

    int lc3Length = env->GetArrayLength(lc3Data);

    int dtUs = 10000;
    int srHz = sampleRate; // Use the target sample rate to calculate frame size
    uint16_t sampleOfFrames = lc3_frame_samples(dtUs, srHz);
    uint16_t bytesOfFrames = sampleOfFrames * 2;
    uint16_t output_byte_count = 20; // Compressed frame size from G1

    int frameCount = lc3Length / (int)output_byte_count;
    if (frameCount <= 0) {
        env->ReleaseByteArrayElements(lc3Data, lc3Bytes, JNI_ABORT);
        return env->NewByteArray(0);
    }

    int outSize = frameCount * (int)bytesOfFrames;
    unsigned char* outArray = (unsigned char*)malloc(outSize);
    unsigned char* outBuf = (unsigned char*)malloc(bytesOfFrames);

    if (outArray == nullptr || outBuf == nullptr) {
        env->ReleaseByteArrayElements(lc3Data, lc3Bytes, JNI_ABORT);
        free(outArray);
        free(outBuf);
        return env->NewByteArray(0);
    }

    lc3_decoder_t lc3_decoder = (lc3_decoder_t)state;
    jsize offset = 0;

    for (int i = 0; i + (int)output_byte_count <= lc3Length; i += output_byte_count) {
        unsigned char* unsignedCharPtr = reinterpret_cast<unsigned char*>(lc3Bytes + i);

        int result = lc3_decode(
                lc3_decoder,
                unsignedCharPtr,
                output_byte_count,
                LC3_PCM_FORMAT_S16,
                outBuf,
                1
        );

        if (result < 0) {
            __android_log_print(ANDROID_LOG_WARN, "LC3", "lc3_decode failed: %d", result);
            memset(outBuf, 0, bytesOfFrames);
        }

        memcpy(outArray + offset, outBuf, bytesOfFrames);
        offset += bytesOfFrames;
    }

    jbyteArray resultArray = env->NewByteArray(outSize);
    if (resultArray != nullptr) {
        env->SetByteArrayRegion(resultArray, 0, outSize, (jbyte*)outArray);
    }

    env->ReleaseByteArrayElements(lc3Data, lc3Bytes, JNI_ABORT);
    free(outArray);
    free(outBuf);
    return resultArray;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_example_fahrplan_cpp_Cpp_concealLC3(JNIEnv *env, jclass instance, jlong state, jint numFrames, jint sampleRate) {
    if (numFrames <= 0 || state == 0) {
        return env->NewByteArray(0);
    }

    int dtUs = 10000;
    int srHz = sampleRate;
    uint16_t sampleOfFrames = lc3_frame_samples(dtUs, srHz);
    uint16_t bytesOfFrames = sampleOfFrames * 2;

    int outSize = numFrames * (int)bytesOfFrames;
    unsigned char* outArray = (unsigned char*)malloc(outSize);
    unsigned char* outBuf = (unsigned char*)malloc(bytesOfFrames);

    if (outArray == nullptr || outBuf == nullptr) {
        free(outArray);
        free(outBuf);
        return env->NewByteArray(0);
    }

    lc3_decoder_t lc3_decoder = (lc3_decoder_t)state;
    jsize offset = 0;

    for (int i = 0; i < numFrames; i++) {
        int result = lc3_decode(
                lc3_decoder,
                nullptr,
                0,
                LC3_PCM_FORMAT_S16,
                outBuf,
                1
        );

        if (result < 0) {
            __android_log_print(ANDROID_LOG_WARN, "LC3", "PLC failed: %d", result);
            memset(outBuf, 0, bytesOfFrames);
        }

        memcpy(outArray + offset, outBuf, bytesOfFrames);
        offset += bytesOfFrames;
    }

    jbyteArray resultArray = env->NewByteArray(outSize);
    if (resultArray != nullptr) {
        env->SetByteArrayRegion(resultArray, 0, outSize, (jbyte*)outArray);
    }

    free(outArray);
    free(outBuf);
    return resultArray;
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_example_fahrplan_cpp_Cpp_rnNoise(JNIEnv *env, jclass clazz, jlong st, jfloatArray input) {
    if (st == 0 || input == nullptr) {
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
Java_com_example_fahrplan_cpp_Cpp_createRNNoiseState(JNIEnv *env, jclass clazz) {
    return (jlong)rnnoise_create(NULL);
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_fahrplan_cpp_Cpp_destroyRNNoiseState(JNIEnv *env, jclass clazz, jlong st) {
    if (st != 0) {
        rnnoise_destroy((DenoiseState*)st);
    }
}
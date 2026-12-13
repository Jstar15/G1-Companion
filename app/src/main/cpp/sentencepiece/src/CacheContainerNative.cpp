/*
 * Copyright 2016 Luca Martino.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copyFile of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

#include <jni.h>
#include <stdio.h>
#include <vector>
#include <android/log.h>
#include <string>
#include <climits>
#include <cstddef>
//#include "onnxruntime/core/session/onnxruntime_c_api.h"

#define CACHE_TAG "CACHE CONTAINER NATIVE"

std::vector<int> jintArrayTointVector2(JNIEnv* env, jintArray jarray);

/**
 * Holds direct ByteBuffer addresses handed in by Kotlin.
 *
 * The addresses alone are not enough: `GetDirectBufferAddress` returns a raw pointer into memory
 * that the Java GC owns. Keeping only the pointer let the buffer be collected while native code
 * still wrote to it (use-after-free). Each slot now also holds a JNI global reference so the
 * buffer stays alive for as long as the cache does, and the reference is released in `release()`.
 */
class CacheContainer {
private:
    float** cacheContainer;
    jobject* bufferRefs;
    int dim1;  //32*2
    int dim2;  //batch_size
    int dim3;  //16
    int dim4;  //sequence_length
    int dim5;  //128

public:
    CacheContainer(int dim1, int dim2, int dim3, int dim4, int dim5) {
        this->dim1 = dim1;  //32*2
        this->dim2 = dim2;  //batch_size
        this->dim3 = dim3;  //16
        this->dim4 = dim4;  //sequence_length
        this->dim5 = dim5;  //128
        // Value-initialise: entries that were never inserted must read as empty, not as garbage.
        cacheContainer = (dim1 > 0) ? new float*[dim1]() : nullptr;
        bufferRefs = (dim1 > 0) ? new jobject[dim1]() : nullptr;
    }

    void insertData(JNIEnv *env, int index, jobject dataBuffer) {
        if (env == nullptr || cacheContainer == nullptr || index < 0 || index >= dim1) {
            __android_log_print(ANDROID_LOG_ERROR, CACHE_TAG, "insertData: index %d out of range", index);
            return;
        }
        if (dataBuffer == nullptr) {
            __android_log_print(ANDROID_LOG_ERROR, CACHE_TAG, "insertData: null buffer");
            return;
        }

        auto* bufferArr = static_cast<float*>((*env).GetDirectBufferAddress(dataBuffer));
        if (bufferArr == nullptr) {
            __android_log_print(ANDROID_LOG_ERROR, CACHE_TAG, "insertData: buffer is not direct");
            return;
        }

        const size_t expectedBytes = static_cast<size_t>(dim2) * dim3 * dim4 * dim5 * sizeof(float);
        const jlong capacity = (*env).GetDirectBufferCapacity(dataBuffer);
        if (capacity < 0 || static_cast<size_t>(capacity) != expectedBytes) {
            // Storing a short buffer here used to log and continue, which turned every later read
            // into an out-of-bounds access. Refuse the value instead.
            __android_log_print(ANDROID_LOG_ERROR, CACHE_TAG,
                                "insertData: buffer is %lld bytes, expected %zu",
                                (long long) capacity, expectedBytes);
            return;
        }

        jobject globalRef = env->NewGlobalRef(dataBuffer);
        if (globalRef == nullptr) {
            __android_log_print(ANDROID_LOG_ERROR, CACHE_TAG, "insertData: NewGlobalRef failed");
            return;
        }
        if (bufferRefs[index] != nullptr) {
            env->DeleteGlobalRef(bufferRefs[index]);
        }
        bufferRefs[index] = globalRef;
        cacheContainer[index] = bufferArr;
    }

    void reorder(const std::vector<int>& indexes) {
        if (cacheContainer == nullptr || dim1 <= 0) return;
        if (indexes.size() < 4 || indexes.size() > static_cast<size_t>(dim2)) {
            __android_log_print(ANDROID_LOG_ERROR, CACHE_TAG,
                                "reorder: %zu indexes for a batch of %d", indexes.size(), dim2);
            return;
        }
        if (indexes[0] == 0 && indexes[1] == 1 && indexes[2] == 2 && indexes[3] == 3) {
            return;
        }
        for (int batchIndex : indexes) {
            if (batchIndex < 0 || batchIndex >= dim2) {
                __android_log_print(ANDROID_LOG_ERROR, CACHE_TAG,
                                    "reorder: batch index %d out of range", batchIndex);
                return;
            }
        }

        const size_t tempElements = static_cast<size_t>(dim2) * dim1 * dim3 * dim4 * dim5;
        if (tempElements == 0 || tempElements > static_cast<size_t>(INT_MAX)) {
            __android_log_print(ANDROID_LOG_ERROR, CACHE_TAG, "reorder: %zu element temp buffer", tempElements);
            return;
        }
        std::vector<float> cacheValueTemp(tempElements, 0.0f);

        //the cacheValue vectors are copied and will be reinserted into the cacheValue
        for (size_t i = 0; i < indexes.size(); ++i) {
            const int batchIndex = indexes[i];
            if (batchIndex != static_cast<int>(i)) {
                getCacheBatchValue(batchIndex, &cacheValueTemp[getFlatIndexB(static_cast<int>(i),0,0,0,0)]);
            }
        }
        //reorder is performed
        for (size_t i = 0; i < indexes.size(); ++i) {
            const int batchIndex = indexes[i];
            if (batchIndex != static_cast<int>(i)) {
                setCacheBatchValue(static_cast<int>(i), &cacheValueTemp[getFlatIndexB(static_cast<int>(i),0,0,0,0)]);
            }
        }
    }

    jobject getBuffer(JNIEnv *env, int index) {
        if (env == nullptr || cacheContainer == nullptr || index < 0 || index >= dim1) {
            __android_log_print(ANDROID_LOG_ERROR, CACHE_TAG, "getBuffer: index %d out of range", index);
            return nullptr;
        }
        if (cacheContainer[index] == nullptr) {
            __android_log_print(ANDROID_LOG_ERROR, CACHE_TAG, "getBuffer: index %d was never filled", index);
            return nullptr;
        }
        const jlong capacity = static_cast<jlong>(dim2) * dim3 * dim4 * dim5 * sizeof(float);
        return env->NewDirectByteBuffer(cacheContainer[index], capacity);
    }

    int getFlatIndex(int i2, int i3, int i4, int i5) {
        return i2*dim3*dim4*dim5 + i3*dim4*dim5 + i4*dim5 + i5;
    }

    int getFlatIndexB(int i1, int i2, int i3, int i4, int i5) {
        return i1*dim1*dim3*dim4*dim5 + i2*dim3*dim4*dim5 + i3*dim4*dim5 + i4*dim5 + i5;
    }

    /** Releases the retained global references. Must be called with a valid JNIEnv. */
    void release(JNIEnv *env) {
        if (bufferRefs != nullptr) {
            if (env != nullptr) {
                for (int i = 0; i < dim1; i++) {
                    if (bufferRefs[i] != nullptr) {
                        env->DeleteGlobalRef(bufferRefs[i]);
                        bufferRefs[i] = nullptr;
                    }
                }
            }
            delete[] bufferRefs;
            bufferRefs = nullptr;
        }
        delete[] cacheContainer;
        cacheContainer = nullptr;
        dim1 = 0;
    }

    ~CacheContainer() {
        delete[] cacheContainer;
        delete[] bufferRefs;
    }

private:
    void getCacheBatchValue(int batchIndex, float * cacheBatchValue) {
        for(int l=0; l<dim1; l++) {
            if (cacheContainer[l] == nullptr) continue;
            for (int k = 0; k < dim3; k++) {
                for (int j = 0; j < dim4; j++) {
                    for (int i = 0; i < dim5; i++) {
                        cacheBatchValue[getFlatIndexB(0,l, k, j, i)] = cacheContainer[l][getFlatIndex(batchIndex, k, j, i)];
                    }
                }
            }
        }
    }

    void setCacheBatchValue(int batchIndex, float * cacheBatchValue) {
        for(int l=0; l<dim1; l++) {
            if (cacheContainer[l] == nullptr) continue;
            for (int k = 0; k < dim3; k++) {
                for (int j = 0; j < dim4; j++) {
                    for (int i = 0; i < dim5; i++) {
                        cacheContainer[l][getFlatIndex(batchIndex, k, j, i)] = cacheBatchValue[getFlatIndexB(0,l, k, j, i)];
                    }
                }
            }
        }
    }
};



extern "C"
JNIEXPORT jlong JNICALL
Java_com_example_fahrplan_translator_CacheContainerNative_initialize(JNIEnv *env,
                                     jobject thiz,
                                     jint dim1, jint dim2,
                                     jint dim3, jint dim4, jint dim5) {
    __android_log_print(ANDROID_LOG_ERROR, "CACHE CONTAINER NATIVE", "%s", "initialization of cache container");
    if (dim1 <= 0 || dim2 <= 0 || dim3 <= 0 || dim4 <= 0 || dim5 <= 0) {
        __android_log_print(ANDROID_LOG_ERROR, CACHE_TAG,
                            "initialize: bad dims %d %d %d %d %d", dim1, dim2, dim3, dim4, dim5);
        return (jlong) 0;
    }
    return (jlong) new CacheContainer(dim1, dim2, dim3, dim4, dim5);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_example_fahrplan_translator_CacheContainerNative_insertValues(JNIEnv *env,
                                     jobject thiz,
                                     jlong cacheContainerPointer, jint index, jobject data) {
    __android_log_print(ANDROID_LOG_ERROR, "CACHE CONTAINER NATIVE", "%s", "inserting data");
    auto *cacheContainer = (CacheContainer *) cacheContainerPointer;
    if (cacheContainer == nullptr) return;
    cacheContainer->insertData(env, index, data);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_example_fahrplan_translator_CacheContainerNative_reorder(JNIEnv *env,
                                       jobject thiz,
                                       jlong cacheContainerPointer, jintArray indexes) {
    __android_log_print(ANDROID_LOG_ERROR, "CACHE CONTAINER NATIVE", "%s", "reordering cache");
    auto *cacheContainer = (CacheContainer *) cacheContainerPointer;
    if (cacheContainer == nullptr) return;
    std::vector<int> indexesConverted = jintArrayTointVector2(env, indexes);
    cacheContainer->reorder(indexesConverted);
}

extern "C"
JNIEXPORT jobject JNICALL
Java_com_example_fahrplan_translator_CacheContainerNative_getBuffer(JNIEnv *env,
                                      jobject thiz,
                                      jlong cacheContainerPointer, jint index) {
    __android_log_print(ANDROID_LOG_ERROR, "CACHE CONTAINER NATIVE", "%s", "get cache buffer");
    auto *cacheContainer = (CacheContainer *) cacheContainerPointer;
    if (cacheContainer == nullptr) return nullptr;
    return cacheContainer->getBuffer(env, index);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_example_fahrplan_translator_CacheContainerNative_close(JNIEnv *env,
                                        jobject thiz,
                                        jlong cacheContainerPointer) {
    __android_log_print(ANDROID_LOG_ERROR, "CACHE CONTAINER NATIVE", "%s", "closing cache container");
    auto *cacheContainer = (CacheContainer *) cacheContainerPointer;
    if (cacheContainer == nullptr) return;
    cacheContainer->release(env);
    delete cacheContainer;
}


std::vector<int> jintArrayTointVector2(JNIEnv* env, jintArray jarray) {
    if (jarray == nullptr) return std::vector<int>();
    const jsize size = env->GetArrayLength(jarray);
    if (size <= 0) return std::vector<int>();
    std::vector<int> vector(size);
    env->GetIntArrayRegion(jarray, 0, size, vector.data());
    return vector;
}

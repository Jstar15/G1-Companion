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
#include <string>
#include <vector>
#include <android/log.h>
#include "sentencepiece_processor.h"

using namespace sentencepiece;

#define SP_TAG "SentencePieceJNI"

std::string jstringToString(JNIEnv* env, jstring jstr);
jintArray intVectorTojintArray(JNIEnv* env, const std::vector<int>& vector);
std::vector<int> jintArrayTointVector(JNIEnv* env, jintArray jarray);
jbyteArray stringToJbyteArray(JNIEnv* env, const std::string& str);

extern "C" jlong
Java_com_jstar_g1companion_translator_SentencePieceProcessorJava_SentencePieceProcessorNative(JNIEnv* env,jobject){
    auto* processor = new (std::nothrow) SentencePieceProcessor();
    if (processor == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, SP_TAG, "out of memory creating processor");
        return (jlong) 0;
    }
    return (jlong)(processor);
}

/**
 * Frees the SentencePieceProcessor allocated by SentencePieceProcessorNative.
 *
 * Without this every Translator instance leaked its processor for the life of the process.
 */
extern "C" void
Java_com_jstar_g1companion_translator_SentencePieceProcessorJava_DestroyNative(JNIEnv* env,jobject,jlong processor){
    if (processor == 0) return;
    delete reinterpret_cast<SentencePieceProcessor*>(processor);
}

extern "C" void
Java_com_jstar_g1companion_translator_SentencePieceProcessorJava_LoadNative(JNIEnv* env,jobject,jlong processor, jstring vocab_file){
    auto* proc = reinterpret_cast<SentencePieceProcessor*>(processor);
    if (proc == nullptr || vocab_file == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, SP_TAG, "LoadNative: null processor or vocab file");
        return;
    }
    std::string vocab_file_string = jstringToString(env,vocab_file);
    if (vocab_file_string.empty()) {
        __android_log_print(ANDROID_LOG_ERROR, SP_TAG, "LoadNative: empty vocab file path");
        return;
    }
    if (!proc->Load(vocab_file_string).ok()) {
        __android_log_print(ANDROID_LOG_ERROR, SP_TAG, "LoadNative: failed to load %s", vocab_file_string.c_str());
    }
}

extern "C" jintArray
Java_com_jstar_g1companion_translator_SentencePieceProcessorJava_encodeNative(JNIEnv* env,jobject,jlong processor, jstring text){
    auto* proc = reinterpret_cast<SentencePieceProcessor*>(processor);
    if (proc == nullptr || text == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, SP_TAG, "encodeNative: null processor or text");
        return intVectorTojintArray(env, std::vector<int>());
    }
    // SentencePiece::Encode ASSIGNS the output vector; it does not append to it. The old code passed
    // `std::vector<int> ids(1024, 0)` on the assumption that 1024 zero tokens would be prepended
    // (BACKLOG B-1). Measured on the Pixel 7: encoding with the 1024-zero vector and with an empty
    // one returns the same id count (7/4/4/8/5 for a 5-phrase Thai probe), and both builds produce
    // byte-identical NLLB translations. The zeros were always discarded, so an empty vector is the
    // correct and cheaper shape.
    std::string string = jstringToString(env,text);
    std::vector<int> ids;
    ids.reserve(1024);
    if (!proc->Encode(string, &ids).ok()) {
        __android_log_print(ANDROID_LOG_WARN, SP_TAG, "encodeNative: encode failed");
        return intVectorTojintArray(env, std::vector<int>());
    }
    __android_log_print(ANDROID_LOG_DEBUG, SP_TAG, "encodeNative: %zu ids", ids.size());
    return intVectorTojintArray(env,ids);
}

extern "C" jint
Java_com_jstar_g1companion_translator_SentencePieceProcessorJava_PieceToIDNative(JNIEnv* env,jobject,jlong processor, jstring token){
    auto* proc = reinterpret_cast<SentencePieceProcessor*>(processor);
    if (proc == nullptr || token == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, SP_TAG, "PieceToIDNative: null processor or token");
        return -1;
    }
    return proc->PieceToId(jstringToString(env,token));
}

/**
 * Returns the piece as raw UTF-8 bytes instead of a jstring.
 *
 * `NewStringUTF` takes modified UTF-8, so any 4-byte UTF-8 sequence (emoji, supplementary Unicode)
 * aborts the ART runtime with a SIGABRT. The Java side rebuilds the String with
 * `new String(bytes, StandardCharsets.UTF_8)`, which accepts plain UTF-8.
 */
extern "C" jbyteArray
Java_com_jstar_g1companion_translator_SentencePieceProcessorJava_IDToPieceNative(JNIEnv* env,jobject,jlong processor, jint id){
    auto* proc = reinterpret_cast<SentencePieceProcessor*>(processor);
    if (proc == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, SP_TAG, "IDToPieceNative: null processor");
        return nullptr;
    }
    return stringToJbyteArray(env, proc->IdToPiece(static_cast<int>(id)));
}

extern "C" jbyteArray
Java_com_jstar_g1companion_translator_SentencePieceProcessorJava_decodeNative(JNIEnv* env,jobject,jlong processor, jintArray ids){
    auto* proc = reinterpret_cast<SentencePieceProcessor*>(processor);
    if (proc == nullptr || ids == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, SP_TAG, "decodeNative: null processor or ids");
        return nullptr;
    }
    std::vector<int> idsConverted = jintArrayTointVector(env,ids);

    std::string outputString;
    if (!proc->Decode(idsConverted, &outputString).ok()) {
        __android_log_print(ANDROID_LOG_WARN, SP_TAG, "decodeNative: decode failed");
        return nullptr;
    }
    return stringToJbyteArray(env, outputString);
}

std::string jstringToString(JNIEnv* env, jstring jstr){
    if (jstr == nullptr) return std::string();
    const char *convertedValue = env->GetStringUTFChars(jstr, nullptr);
    if (convertedValue == nullptr) return std::string();
    std::string string(convertedValue);
    env->ReleaseStringUTFChars(jstr,convertedValue);
    return string;
}

jintArray intVectorTojintArray(JNIEnv* env, const std::vector<int>& vector){
    const jsize size = static_cast<jsize>(vector.size());
    jintArray jarray = env->NewIntArray(size);
    if (jarray == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, SP_TAG, "NewIntArray(%d) failed", static_cast<int>(size));
        return nullptr;
    }
    if (size > 0) {
        env->SetIntArrayRegion(jarray, 0, size, reinterpret_cast<const jint*>(vector.data()));
    }
    return jarray;
}

std::vector<int> jintArrayTointVector(JNIEnv* env, jintArray jarray){
    if (jarray == nullptr) return std::vector<int>();
    const jsize size = env->GetArrayLength(jarray);
    if (size <= 0) return std::vector<int>();
    std::vector<int> vector(size);
    env->GetIntArrayRegion(jarray, 0, size, vector.data());
    return vector;
}

jbyteArray stringToJbyteArray(JNIEnv* env, const std::string& str){
    const jsize size = static_cast<jsize>(str.size());
    jbyteArray array = env->NewByteArray(size);
    if (array == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, SP_TAG, "NewByteArray(%d) failed", static_cast<int>(size));
        return nullptr;
    }
    if (size > 0) {
        env->SetByteArrayRegion(array, 0, size, reinterpret_cast<const jbyte*>(str.data()));
    }
    return array;
}

#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <chrono>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

#define LFM_LOG_TAG "LfmLlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LFM_LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LFM_LOG_TAG, __VA_ARGS__)

namespace {

struct LfmSession {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    int32_t n_ctx = 4096;
    int32_t n_past = 0;
    std::atomic<bool> abort_requested{false};
    std::mutex mutex;
};

std::once_flag g_backend_init_flag;

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_jstar_g1companion_assistant_LfmLlamaNative_nativeInitBackend(JNIEnv *, jobject) {
    std::call_once(g_backend_init_flag, []() {
        llama_backend_init();
        LOGI("llama.cpp backend initialized");
    });
}

JNIEXPORT jlong JNICALL
Java_com_jstar_g1companion_assistant_LfmLlamaNative_nativeLoadModel(
        JNIEnv * env,
        jobject,
        jstring jModelPath,
        jint nCtx,
        jint nThreads) {
    if (jModelPath == nullptr) return 0;
    const char * rawPath = env->GetStringUTFChars(jModelPath, nullptr);
    if (rawPath == nullptr) return 0;
    std::string modelPath(rawPath);
    env->ReleaseStringUTFChars(jModelPath, rawPath);

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0; // CPU-only for maximum Android compatibility

    llama_model * model = llama_model_load_from_file(modelPath.c_str(), mparams);
    if (model == nullptr) {
        LOGE("Failed to load GGUF model from %s", modelPath.c_str());
        return 0;
    }

    const int32_t safeCtx = nCtx > 512 ? nCtx : 4096;
    const int32_t safeThreads = nThreads > 0 ? nThreads : 4;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(safeCtx);
    cparams.n_batch = 512;
    cparams.n_ubatch = 512;
    cparams.n_threads = safeThreads;
    // Cap batch threads at 4 so real-time audio capture, DSP, and speech recognition
    // always have headroom on 8-core phones while the local LLM is prefilling.
    cparams.n_threads_batch = std::min(std::max(safeThreads, 4), 4);

    llama_context * ctx = llama_init_from_model(model, cparams);
    if (ctx == nullptr) {
        LOGE("Failed to create llama_context for %s", modelPath.c_str());
        llama_model_free(model);
        return 0;
    }

    auto * session = new LfmSession();
    session->model = model;
    session->ctx = ctx;
    session->vocab = llama_model_get_vocab(model);
    session->n_ctx = safeCtx;
    session->n_past = 0;
    LOGI("Loaded LFM model (%s) n_ctx=%d threads=%d batch_threads=%d",
         modelPath.c_str(), safeCtx, safeThreads, cparams.n_threads_batch);
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT void JNICALL
Java_com_jstar_g1companion_assistant_LfmLlamaNative_nativeGenerate(
        JNIEnv * env,
        jobject,
        jlong handle,
        jbyteArray jPromptUtf8,
        jint maxTokens,
        jfloat temperature,
        jint topK,
        jfloat repeatPenalty,
        jboolean clearMemory,
        jobject jSink) {
    if (handle == 0 || jPromptUtf8 == nullptr || jSink == nullptr) return;
    auto * session = reinterpret_cast<LfmSession *>(handle);
    std::lock_guard<std::mutex> guard(session->mutex);
    if (session->ctx == nullptr || session->vocab == nullptr) return;

    session->abort_requested.store(false);

    const jsize promptLen = env->GetArrayLength(jPromptUtf8);
    if (promptLen <= 0) return;
    std::string prompt(static_cast<size_t>(promptLen), '\0');
    env->GetByteArrayRegion(jPromptUtf8, 0, promptLen, reinterpret_cast<jbyte *>(&prompt[0]));

    const bool doClear = (clearMemory == JNI_TRUE);
    if (doClear) {
        llama_memory_clear(llama_get_memory(session->ctx), true);
        session->n_past = 0;
    }

    // Tokenize prompt (allow special tokens so <|im_start|>, <|im_end|>, <|startoftext|> parse).
    int32_t nTokens = -llama_tokenize(
            session->vocab,
            prompt.c_str(),
            static_cast<int32_t>(prompt.size()),
            nullptr,
            0,
            /* add_special = */ false,
            /* parse_special = */ true);
    if (nTokens <= 0) {
        LOGE("Tokenization failed (nTokens=%d)", nTokens);
        return;
    }

    std::vector<llama_token> tokens(static_cast<size_t>(nTokens));
    if (llama_tokenize(
                session->vocab,
                prompt.c_str(),
                static_cast<int32_t>(prompt.size()),
                tokens.data(),
                nTokens,
                /* add_special = */ false,
                /* parse_special = */ true) < 0) {
        LOGE("Tokenization second pass failed");
        return;
    }

    // Reserve room for generation inside n_ctx.
    const int32_t safeMaxTokens = maxTokens > 16 ? maxTokens : 256;
    const int32_t maxPromptTokens = session->n_ctx - 64;
    if (!doClear && session->n_past + static_cast<int32_t>(tokens.size()) > maxPromptTokens) {
        LOGI("KV cache near n_ctx (%d + %d > %d); resetting memory",
             session->n_past, static_cast<int>(tokens.size()), maxPromptTokens);
        llama_memory_clear(llama_get_memory(session->ctx), true);
        session->n_past = 0;
    }
    if (static_cast<int32_t>(tokens.size()) > maxPromptTokens) {
        tokens.erase(tokens.begin(), tokens.end() - maxPromptTokens);
    }

    // Prefill prompt (or incremental continuation suffix) in chunks of <= 512 tokens.
    const auto tPrefillStart = std::chrono::steady_clock::now();
    const int32_t chunkSize = 512;
    for (int32_t offset = 0; offset < static_cast<int32_t>(tokens.size()); offset += chunkSize) {
        if (session->abort_requested.load()) return;
        const int32_t count = std::min(chunkSize, static_cast<int32_t>(tokens.size()) - offset);
        llama_batch batch = llama_batch_get_one(tokens.data() + offset, count);
        if (llama_decode(session->ctx, batch) != 0) {
            LOGE("Prefill llama_decode failed at offset=%d", offset);
            return;
        }
        session->n_past += count;
    }
    const auto tPrefillEnd = std::chrono::steady_clock::now();
    const long long prefillMs = std::chrono::duration_cast<std::chrono::milliseconds>(tPrefillEnd - tPrefillStart).count();
    LOGI("Prefilled %d tokens (n_past=%d, clear=%d) in %lld ms",
         static_cast<int>(tokens.size()), session->n_past, doClear ? 1 : 0, prefillMs);

    // Build Liquid AI recommended sampler chain: top_k -> repeat penalty -> temp -> dist.
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * sampler = llama_sampler_chain_init(sparams);
    if (topK > 0) {
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(topK));
    }
    if (repeatPenalty > 1.0f) {
        llama_sampler_chain_add(
                sampler,
                llama_sampler_init_penalties(
                        llama_vocab_n_tokens(session->vocab),
                        64,
                        repeatPenalty,
                        0.0f,
                        0.0f));
    }
    if (temperature > 0.0f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    } else {
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    }

    jclass sinkClass = env->GetObjectClass(jSink);
    jmethodID onTokenMethod = env->GetMethodID(sinkClass, "onTokenBytes", "([B)Z");
    env->DeleteLocalRef(sinkClass);
    if (onTokenMethod == nullptr) {
        llama_sampler_free(sampler);
        return;
    }

    std::vector<char> pieceBuf(256);
    int32_t generatedCount = 0;
    const auto tGenStart = std::chrono::steady_clock::now();

    for (int32_t i = 0; i < safeMaxTokens; ++i) {
        if (session->abort_requested.load() || session->n_past >= session->n_ctx - 2) break;

        llama_token nextTok = llama_sampler_sample(sampler, session->ctx, -1);
        llama_sampler_accept(sampler, nextTok);

        if (llama_vocab_is_eog(session->vocab, nextTok)) {
            break;
        }
        generatedCount++;

        int32_t pieceLen = llama_token_to_piece(
                session->vocab,
                nextTok,
                pieceBuf.data(),
                static_cast<int32_t>(pieceBuf.size()),
                0,
                /* special = */ true);
        if (pieceLen < 0) {
            pieceBuf.resize(static_cast<size_t>(-pieceLen) + 1);
            pieceLen = llama_token_to_piece(
                    session->vocab,
                    nextTok,
                    pieceBuf.data(),
                    static_cast<int32_t>(pieceBuf.size()),
                    0,
                    /* special = */ true);
        }

        if (pieceLen > 0) {
            jbyteArray arr = env->NewByteArray(pieceLen);
            if (arr != nullptr) {
                env->SetByteArrayRegion(arr, 0, pieceLen, reinterpret_cast<const jbyte *>(pieceBuf.data()));
                jboolean keepGoing = env->CallBooleanMethod(jSink, onTokenMethod, arr);
                env->DeleteLocalRef(arr);
                if (env->ExceptionCheck() || !keepGoing) {
                    env->ExceptionClear();
                    break;
                }
            }
        }

        llama_batch nextBatch = llama_batch_get_one(&nextTok, 1);
        if (llama_decode(session->ctx, nextBatch) != 0) {
            LOGE("Decode step %d failed", i);
            break;
        }
        session->n_past++;
    }

    const auto tGenEnd = std::chrono::steady_clock::now();
    const long long genMs = std::chrono::duration_cast<std::chrono::milliseconds>(tGenEnd - tGenStart).count();
    const double tokPerSec = genMs > 0 ? (generatedCount * 1000.0 / genMs) : 0.0;
    LOGI("Generated %d tokens in %lld ms (%.1f tok/s)", generatedCount, genMs, tokPerSec);
    llama_sampler_free(sampler);
}

JNIEXPORT void JNICALL
Java_com_jstar_g1companion_assistant_LfmLlamaNative_nativeAbort(JNIEnv *, jobject, jlong handle) {
    if (handle == 0) return;
    auto * session = reinterpret_cast<LfmSession *>(handle);
    session->abort_requested.store(true);
}

JNIEXPORT void JNICALL
Java_com_jstar_g1companion_assistant_LfmLlamaNative_nativeFreeModel(JNIEnv *, jobject, jlong handle) {
    if (handle == 0) return;
    auto * session = reinterpret_cast<LfmSession *>(handle);
    {
        std::lock_guard<std::mutex> guard(session->mutex);
        session->abort_requested.store(true);
        if (session->ctx != nullptr) {
            llama_free(session->ctx);
            session->ctx = nullptr;
        }
        if (session->model != nullptr) {
            llama_model_free(session->model);
            session->model = nullptr;
        }
        session->vocab = nullptr;
    }
    delete session;
    LOGI("Freed LFM3 model session");
}

} // extern "C"

#include <jni.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

namespace {

struct Engine {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    int n_batch = 256;
    std::atomic<bool> cancel{false};
};

std::mutex g_log_mutex;
std::string g_first_error;

// Keeps the first llama.cpp error (the cause) so failures can be shown to the user.
void capture_log(ggml_log_level level, const char * text, void *) {
    if (level == GGML_LOG_LEVEL_ERROR && text != nullptr) {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        if (g_first_error.empty()) g_first_error = text;
    }
}

void throw_java(JNIEnv * env, const std::string & what) {
    std::string message = what;
    {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        if (!g_first_error.empty()) message += ": " + g_first_error;
    }
    // ThrowNew needs valid modified UTF-8; replace anything outside ASCII.
    for (char & c : message) {
        if (static_cast<unsigned char>(c) >= 0x80 || c == '\n') c = ' ';
    }
    env->ThrowNew(env->FindClass("java/lang/RuntimeException"), message.c_str());
}

bool should_abort(void * data) {
    return static_cast<Engine *>(data)->cancel.load();
}

std::string bytes_to_string(JNIEnv * env, jbyteArray array) {
    const jsize n = env->GetArrayLength(array);
    std::string out(static_cast<size_t>(n), '\0');
    if (n > 0) env->GetByteArrayRegion(array, 0, n, reinterpret_cast<jbyte *>(&out[0]));
    return out;
}

std::vector<llama_token> tokenize(const llama_model * model, const std::string & text) {
    const llama_vocab * vocab = llama_model_get_vocab(model);
    const auto length = static_cast<int32_t>(text.size());
    int32_t needed = -llama_tokenize(vocab, text.data(), length, nullptr, 0, true, true);
    std::vector<llama_token> tokens(static_cast<size_t>(std::max(needed, 0)));
    if (needed > 0 && llama_tokenize(vocab, text.data(), length, tokens.data(), needed, true, true) < 0) tokens.clear();
    return tokens;
}

// Length of the longest prefix that does not end inside a UTF-8 character.
size_t complete_utf8(const std::string & s) {
    size_t i = s.size();
    for (size_t back = 1; back <= 4 && back <= s.size(); ++back) {
        const auto c = static_cast<unsigned char>(s[s.size() - back]);
        if ((c & 0xC0) == 0x80) continue;
        const size_t length = c >= 0xF0 ? 4 : c >= 0xE0 ? 3 : c >= 0xC0 ? 2 : 1;
        if (length > back) i = s.size() - back;
        break;
    }
    return i;
}

void release(Engine * engine) {
    if (engine == nullptr) return;
    if (engine->ctx != nullptr) llama_free(engine->ctx);
    if (engine->model != nullptr) llama_model_free(engine->model);
    delete engine;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_urumi_app_inference_NativeLlama_load(
        JNIEnv * env, jobject, jstring jpath, jstring jarch, jint n_ctx, jint n_batch, jint n_threads) {
    static std::once_flag once;
    std::call_once(once, [] {
        llama_log_set(capture_log, nullptr);
        llama_backend_init();
    });
    {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        g_first_error.clear();
    }

    const char * path_chars = env->GetStringUTFChars(jpath, nullptr);
    const std::string path = path_chars;
    env->ReleaseStringUTFChars(jpath, path_chars);
    const char * arch_chars = env->GetStringUTFChars(jarch, nullptr);
    const std::string expected_arch = arch_chars;
    env->ReleaseStringUTFChars(jarch, arch_chars);

    Engine * engine = nullptr;
    try {
        engine = new Engine();
        llama_model_params model_params = llama_model_default_params();
        model_params.n_gpu_layers = 0;
        engine->model = llama_model_load_from_file(path.c_str(), model_params);
        if (engine->model == nullptr) {
            release(engine);
            throw_java(env, "llama.cpp could not load the model");
            return 0;
        }

        char arch[64] = {0};
        llama_model_meta_val_str(engine->model, "general.architecture", arch, sizeof(arch));
        if (expected_arch != arch) {
            release(engine);
            throw_java(env, "Incompatible model architecture '" + std::string(arch) + "', expected '" + expected_arch + "'");
            return 0;
        }

        llama_context_params ctx_params = llama_context_default_params();
        ctx_params.n_ctx = static_cast<uint32_t>(n_ctx);
        ctx_params.n_batch = static_cast<uint32_t>(n_batch);
        ctx_params.n_ubatch = static_cast<uint32_t>(n_batch);
        engine->n_batch = n_batch;
        ctx_params.n_threads = n_threads;
        ctx_params.n_threads_batch = n_threads;
        engine->ctx = llama_init_from_model(engine->model, ctx_params);
        if (engine->ctx == nullptr) {
            release(engine);
            throw_java(env, "Not enough memory to start the AI engine");
            return 0;
        }
        llama_set_abort_callback(engine->ctx, should_abort, engine);
        return reinterpret_cast<jlong>(engine);
    } catch (const std::exception & e) {
        release(engine);
        throw_java(env, std::string("AI engine error: ") + e.what());
        return 0;
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_urumi_app_inference_NativeLlama_describe(JNIEnv * env, jobject, jlong handle) {
    auto * engine = reinterpret_cast<Engine *>(handle);
    char desc[128] = {0};
    llama_model_desc(engine->model, desc, sizeof(desc));
    return env->NewStringUTF(desc);
}

extern "C" JNIEXPORT void JNICALL
Java_com_urumi_app_inference_NativeLlama_free(JNIEnv *, jobject, jlong handle) {
    release(reinterpret_cast<Engine *>(handle));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_urumi_app_inference_NativeLlama_contextSize(JNIEnv *, jobject, jlong handle) {
    return static_cast<jint>(llama_n_ctx(reinterpret_cast<Engine *>(handle)->ctx));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_urumi_app_inference_NativeLlama_countTokens(JNIEnv * env, jobject, jlong handle, jbyteArray text) {
    auto * engine = reinterpret_cast<Engine *>(handle);
    return static_cast<jint>(tokenize(engine->model, bytes_to_string(env, text)).size());
}

extern "C" JNIEXPORT void JNICALL
Java_com_urumi_app_inference_NativeLlama_cancel(JNIEnv *, jobject, jlong handle) {
    reinterpret_cast<Engine *>(handle)->cancel.store(true);
}

// Returns {generated tokens, generation milliseconds, 1 if the token limit was hit}.
extern "C" JNIEXPORT jintArray JNICALL
Java_com_urumi_app_inference_NativeLlama_generate(
        JNIEnv * env, jobject, jlong handle, jbyteArray jprompt, jint max_tokens,
        jfloat temperature, jint top_k, jfloat top_p, jfloat repeat_penalty, jobject callback) {
    auto * engine = reinterpret_cast<Engine *>(handle);
    engine->cancel.store(false);
    {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        g_first_error.clear();
    }
    llama_sampler * sampler = nullptr;
    try {
        jmethodID on_bytes = env->GetMethodID(env->GetObjectClass(callback), "onBytes", "([B)V");
        if (on_bytes == nullptr) return nullptr;

        std::vector<llama_token> prompt = tokenize(engine->model, bytes_to_string(env, jprompt));
        const int n_ctx = static_cast<int>(llama_n_ctx(engine->ctx));
        const int n_prompt = static_cast<int>(prompt.size());
        if (n_prompt == 0 || n_prompt >= n_ctx - 8) {
            throw_java(env, "The message is too long for the current context size");
            return nullptr;
        }
        const llama_vocab * vocab = llama_model_get_vocab(engine->model);
        llama_memory_clear(llama_get_memory(engine->ctx), true);

        int tokens = 0;
        bool hit_limit = false;
        bool failed = false;

        for (int at = 0; at < n_prompt && !engine->cancel.load(); at += engine->n_batch) {
            const int n = std::min(engine->n_batch, n_prompt - at);
            const int status = llama_decode(engine->ctx, llama_batch_get_one(prompt.data() + at, n));
            if (status != 0) {
                failed = !engine->cancel.load();
                break;
            }
        }

        sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
        llama_sampler_chain_add(sampler, llama_sampler_init_penalties(
                llama_vocab_n_tokens(vocab), 64, repeat_penalty, 0.0f, 0.0f));
        if (temperature <= 0.0f) {
            llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
        } else {
            llama_sampler_chain_add(sampler, llama_sampler_init_top_k(top_k));
            llama_sampler_chain_add(sampler, llama_sampler_init_top_p(top_p, 1));
            llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
            llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
        }

        const int limit = std::min(static_cast<int>(max_tokens), n_ctx - n_prompt - 1);
        std::string pending;
        const auto start = std::chrono::steady_clock::now();
        while (!failed && !engine->cancel.load()) {
            if (tokens >= limit) {
                hit_limit = true;
                break;
            }
            llama_token token = llama_sampler_sample(sampler, engine->ctx, -1);
            if (llama_vocab_is_eog(vocab, token)) break;
            ++tokens;

            char piece[256];
            const int n = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
            if (n > 0) pending.append(piece, static_cast<size_t>(n));
            const size_t ready = complete_utf8(pending);
            if (ready > 0) {
                jbyteArray chunk = env->NewByteArray(static_cast<jsize>(ready));
                env->SetByteArrayRegion(chunk, 0, static_cast<jsize>(ready), reinterpret_cast<const jbyte *>(pending.data()));
                env->CallVoidMethod(callback, on_bytes, chunk);
                env->DeleteLocalRef(chunk);
                pending.erase(0, ready);
                if (env->ExceptionCheck()) {
                    llama_sampler_free(sampler);
                    return nullptr;
                }
            }
            if (llama_decode(engine->ctx, llama_batch_get_one(&token, 1)) != 0) {
                failed = !engine->cancel.load();
                break;
            }
        }
        const auto millis = std::chrono::duration_cast<std::chrono::milliseconds>(
                std::chrono::steady_clock::now() - start).count();
        llama_sampler_free(sampler);
        sampler = nullptr;
        if (failed) {
            throw_java(env, "llama.cpp failed while generating");
            return nullptr;
        }
        const jint values[3] = {tokens, static_cast<jint>(millis), hit_limit ? 1 : 0};
        jintArray result = env->NewIntArray(3);
        env->SetIntArrayRegion(result, 0, 3, values);
        return result;
    } catch (const std::exception & e) {
        if (sampler != nullptr) llama_sampler_free(sampler);
        throw_java(env, std::string("AI engine error: ") + e.what());
        return nullptr;
    }
}

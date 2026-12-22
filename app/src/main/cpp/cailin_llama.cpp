#include <android/log.h>
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#include "chat.h"
#include "common.h"
#include "llama.h"
#include "logging.h"
#include "sampling.h"

namespace {

constexpr int DEFAULT_BATCH_SIZE = 256;
constexpr int OVERFLOW_HEADROOM = 8;
constexpr float DEFAULT_TEMP = 0.45f;
constexpr int DEFAULT_TOP_K = 40;
constexpr float DEFAULT_TOP_P = 0.9f;
constexpr float DEFAULT_REPEAT_PENALTY = 1.1f;

constexpr const char *ROLE_SYSTEM = "system";
constexpr const char *ROLE_USER = "user";
constexpr const char *ROLE_ASSISTANT = "assistant";

std::mutex g_mutex;
std::atomic<bool> g_backend_initialized{false};
std::atomic<bool> g_cancel_requested{false};

llama_model *g_model = nullptr;
llama_context *g_context = nullptr;
common_batch g_batch;
common_chat_templates_ptr g_chat_templates;
common_sampler *g_sampler = nullptr;

int g_ctx_size = 2048;
int g_n_threads = 4;

std::vector<common_chat_msg> g_chat_msgs;
llama_pos g_system_prompt_pos = 0;
llama_pos g_current_pos = 0;

void reset_chat_state(bool clear_kv_cache) {
    g_chat_msgs.clear();
    g_system_prompt_pos = 0;
    g_current_pos = 0;
    if (clear_kv_cache && g_context != nullptr) {
        llama_memory_clear(llama_get_memory(g_context), false);
    }
}

void free_model_locked() {
    reset_chat_state(false);
    if (g_sampler != nullptr) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_chat_templates.reset();
    g_batch = common_batch();
    if (g_context != nullptr) {
        llama_free(g_context);
        g_context = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
}

void shift_context_locked() {
    if (g_context == nullptr) return;
    if (g_current_pos <= g_system_prompt_pos + 8) {
        // Fallback: clear everything after system prompt if almost nothing to keep.
        llama_memory_seq_rm(llama_get_memory(g_context), 0, g_system_prompt_pos, -1);
        g_current_pos = g_system_prompt_pos;
        return;
    }
    const int n_discard = (g_current_pos - g_system_prompt_pos) / 2;
    if (n_discard <= 0) return;
    LOGi("Shifting KV cache: discarding %d tokens (pos=%d, sys=%d)", n_discard, g_current_pos, g_system_prompt_pos);
    llama_memory_seq_rm(llama_get_memory(g_context), 0, g_system_prompt_pos, g_system_prompt_pos + n_discard);
    llama_memory_seq_add(llama_get_memory(g_context), 0, g_system_prompt_pos + n_discard, g_current_pos, -n_discard);
    g_current_pos -= n_discard;
}

std::string chat_add_and_format(const std::string &role, const std::string &content) {
    common_chat_msg msg;
    msg.role = role;
    msg.content = content;
    std::string formatted;
    if (g_chat_templates && common_chat_templates_was_explicit(g_chat_templates.get())) {
        formatted = common_chat_format_single(
            g_chat_templates.get(),
            g_chat_msgs,
            msg,
            role == ROLE_USER,
            false
        );
    } else {
        // Generic ChatML fallback if GGUF omits template metadata.
        std::ostringstream oss;
        oss << "<|im_start|>" << role << "\n" << content << "<|im_end|>\n";
        if (role == ROLE_USER) {
            oss << "<|im_start|>assistant\n";
        }
        formatted = oss.str();
    }
    g_chat_msgs.push_back(msg);
    if (g_chat_msgs.size() > 24) {
        // Keep bounded message history vector alongside shifted KV cache.
        g_chat_msgs.erase(g_chat_msgs.begin() + 1, g_chat_msgs.begin() + 3);
    }
    return formatted;
}

bool decode_tokens_in_batches_locked(const llama_tokens &tokens, bool compute_last_logit) {
    const int n_total = static_cast<int>(tokens.size());
    for (int i = 0; i < n_total; i += DEFAULT_BATCH_SIZE) {
        if (g_cancel_requested.load()) {
            return false;
        }
        const int cur_batch = std::min(n_total - i, DEFAULT_BATCH_SIZE);
        if (g_current_pos + cur_batch >= g_ctx_size - OVERFLOW_HEADROOM) {
            shift_context_locked();
        }
        g_batch.clear();
        for (int j = 0; j < cur_batch; j++) {
            const bool want_logit = compute_last_logit && (i + j == n_total - 1);
            g_batch.add(tokens[i + j], g_current_pos + j, 0, want_logit);
        }
        if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
            LOGe("llama_process failed at pos %d", g_current_pos);
            return false;
        }
        g_current_pos += cur_batch;
    }
    return true;
}

bool is_valid_utf8(const char *str) {
    if (!str) return true;
    const auto *bytes = reinterpret_cast<const unsigned char *>(str);
    while (*bytes != 0x00) {
        int num = 0;
        if ((*bytes & 0x80) == 0x00) num = 1;
        else if ((*bytes & 0xE0) == 0xC0) num = 2;
        else if ((*bytes & 0xF0) == 0xE0) num = 3;
        else if ((*bytes & 0xF8) == 0xF0) num = 4;
        else return false;
        bytes++;
        for (int i = 1; i < num; i++) {
            if ((*bytes & 0xC0) != 0x80) return false;
            bytes++;
        }
    }
    return true;
}

common_sampler *create_sampler(llama_model *model) {
    common_params_sampling sparams;
    sparams.temp = DEFAULT_TEMP;
    sparams.top_k = DEFAULT_TOP_K;
    sparams.top_p = DEFAULT_TOP_P;
    sparams.penalty_repeat = DEFAULT_REPEAT_PENALTY;
    return common_sampler_init(model, sparams);
}

} // namespace

extern "C"
JNIEXPORT void JNICALL
Java_com_saksham_cailin_llm_LocalLlmEngine_nativeInit(
    JNIEnv *env,
    jobject /*thiz*/,
    jstring jNativeLibDir
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_backend_initialized.load()) return;

    llama_log_set(cailin_android_log_callback, nullptr);
    const char *lib_dir = env->GetStringUTFChars(jNativeLibDir, nullptr);
    if (lib_dir != nullptr) {
        LOGi("Loading GGML CPU backends from %s", lib_dir);
        ggml_backend_load_all_from_path(lib_dir);
        env->ReleaseStringUTFChars(jNativeLibDir, lib_dir);
    }
    llama_backend_init();
    g_backend_initialized.store(true);
    LOGi("llama.cpp backend initialized");
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_saksham_cailin_llm_LocalLlmEngine_nativeLoadModel(
    JNIEnv *env,
    jobject /*thiz*/,
    jstring jModelPath,
    jint nCtx,
    jint nThreads
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    free_model_locked();

    const char *model_path = env->GetStringUTFChars(jModelPath, nullptr);
    if (model_path == nullptr) return 1;

    llama_model_params model_params = llama_model_default_params();
    model_params.use_mmap = true;
    model_params.use_mlock = false;

    LOGi("Loading GGUF model: %s (ctx=%d, threads=%d)", model_path, nCtx, nThreads);
    llama_model *model = llama_model_load_from_file(model_path, model_params);
    env->ReleaseStringUTFChars(jModelPath, model_path);

    if (model == nullptr) {
        LOGe("Failed to load model file");
        return 2;
    }

    const int trained_ctx = llama_model_n_ctx_train(model);
    const int clamped_ctx = std::clamp(static_cast<int>(nCtx), 512, std::min(trained_ctx, 4096));
    const int online_cpus = static_cast<int>(sysconf(_SC_NPROCESSORS_ONLN));
    const int clamped_threads = std::clamp(static_cast<int>(nThreads), 1, std::max(1, std::min(8, online_cpus)));

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = clamped_ctx;
    ctx_params.n_batch = DEFAULT_BATCH_SIZE;
    ctx_params.n_ubatch = DEFAULT_BATCH_SIZE;
    ctx_params.n_threads = clamped_threads;
    ctx_params.n_threads_batch = clamped_threads;

    llama_context *ctx = llama_init_from_model(model, ctx_params);
    if (ctx == nullptr) {
        LOGe("llama_init_from_model failed");
        llama_model_free(model);
        return 3;
    }

    g_model = model;
    g_context = ctx;
    g_ctx_size = clamped_ctx;
    g_n_threads = clamped_threads;
    g_batch = common_batch(ctx);
    g_chat_templates = common_chat_templates_init(model, "");
    g_sampler = create_sampler(model);
    reset_chat_state(false);
    LOGi("Model loaded successfully (n_ctx=%d, n_threads=%d)", g_ctx_size, g_n_threads);
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_saksham_cailin_llm_LocalLlmEngine_nativeResetChat(
    JNIEnv *env,
    jobject /*thiz*/,
    jstring jSystemPrompt
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model == nullptr || g_context == nullptr) return 1;

    g_cancel_requested.store(false);
    reset_chat_state(true);

    const char *raw = env->GetStringUTFChars(jSystemPrompt, nullptr);
    std::string sys_prompt = raw ? raw : "";
    if (raw) env->ReleaseStringUTFChars(jSystemPrompt, raw);

    if (sys_prompt.empty()) return 0;

    std::string formatted = chat_add_and_format(ROLE_SYSTEM, sys_prompt);
    const auto tokens = common_tokenize(g_context, formatted, true, true);
    if (static_cast<int>(tokens.size()) >= g_ctx_size - OVERFLOW_HEADROOM) {
        LOGe("System prompt exceeds context size (%zu vs %d)", tokens.size(), g_ctx_size);
        return 2;
    }
    if (!decode_tokens_in_batches_locked(tokens, false)) {
        return 3;
    }
    g_system_prompt_pos = g_current_pos;
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_saksham_cailin_llm_LocalLlmEngine_nativeGenerateReply(
    JNIEnv *env,
    jobject /*thiz*/,
    jstring jUserMessage,
    jint maxTokens,
    jobject jCallback
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model == nullptr || g_context == nullptr || g_sampler == nullptr) return 1;

    g_cancel_requested.store(false);
    common_sampler_reset(g_sampler);

    jclass cbClass = env->GetObjectClass(jCallback);
    jmethodID onTokenMethod = env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)V");
    if (onTokenMethod == nullptr) {
        LOGe("Callback missing onToken(String)");
        return 2;
    }

    const char *raw_user = env->GetStringUTFChars(jUserMessage, nullptr);
    std::string user_text = raw_user ? raw_user : "";
    if (raw_user) env->ReleaseStringUTFChars(jUserMessage, raw_user);
    if (user_text.empty()) return 3;

    std::string formatted_user = chat_add_and_format(ROLE_USER, user_text);
    auto user_tokens = common_tokenize(g_context, formatted_user, false, true);

    const int max_input = std::max(64, g_ctx_size - g_system_prompt_pos - OVERFLOW_HEADROOM - 64);
    if (static_cast<int>(user_tokens.size()) > max_input) {
        user_tokens.resize(max_input);
    }

    if (!decode_tokens_in_batches_locked(user_tokens, true)) {
        return g_cancel_requested.load() ? 4 : 5;
    }

    const int budget = std::clamp(static_cast<int>(maxTokens), 16, 1024);
    const llama_vocab *vocab = llama_model_get_vocab(g_model);
    std::string utf8_buffer;
    std::ostringstream assistant_oss;

    for (int step = 0; step < budget; step++) {
        if (g_cancel_requested.load()) {
            break;
        }
        if (g_current_pos >= g_ctx_size - OVERFLOW_HEADROOM) {
            shift_context_locked();
        }

        const llama_token token_id = common_sampler_sample(g_sampler, g_context, -1);
        common_sampler_accept(g_sampler, token_id, true);

        if (llama_vocab_is_eog(vocab, token_id)) {
            break;
        }

        std::string piece = common_token_to_piece(g_context, token_id);
        utf8_buffer += piece;
        if (is_valid_utf8(utf8_buffer.c_str())) {
            assistant_oss << utf8_buffer;
            jstring jPiece = env->NewStringUTF(utf8_buffer.c_str());
            if (jPiece != nullptr) {
                env->CallVoidMethod(jCallback, onTokenMethod, jPiece);
                env->DeleteLocalRef(jPiece);
            }
            utf8_buffer.clear();
        }

        g_batch.clear();
        g_batch.add(token_id, g_current_pos, 0, true);
        if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
            LOGe("llama_process failed during generation");
            break;
        }
        g_current_pos++;
    }

    std::string reply = assistant_oss.str();
    if (!reply.empty()) {
        chat_add_and_format(ROLE_ASSISTANT, reply);
    } else {
        chat_add_and_format(ROLE_ASSISTANT, "Okay.");
    }
    return g_cancel_requested.load() ? 4 : 0;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_saksham_cailin_llm_LocalLlmEngine_nativeCancelGeneration(
    JNIEnv * /*env*/,
    jobject /*thiz*/
) {
    g_cancel_requested.store(true);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_saksham_cailin_llm_LocalLlmEngine_nativeUnloadModel(
    JNIEnv * /*env*/,
    jobject /*thiz*/
) {
    g_cancel_requested.store(true);
    std::lock_guard<std::mutex> lock(g_mutex);
    free_model_locked();
    LOGi("Local model unloaded");
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_saksham_cailin_llm_LocalLlmEngine_nativeIsLoaded(
    JNIEnv * /*env*/,
    jobject /*thiz*/
) {
    return (g_model != nullptr && g_context != nullptr) ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jlong JNICALL
Java_com_saksham_cailin_llm_LocalLlmEngine_nativeModelSizeBytes(
    JNIEnv * /*env*/,
    jobject /*thiz*/
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model == nullptr) return 0L;
    return static_cast<jlong>(llama_model_size(g_model));
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_saksham_cailin_llm_LocalLlmEngine_nativeRuntimeInfo(
    JNIEnv *env,
    jobject /*thiz*/
) {
    std::vector<std::string> backends;
    for (size_t i = 0; i < ggml_backend_reg_count(); i++) {
        auto *reg = ggml_backend_reg_get(i);
        if (reg != nullptr) {
            backends.emplace_back(ggml_backend_reg_name(reg));
        }
    }
    std::ostringstream oss;
    oss << "ctx=" << g_ctx_size << " threads=" << g_n_threads << " backends=";
    if (backends.empty()) {
        oss << "CPU";
    } else {
        for (size_t i = 0; i < backends.size(); i++) {
            if (i > 0) oss << ",";
            oss << backends[i];
        }
    }
    return env->NewStringUTF(oss.str().c_str());
}

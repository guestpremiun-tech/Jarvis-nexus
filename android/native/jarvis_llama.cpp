#include <jni.h>
#include <string>
#include <vector>
#include <mutex>
#include "llama.h"

static std::mutex guard;
static llama_model *model = nullptr;
static llama_context *ctx = nullptr;
static const llama_vocab *vocab = nullptr;

extern "C" JNIEXPORT jboolean JNICALL
Java_com_jarvis_nexus_MainActivity_nativeLoadModel(JNIEnv *env, jclass, jstring file) {
    std::lock_guard<std::mutex> lock(guard);
    if (model && ctx) return JNI_TRUE;
    const char *path = env->GetStringUTFChars(file, nullptr);
    llama_backend_init();
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    model = llama_model_load_from_file(path, mp);
    env->ReleaseStringUTFChars(file, path);
    if (!model) return JNI_FALSE;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = 2048;
    cp.n_batch = 512;
    cp.n_threads = 4;
    ctx = llama_init_from_model(model, cp);
    if (!ctx) { llama_model_free(model); model = nullptr; return JNI_FALSE; }
    vocab = llama_model_get_vocab(model);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_jarvis_nexus_MainActivity_nativeGenerate(JNIEnv *env, jclass, jstring input, jint max_tokens) {
    std::lock_guard<std::mutex> lock(guard);
    if (!ctx || !vocab) return env->NewStringUTF("");
    const char *chars = env->GetStringUTFChars(input, nullptr);
    std::string user(chars);
    env->ReleaseStringUTFChars(input, chars);
    std::string prompt = "<|im_start|>system\\nEres JARVIS. Responde brevemente en español.\\n<|im_end|>\\n<|im_start|>user\\n" +
        user + "<|im_end|>\\n<|im_start|>assistant\\n";
    int count = -llama_tokenize(vocab, prompt.c_str(), (int)prompt.size(), nullptr, 0, true, true);
    if (count <= 0 || count > 1700) return env->NewStringUTF("Entrada demasiado larga.");
    std::vector<llama_token> tokens(count);
    if (llama_tokenize(vocab, prompt.c_str(), (int)prompt.size(), tokens.data(), count, true, true) < 0)
        return env->NewStringUTF("Error de tokenización.");
    llama_memory_clear(llama_get_memory(ctx), true);
    llama_batch batch = llama_batch_get_one(tokens.data(), (int)tokens.size());
    if (llama_decode(ctx, batch) != 0) return env->NewStringUTF("Error procesando entrada.");
    llama_sampler *sampler = llama_sampler_init_greedy();
    std::string output;
    int limit = max_tokens > 0 && max_tokens < 512 ? max_tokens : 192;
    for (int i = 0; i < limit; ++i) {
        llama_token token = llama_sampler_sample(sampler, ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        char piece[256];
        int size = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, true);
        if (size > 0) output.append(piece, size);
        batch = llama_batch_get_one(&token, 1);
        if (llama_decode(ctx, batch) != 0) break;
    }
    llama_sampler_free(sampler);
    return env->NewStringUTF(output.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_jarvis_nexus_MainActivity_nativeUnloadModel(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(guard);
    if (ctx) { llama_free(ctx); ctx = nullptr; }
    if (model) { llama_model_free(model); model = nullptr; }
    vocab = nullptr;
}

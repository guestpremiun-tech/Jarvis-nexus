#include <jni.h>
#include <algorithm>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>
#include "llama.h"

static std::mutex guard;
static std::once_flag backend_once;
static llama_model *model = nullptr;
static llama_context *ctx = nullptr;
static const llama_vocab *vocab = nullptr;

// Android JNI entrega UTF-16; GetStringUTFChars devuelve *modified* UTF-8,
// que no es UTF-8 estándar (por ejemplo, al recibir emojis).
static std::string from_java_utf16(JNIEnv *env, jstring input) {
    if (!input) return {};
    const jchar *chars = env->GetStringChars(input, nullptr);
    if (!chars) return {};
    const jsize length = env->GetStringLength(input);
    std::string out;
    out.reserve(static_cast<size_t>(length) * 3);
    for (jsize i = 0; i < length; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < length &&
            chars[i + 1] >= 0xDC00 && chars[i + 1] <= 0xDFFF) {
            cp = 0x10000 + ((cp - 0xD800) << 10) + (chars[++i] - 0xDC00);
        } else if (cp >= 0xD800 && cp <= 0xDFFF) {
            cp = 0xFFFD;
        }
        if (cp < 0x80) out.push_back(static_cast<char>(cp));
        else if (cp < 0x800) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp < 0x10000) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    env->ReleaseStringChars(input, chars);
    return out;
}

// Java decodifica UTF-8 malformado de forma segura; NewStringUTF no acepta
// UTF-8 arbitrario emitido por un LLM (incluye bytes parcialmente generados).
static jstring to_java_utf8(JNIEnv *env, const std::string &input) {
    const jsize size = static_cast<jsize>(input.size());
    jbyteArray bytes = env->NewByteArray(size);
    if (!bytes) return nullptr;
    if (size) env->SetByteArrayRegion(
        bytes, 0, size, reinterpret_cast<const jbyte *>(input.data()));
    jclass cls = env->FindClass("java/lang/String");
    if (!cls) { env->DeleteLocalRef(bytes); return nullptr; }
    jmethodID ctor = env->GetMethodID(cls, "<init>", "([BLjava/lang/String;)V");
    if (!ctor) {
        env->DeleteLocalRef(bytes);
        env->DeleteLocalRef(cls);
        return nullptr;
    }
    jstring charset = env->NewStringUTF("UTF-8");
    if (!charset) {
        env->DeleteLocalRef(bytes);
        env->DeleteLocalRef(cls);
        return nullptr;
    }
    jstring result = static_cast<jstring>(env->NewObject(cls, ctor, bytes, charset));
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(cls);
    return result;
}

// Evita que el contenido del usuario cierre un turno ChatML insertando marcadores.
static void escape_chatml(std::string &s) {
    for (const char *special : {"<|im_start|>", "<|im_end|>", "<|endoftext|>"}) {
        const std::string needle(special);
        size_t pos = 0;
        while ((pos = s.find(needle, pos)) != std::string::npos) {
            s.replace(pos, needle.size(), "[marcador]");
            pos += sizeof("[marcador]") - 1;
        }
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_jarvis_nexus_MainActivity_nativeLoadModel(JNIEnv *env, jclass, jstring file) {
    std::lock_guard<std::mutex> lock(guard);
    if (model && ctx) return JNI_TRUE;
    if (!file) return JNI_FALSE;
    std::string path = from_java_utf16(env, file);
    if (path.empty()) return JNI_FALSE;
    std::call_once(backend_once, [] { llama_backend_init(); });
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    model = llama_model_load_from_file(path.c_str(), mp);
    if (!model) return JNI_FALSE;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = 2048;
    cp.n_batch = 512;
    cp.n_threads = 2; // ARM32: carga CPU y consumo contenidos
    ctx = llama_init_from_model(model, cp);
    if (!ctx) {
        llama_model_free(model);
        model = nullptr;
        vocab = nullptr;
        return JNI_FALSE;
    }
    vocab = llama_model_get_vocab(model);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_jarvis_nexus_MainActivity_nativeGenerate(JNIEnv *env, jclass, jstring input, jint max_tokens) {
    std::lock_guard<std::mutex> lock(guard);
    if (!ctx || !vocab || !input) return env->NewStringUTF("");
    std::string user = from_java_utf16(env, input);
    if (user.size() > 16000) return env->NewStringUTF("Entrada demasiado larga.");
    escape_chatml(user);
    const std::string prompt =
        "<|im_start|>system\nEres JARVIS. Responde brevemente en español.\n<|im_end|>\n"
        "<|im_start|>user\n" + user + "<|im_end|>\n<|im_start|>assistant\n";

    const int count = -llama_tokenize(
        vocab, prompt.c_str(), static_cast<int>(prompt.size()),
        nullptr, 0, true, true);
    if (count <= 0 || count > 1700)
        return env->NewStringUTF("Entrada demasiado larga.");
    std::vector<llama_token> tokens(static_cast<size_t>(count));
    if (llama_tokenize(vocab, prompt.c_str(), static_cast<int>(prompt.size()),
        tokens.data(), count, true, true) != count)
        return env->NewStringUTF("Error de tokenizacion.");

    llama_memory_clear(llama_get_memory(ctx), true);
    llama_batch batch = llama_batch_get_one(tokens.data(), count);
    if (llama_decode(ctx, batch) != 0)
        return env->NewStringUTF("Error procesando entrada.");
    llama_sampler *sampler = llama_sampler_init_greedy();
    if (!sampler) return env->NewStringUTF("No se pudo iniciar el generador.");

    const int wanted = (max_tokens > 0 && max_tokens <= 512) ? max_tokens : 192;
    const int limit = std::max(0, std::min(wanted, 2048 - count - 2));
    std::string output;
    for (int i = 0; i < limit; ++i) {
        llama_token token = llama_sampler_sample(sampler, ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        std::vector<char> piece(256);
        int size = llama_token_to_piece(vocab, token, piece.data(),
                                        static_cast<int>(piece.size()), 0, true);
        if (size < 0) {
            piece.resize(static_cast<size_t>(-size));
            size = llama_token_to_piece(vocab, token, piece.data(),
                                        static_cast<int>(piece.size()), 0, true);
        }
        if (size > 0) output.append(piece.data(), static_cast<size_t>(size));
        batch = llama_batch_get_one(&token, 1);
        if (llama_decode(ctx, batch) != 0) break;
    }
    llama_sampler_free(sampler);
    return to_java_utf8(env, output);
}

extern "C" JNIEXPORT void JNICALL
Java_com_jarvis_nexus_MainActivity_nativeUnloadModel(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(guard);
    if (ctx) { llama_free(ctx); ctx = nullptr; }
    if (model) { llama_model_free(model); model = nullptr; }
    vocab = nullptr;
}

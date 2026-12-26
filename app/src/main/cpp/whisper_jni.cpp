#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <mutex>
#include <string>
#include <vector>
#include "whisper.h"

#define LOG_TAG "LiveSubOfflineASR"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_mutex;
whisper_context * g_context = nullptr;
std::string g_model_path;

void release_context() {
    if (g_context) {
        whisper_free(g_context);
        g_context = nullptr;
    }
    g_model_path.clear();
}
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_livesub_app_OnDeviceWhisperTranscriber_nativeTranscribe(
        JNIEnv * env, jobject,
        jstring model_path,
        jshortArray pcm16,
        jstring requested_language) {
    if (!model_path || !pcm16) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Missing model or audio\"}");
    }

    const char * path_chars = env->GetStringUTFChars(model_path, nullptr);
    const std::string path(path_chars ? path_chars : "");
    if (path_chars) env->ReleaseStringUTFChars(model_path, path_chars);

    const char * lang_chars = requested_language ? env->GetStringUTFChars(requested_language, nullptr) : nullptr;
    const std::string language = lang_chars ? lang_chars : "auto";
    if (lang_chars) env->ReleaseStringUTFChars(requested_language, lang_chars);

    const jsize count = env->GetArrayLength(pcm16);
    if (count < 8000) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Audio window is shorter than 0.5 seconds\"}");
    }

    std::vector<jshort> pcm(count);
    env->GetShortArrayRegion(pcm16, 0, count, pcm.data());
    std::vector<float> samples(count);
    for (jsize i = 0; i < count; ++i) samples[i] = static_cast<float>(pcm[i]) / 32768.0f;

    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_context || g_model_path != path) {
        release_context();
        whisper_context_params context_params = whisper_context_default_params();
        context_params.use_gpu = false;
        g_context = whisper_init_from_file_with_params(path.c_str(), context_params);
        if (!g_context) {
            return env->NewStringUTF("{\"ok\":false,\"error\":\"Could not load Whisper model\"}");
        }
        g_model_path = path;
    }

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = 2;
    params.translate = false;
    params.no_context = true;
    params.no_timestamps = true;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.language = (language.empty() || language == "auto") ? nullptr : language.c_str();
    params.detect_language = (params.language == nullptr);

    if (whisper_full(g_context, params, samples.data(), static_cast<int>(samples.size())) != 0) {
        return env->NewStringUTF("{\"ok\":false,\"error\":\"Whisper inference failed\"}");
    }

    std::string transcript;
    const int segments = whisper_full_n_segments(g_context);
    for (int i = 0; i < segments; ++i) {
        const char * part = whisper_full_get_segment_text(g_context, i);
        if (part) {
            if (!transcript.empty()) transcript += " ";
            transcript += part;
        }
    }
    const int language_id = whisper_full_lang_id(g_context);
    const char * detected = whisper_lang_str(language_id);
    const std::string lang = detected ? detected : "und";

    auto escape_json = [](const std::string & input) {
        std::string out;
        for (char c : input) {
            if (c == '\\' || c == '"') { out += '\\'; out += c; }
            else if (c == '\n' || c == '\r') out += ' ';
            else out += c;
        }
        return out;
    };
    const std::string json = std::string("{\"ok\":true,\"text\":\"") +
            escape_json(transcript) + "\",\"language\":\"" + lang + "\"}";
    return env->NewStringUTF(json.c_str());
}

extern "C"
JNIEXPORT void JNICALL
Java_com_livesub_app_OnDeviceWhisperTranscriber_nativeRelease(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    release_context();
}

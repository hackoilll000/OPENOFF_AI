#include <jni.h>
#include <string>

#include "device_hardware_probe.hpp"
#include "engine_orchestrator.hpp"

using namespace localvault;

namespace {

std::string jstring_to_std(JNIEnv* env, jstring jstr) {
    if (!jstr) return "";
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (!chars) return "";
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeGetBackendMask(JNIEnv*, jobject) {
    auto& orch = EngineOrchestrator::instance();
    jint mask = 0;
    if (orch.has_native_llama()) mask |= 1 << 0;
    if (orch.has_native_whisper()) mask |= 1 << 1;
    if (orch.has_native_sd()) mask |= 1 << 2;
    if (orch.has_native_sherpa()) mask |= 1 << 3;
    return mask;
}

JNIEXPORT jlong JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeReadAvailableRamBytes(JNIEnv*, jobject) {
    return static_cast<jlong>(DeviceHardwareProbe::read_mem_available_bytes());
}

JNIEXPORT jlong JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeReadProcessRssBytes(JNIEnv*, jobject) {
    return static_cast<jlong>(DeviceHardwareProbe::read_process_rss_bytes());
}

JNIEXPORT jint JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeLoadTextModel(
    JNIEnv* env,
    jobject,
    jstring modelPath,
    jint nCtx,
    jint nBatch,
    jint nThreads,
    jint nThreadsBatch,
    jint nGpuLayers,
    jint kvCacheType,
    jboolean useMmap,
    jlong usableBudgetBytes
) {
    RuntimeConfig cfg{};
    cfg.model_path = jstring_to_std(env, modelPath);
    cfg.n_ctx = nCtx;
    cfg.n_batch = nBatch;
    cfg.n_threads = nThreads;
    cfg.n_threads_batch = nThreadsBatch;
    cfg.n_gpu_layers = nGpuLayers;
    cfg.kv_cache_type = static_cast<KvCacheType>(kvCacheType);
    cfg.use_mmap = useMmap == JNI_TRUE;
    cfg.use_mlock = false;
    cfg.usable_ram_budget_bytes = usableBudgetBytes > 0 ? static_cast<uint64_t>(usableBudgetBytes) : 0;
    return static_cast<jint>(EngineOrchestrator::instance().load_text_vision(cfg));
}

JNIEXPORT jint JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeGenerateTextStream(
    JNIEnv* env,
    jobject,
    jstring prompt,
    jstring imagePath,
    jfloat temperature,
    jfloat topP,
    jint topK,
    jfloat minP,
    jfloat repeatPenalty,
    jint maxTokens,
    jobject callback
) {
    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onToken = env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;Z)Z");
    if (!onToken) return static_cast<jint>(EngineStatus::ErrInvalidArgument);

    SamplingParams params{};
    params.temperature = temperature;
    params.top_p = topP;
    params.top_k = topK;
    params.min_p = minP;
    params.repeat_penalty = repeatPenalty;
    params.max_tokens = maxTokens;

    const auto status = EngineOrchestrator::instance().generate_text_stream(
        jstring_to_std(env, prompt),
        jstring_to_std(env, imagePath),
        params,
        [env, callback, onToken](const std::string& token, bool isDone) -> bool {
            jstring jtok = env->NewStringUTF(token.c_str());
            jboolean keep = env->CallBooleanMethod(callback, onToken, jtok, isDone ? JNI_TRUE : JNI_FALSE);
            env->DeleteLocalRef(jtok);
            return keep == JNI_TRUE;
        }
    );
    return static_cast<jint>(status);
}

JNIEXPORT jdoubleArray JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeBenchmarkTextModel(
    JNIEnv* env,
    jobject,
    jint prefillTokens,
    jint decodeTokens
) {
    const BenchmarkResult res = EngineOrchestrator::instance().benchmark_text_vision(prefillTokens, decodeTokens);
    jdoubleArray out = env->NewDoubleArray(5);
    if (!out) return nullptr;
    jdouble values[5] = {
        static_cast<jdouble>(static_cast<int32_t>(res.status)),
        res.prefill_tokens_per_sec,
        res.decode_tokens_per_sec,
        res.ttft_ms,
        static_cast<jdouble>(res.peak_rss_bytes),
    };
    env->SetDoubleArrayRegion(out, 0, 5, values);
    return out;
}

JNIEXPORT jint JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeLoadImageModel(
    JNIEnv* env,
    jobject,
    jstring modelPath,
    jint nThreads,
    jboolean useMmap,
    jlong usableBudgetBytes
) {
    RuntimeConfig cfg{};
    cfg.model_path = jstring_to_std(env, modelPath);
    cfg.n_threads = nThreads;
    cfg.use_mmap = useMmap == JNI_TRUE;
    cfg.use_mlock = false;
    cfg.usable_ram_budget_bytes = usableBudgetBytes > 0 ? static_cast<uint64_t>(usableBudgetBytes) : 0;
    return static_cast<jint>(EngineOrchestrator::instance().load_image_engine(cfg));
}

JNIEXPORT jint JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeGenerateImage(
    JNIEnv* env,
    jobject,
    jstring prompt,
    jstring negativePrompt,
    jint width,
    jint height,
    jint steps,
    jfloat cfgScale,
    jlong seed,
    jboolean vaeTiling,
    jboolean clipOnCpu,
    jstring outputPath,
    jobject callback
) {
    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onProgress = env->GetMethodID(cbClass, "onProgress", "(IILjava/lang/String;)Z");
    if (!onProgress) return static_cast<jint>(EngineStatus::ErrInvalidArgument);

    ImageGenParams params{};
    params.prompt = jstring_to_std(env, prompt);
    params.negative_prompt = jstring_to_std(env, negativePrompt);
    params.width = width;
    params.height = height;
    params.steps = steps;
    params.cfg_scale = cfgScale;
    params.seed = seed;
    params.vae_tiling = vaeTiling == JNI_TRUE;
    params.clip_on_cpu = clipOnCpu == JNI_TRUE;
    params.output_path = jstring_to_std(env, outputPath);

    const auto status = EngineOrchestrator::instance().generate_image(
        params,
        [env, callback, onProgress](int32_t step, int32_t totalSteps, const std::string& previewPath) -> bool {
            jstring jprev = env->NewStringUTF(previewPath.c_str());
            jboolean keep = env->CallBooleanMethod(callback, onProgress, step, totalSteps, jprev);
            env->DeleteLocalRef(jprev);
            return keep == JNI_TRUE;
        }
    );
    return static_cast<jint>(status);
}

JNIEXPORT jint JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeLoadVideoModel(
    JNIEnv* env,
    jobject,
    jstring modelPath,
    jint nThreads,
    jboolean useMmap,
    jlong usableBudgetBytes,
    jint deviceTier
) {
    RuntimeConfig cfg{};
    cfg.model_path = jstring_to_std(env, modelPath);
    cfg.n_threads = nThreads;
    cfg.use_mmap = useMmap == JNI_TRUE;
    cfg.use_mlock = false;
    cfg.usable_ram_budget_bytes = usableBudgetBytes > 0 ? static_cast<uint64_t>(usableBudgetBytes) : 0;
    return static_cast<jint>(EngineOrchestrator::instance().load_video_engine(cfg, deviceTier));
}

JNIEXPORT jint JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeGenerateVideo(
    JNIEnv* env,
    jobject,
    jstring prompt,
    jstring inputImagePath,
    jint width,
    jint height,
    jint frameCount,
    jint fps,
    jint deviceTier,
    jstring outputPath,
    jobject callback
) {
    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onProgress = env->GetMethodID(cbClass, "onProgress", "(IILjava/lang/String;)Z");
    if (!onProgress) return static_cast<jint>(EngineStatus::ErrInvalidArgument);

    VideoGenParams params{};
    params.prompt = jstring_to_std(env, prompt);
    params.input_image_path = jstring_to_std(env, inputImagePath);
    params.width = width;
    params.height = height;
    params.frame_count = frameCount;
    params.fps = fps;
    params.device_tier = deviceTier;
    params.output_path = jstring_to_std(env, outputPath);

    const auto status = EngineOrchestrator::instance().generate_video(
        params,
        [env, callback, onProgress](int32_t step, int32_t totalSteps, const std::string& previewPath) -> bool {
            jstring jprev = env->NewStringUTF(previewPath.c_str());
            jboolean keep = env->CallBooleanMethod(callback, onProgress, step, totalSteps, jprev);
            env->DeleteLocalRef(jprev);
            return keep == JNI_TRUE;
        }
    );
    return static_cast<jint>(status);
}

JNIEXPORT void JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeCancelActive(JNIEnv*, jobject) {
    EngineOrchestrator::instance().cancel_active();
}

JNIEXPORT void JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeUnloadAll(JNIEnv*, jobject) {
    EngineOrchestrator::instance().unload_all();
}

JNIEXPORT void JNICALL
Java_com_example_core_nativebridge_NativeEngineBridge_nativeUnloadHeavy(JNIEnv*, jobject) {
    EngineOrchestrator::instance().unload_heavy_engines();
}

} // extern "C"

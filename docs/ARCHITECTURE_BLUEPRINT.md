# LocalVault — Phase 1 Architecture Blueprint & Repository Tree

## 1. Non-Negotiable Architectural Guarantees
- **Absolute Privacy & Zero Tracking:** Zero Firebase, zero Analytics, zero Crashlytics, zero Ads, zero login. `android:allowBackup="false"` and strict `data_extraction_rules.xml` prevent any cloud backup leakage.
- **Strict Network Isolation:** `network_security_config.xml` enforces HTTPS-only with no cleartext traffic. Phase 4 adds an OkHttp interceptor allowing outbound calls **only** to `huggingface.co`, `hf.co`, and `cdn-lfs*.hf.co` when explicitly initiated by the user and blocked globally when **Vault Mode** is enabled.
- **Single Heavy Model Residency:** The C++20 `EngineOrchestrator` guarantees only one heavy model (LLM/VLM, SD, or Video) occupies RAM at any moment, preventing Android LMKD OOM kills on 4 GB and 6 GB devices.
- **16 KB Page-Size & Play Policy Compliant:** `-Wl,-z,max-page-size=16384` + `useLegacyPackaging = false` for Android 15+/16+. Zero broad storage permissions (`READ_MEDIA_*` / `READ_EXTERNAL_STORAGE` banned; uses Android Photo Picker & SAF `OpenDocument`).

## 2. Full Repository Tree (Phases 1–7)

```text
localvault/
├── .github/workflows/
│   └── build-android-release.yml      # Phase 7: Cloud NDK r27+ CI/CD split APK pipeline
├── build.gradle.kts                   # Root Gradle plugin config
├── settings.gradle.kts                # Project root ("LocalVault")
├── gradle/
│   └── libs.versions.toml             # Centralized dependency catalog
├── docs/
│   └── ARCHITECTURE_BLUEPRINT.md      # Phase 1: This blueprint
├── native-core/                       # Cross-platform C++20 core (Android NDK + iOS XCFramework)
│   ├── CMakeLists.txt                 # Phase 1: Unified CMake build (llama, whisper, sd, sherpa)
│   ├── cmake/
│   │   ├── EngineOptions.cmake        # Phase 1: Build flags & strict offline disables
│   │   └── KleidiAIConfig.cmake       # Phase 1: ARM64 KleidiAI / NEON / Apple Metal SIMD
│   ├── include/
│   │   ├── engine_types.hpp           # Phase 2: Shared POD structs, error codes, callbacks
│   │   ├── engine_interface.hpp       # Phase 2: Extensible plugin adapter (LiteRT-LM / ExecuTorch ready)
│   │   ├── engine_orchestrator.hpp    # Phase 2: Single Heavy Model Residency manager
│   │   ├── device_hardware_probe.hpp  # Phase 2: C++ CPU/SIMD/RAM/Vulkan probe
│   │   ├── text_vision_engine.hpp     # Phase 2: llama.cpp wrapper + mmproj + mmap + KV quant
│   │   ├── audio_engine.hpp           # Phase 2: whisper.cpp STT + Sherpa-ONNX Kokoro/Piper TTS + VAD
│   │   ├── image_gen_engine.hpp       # Phase 2: stable-diffusion.cpp tiled VAE + TAESD preview
│   │   └── video_gen_engine.hpp       # Phase 2: Tier-gated Path A (Diffusion) / Path B (Keyframe+RIFE)
│   ├── src/
│   │   ├── engine_orchestrator.cpp    # Phase 2
│   │   ├── device_hardware_probe.cpp  # Phase 2
│   │   ├── text_vision_engine.cpp     # Phase 2
│   │   ├── audio_engine.cpp           # Phase 2
│   │   ├── image_gen_engine.cpp       # Phase 2
│   │   ├── video_gen_engine.cpp       # Phase 2
│   │   ├── jni_bridge.cpp             # Phase 2: Android extern "C" zero-copy JNI bindings
│   │   └── ios_c_interop.mm           # Phase 2: iOS Objective-C++ / Metal bridge
│   └── third_party/                   # Git submodules (checked out in CI/CD)
│       ├── llama.cpp/
│       ├── whisper.cpp/
│       ├── stable-diffusion.cpp/
│       └── sherpa-onnx/
└── app/
    ├── build.gradle.kts               # Phase 1: Unique appId, gated NDK build, zero Firebase
    ├── proguard-rules.pro             # Phase 1: JNI, Moshi, Room, Coroutines keep rules
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml    # Phase 1: Hardened manifest, FGS dataSync, optional perms
        │   ├── res/
        │   │   ├── drawable/          # Phase 1: Adaptive launcher icon (66dp safe zone)
        │   │   ├── font/              # Phase 1: Bundled Space Grotesk, Inter, JetBrains Mono
        │   │   ├── mipmap-*/          # Phase 1: Custom PNG + circular round fallback icons
        │   │   ├── values/            # Phase 1: strings.xml, themes.xml
        │   │   └── xml/               # Phase 1: network_security_config, backup & extraction rules
        │   └── java/com/example/
        │       ├── MainActivity.kt
        │       ├── core/
        │       │   ├── nativebridge/  # Phase 2: Kotlin external fun JNI bridge + callbacks
        │       │   ├── hardware/      # Phase 3: DeviceProfiler, RamBudgetCalculator, 4-Tier matrix
        │       │   ├── thermal/       # Phase 3: ThermalMonitor + big.LITTLE scheduler
        │       │   ├── watchdog/      # Phase 3: Crash-loop canary & Safe Mode auto-tune
        │       │   └── security/      # Phase 5: KeystoreManager, VaultNetworkLock
        │       ├── data/
        │       │   ├── hub/           # Phase 4: HF API, OkHttp whitelist, Range GGUF parser
        │       │   ├── download/      # Phase 4: WorkManager + FGS resumable downloader + SHA-256
        │       │   ├── saf/           # Phase 4: SAF local .gguf/.onnx importer
        │       │   └── local/         # Phase 5: Encrypted local DB, DAOs, DataStore preferences
        │       ├── domain/
        │       │   ├── model/         # Shared immutable domain models & sealed UI states
        │       │   └── repository/    # Phase 5: Chat, Studio, Hub, Vault repositories
        │       └── ui/
        │           ├── theme/         # Phase 1/6: Dark OLED Liquid Glass tokens & Typography
        │           ├── components/    # Phase 6: GlassCard, RamBadge, TokenCoalescer, CodeBlock
        │           └── screens/       # Phase 6: Onboarding, Chat, Studio, Hub, Vault, Settings
        └── test/
            └── java/com/example/      # Phase 7: RAM math, GGUF parser, Hardware tier tests
```

## 3. Memory Budget Contract (Zero-Error Core)
```text
OS_Safety_Reserve_Bytes = 1.2 GB (<=4 GB) | 1.5 GB (6 GB) | 2.0 GB (8 GB+)
Usable_Budget           = max(0, MemAvailable - OS_Safety_Reserve_Bytes)
KV_Cache_Bytes          = 2 * n_layers * n_kv_heads * head_dim * n_ctx * bytes_per_kv_element
Required_RAM            = (Model_File_Size * 1.15) + KV_Cache_Bytes + Compute_Scratch_Buffer
```

## 4. Compatibility Tiers
| Tier | Device RAM | Recommended Text/Code | Context | TTS / STT | Image / Video |
|------|------------|-----------------------|---------|-----------|---------------|
| Tier 0 | <= 4 GB | 0.5B–1.5B (`Q4_K_M` / `IQ3_XS`) | 1024–2048 | Piper / Whisper-tiny | Locked (Pro override) |
| Tier 1 | 6 GB | 1.5B–4B (`Q4_K_M` / `IQ4_XS`) | 2048–4096 | Kokoro-82M / Whisper-base | SD 1.5 LCM (tiled VAE) |
| Tier 2 | 8 GB | 7B–8B (`IQ3_M` / `Q4_K_M`) + VLM | 4096 | Kokoro-82M / Whisper-small | SD-Turbo / Keyframe+RIFE |
| Tier 3 | 12 GB+ | 8B–14B + VLM + Vulkan/Metal | 4096–8192 | Kokoro-82M / Whisper-small | Flux/SDXL + Exp. Video |
